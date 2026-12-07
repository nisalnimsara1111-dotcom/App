package com.example.data.repository

import com.example.data.network.BinanceFuturesClient
import com.example.domain.model.Candle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

enum class LiveFeedSource(val label: String) {
    CONNECTING("CONNECTING"),
    WEBSOCKET("LIVE · WS"),
    REST_FALLBACK("LIVE · REST 3s"),
    OFFLINE("CACHED"),
}

data class LiveCandleFeed(
    val candles: List<Candle> = emptyList(),
    val feedSource: LiveFeedSource = LiveFeedSource.CONNECTING,
    val lastUpdateMs: Long = 0L,
    val errorMessage: String? = null,
)

@Singleton
class LiveCandleRepository @Inject constructor(
    private val binanceFuturesClient: BinanceFuturesClient,
) {

    fun streamCandles(
        symbol: String,
        tf: String,
        useTestnet: Boolean,
        initialCandles: List<Candle> = emptyList(),
        limit: Int = 200,
    ): Flow<LiveCandleFeed> = channelFlow {
        var series = initialCandles
        if (series.isNotEmpty()) {
            send(
                LiveCandleFeed(
                    candles = series,
                    feedSource = LiveFeedSource.CONNECTING,
                    lastUpdateMs = System.currentTimeMillis(),
                ),
            )
        }

        // Seed full kline series via REST (including active forming candle)
        runCatching {
            binanceFuturesClient.fetchKlines(
                symbol = symbol,
                tf = tf,
                limit = limit,
                useTestnet = useTestnet,
            )
        }.onSuccess { fetched ->
            if (fetched.isNotEmpty()) {
                series = fetched
                send(
                    LiveCandleFeed(
                        candles = series,
                        feedSource = LiveFeedSource.CONNECTING,
                        lastUpdateMs = System.currentTimeMillis(),
                    ),
                )
            }
        }.onFailure { err ->
            if (err is CancellationException) throw err
            if (series.isEmpty()) {
                send(
                    LiveCandleFeed(
                        candles = emptyList(),
                        feedSource = LiveFeedSource.OFFLINE,
                        errorMessage = err.message ?: "Unable to load live candles",
                    ),
                )
            }
        }

        val wsConnected = AtomicBoolean(false)
        val lastWsMessageMs = AtomicLong(0L)
        val stateLock = Any()
        var currentSocket: WebSocket? = null
        var lastSocketAttemptMs = 0L

        fun attachWebSocket() {
            lastSocketAttemptMs = System.currentTimeMillis()
            currentSocket?.cancel()
            currentSocket = binanceFuturesClient.openKlineWebSocket(
                symbol = symbol,
                tf = tf,
                useTestnet = useTestnet,
                listener = object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        val now = System.currentTimeMillis()
                        wsConnected.set(true)
                        lastWsMessageMs.set(now)
                        val current = synchronized(stateLock) { series }
                        if (current.isNotEmpty()) {
                            trySend(
                                LiveCandleFeed(
                                    candles = current,
                                    feedSource = LiveFeedSource.WEBSOCKET,
                                    lastUpdateMs = now,
                                ),
                            )
                        }
                    }

                    override fun onMessage(webSocket: WebSocket, text: String) {
                        val candle = binanceFuturesClient.parseWsKlineEvent(text) ?: return
                        val now = System.currentTimeMillis()
                        lastWsMessageMs.set(now)
                        wsConnected.set(true)
                        val updated = synchronized(stateLock) {
                            series = mergeCandle(series, candle)
                            series
                        }
                        trySend(
                            LiveCandleFeed(
                                candles = updated,
                                feedSource = LiveFeedSource.WEBSOCKET,
                                lastUpdateMs = now,
                            ),
                        )
                    }

                    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                        wsConnected.set(false)
                        webSocket.close(1000, null)
                    }

                    override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                        wsConnected.set(false)
                    }

                    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                        wsConnected.set(false)
                    }
                },
            )
        }

        attachWebSocket()

        val fallbackJob = launch {
            while (true) {
                delay(3_000L)
                val now = System.currentTimeMillis()
                val wsHealthy = wsConnected.get() && (now - lastWsMessageMs.get() <= 8_000L)
                if (!wsHealthy) {
                    val restCandles = runCatching {
                        binanceFuturesClient.fetchKlines(
                            symbol = symbol,
                            tf = tf,
                            limit = 80,
                            useTestnet = useTestnet,
                        )
                    }.getOrNull()

                    if (!restCandles.isNullOrEmpty()) {
                        val updated = synchronized(stateLock) {
                            series = mergeSeries(series, restCandles)
                            series
                        }
                        send(
                            LiveCandleFeed(
                                candles = updated,
                                feedSource = LiveFeedSource.REST_FALLBACK,
                                lastUpdateMs = System.currentTimeMillis(),
                            ),
                        )
                    }

                    if (!wsConnected.get() && now - lastSocketAttemptMs >= 6_000L) {
                        attachWebSocket()
                    }
                }
            }
        }

        try {
            kotlinx.coroutines.awaitCancellation()
        } finally {
            fallbackJob.cancel()
            currentSocket?.close(1000, "Stream disposed")
        }
    }

    companion object {
        fun mergeCandle(current: List<Candle>, incoming: Candle, maxBars: Int = 500): List<Candle> {
            if (current.isEmpty()) return listOf(incoming)
            val last = current.last()
            return when {
                incoming.t == last.t -> {
                    val copy = current.toMutableList()
                    copy[copy.lastIndex] = incoming
                    copy
                }
                incoming.t > last.t -> {
                    val copy = current.toMutableList()
                    copy.add(incoming)
                    if (copy.size > maxBars) copy.subList(copy.size - maxBars, copy.size) else copy
                }
                else -> {
                    val idx = current.indexOfLast { it.t == incoming.t }
                    if (idx >= 0) {
                        val copy = current.toMutableList()
                        copy[idx] = incoming
                        copy
                    } else {
                        current
                    }
                }
            }
        }

        fun mergeSeries(current: List<Candle>, latestTail: List<Candle>, maxBars: Int = 500): List<Candle> {
            if (latestTail.isEmpty()) return current
            if (current.isEmpty()) return latestTail
            var acc = current
            for (bar in latestTail) {
                acc = mergeCandle(acc, bar, maxBars)
            }
            return acc
        }
    }
}
