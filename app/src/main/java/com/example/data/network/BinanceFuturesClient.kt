package com.example.data.network

import com.example.domain.engine.OsflEngine
import com.example.domain.model.Candle
import com.example.domain.model.SymbolCandidate
import com.squareup.moshi.JsonClass
import com.squareup.moshi.JsonReader
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.BufferedSource
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class BinanceApiException(message: String) : Exception(message) {
    data object RestrictedRegion : BinanceApiException("Binance refused this network (restricted region).")
    data object NetworkError : BinanceApiException("Could not reach the Binance futures API.")
    data class ApiKeyIpOrPermissionError(val binanceCode: Int, val detail: String) :
        BinanceApiException(detail.ifBlank { "Binance rejected API key, IP whitelist, or Futures permission ($binanceCode)." })
    data class InvalidCredentialsError(val binanceCode: Int, val detail: String) :
        BinanceApiException(detail.ifBlank { "Invalid Binance API key format or signature ($binanceCode)." })
    data class HttpError(val code: Int, val detail: String = "") :
        BinanceApiException(detail.ifBlank { "Binance HTTP error $code" })
    data object RateLimited : BinanceApiException("Binance rate limited")
}

@JsonClass(generateAdapter = true)
data class ExchangeInfoResponse(
    val symbols: List<ExchangeSymbolDto> = emptyList(),
)

@JsonClass(generateAdapter = true)
data class ExchangeSymbolDto(
    val symbol: String = "",
    val status: String = "",
    val contractType: String = "",
    val quoteAsset: String = "",
    val baseAsset: String = "",
    val underlyingSubType: List<String>? = null,
    val preMarket: Boolean? = null,
    val isPreMarket: Boolean? = null,
    val filters: List<SymbolFilterDto>? = null,
) {
    fun toDomainCandidate(): SymbolCandidate = SymbolCandidate(
        symbol = symbol,
        status = status,
        contractType = contractType,
        quoteAsset = quoteAsset,
        baseAsset = baseAsset,
        underlyingSubType = underlyingSubType.orEmpty(),
        preMarket = preMarket == true,
        isPreMarket = isPreMarket == true,
        tickSize = filters?.firstOrNull { it.filterType == "PRICE_FILTER" }?.tickSize,
    )

    fun toSymbolPrecision(): SymbolTradingRules {
        val priceFilter = filters?.firstOrNull { it.filterType == "PRICE_FILTER" }
        val lotFilter = filters?.firstOrNull { it.filterType == "LOT_SIZE" }
        val notionalFilter = filters?.firstOrNull { it.filterType == "MIN_NOTIONAL" }
        return SymbolTradingRules(
            symbol = symbol,
            tickSize = priceFilter?.tickSize ?: "0.01",
            stepSize = lotFilter?.stepSize ?: "0.001",
            minQty = lotFilter?.minQty?.toDoubleOrNull() ?: 0.0,
            minNotional = notionalFilter?.notional?.toDoubleOrNull() ?: 5.0,
        )
    }
}

@JsonClass(generateAdapter = true)
data class SymbolFilterDto(
    val filterType: String = "",
    val tickSize: String? = null,
    val stepSize: String? = null,
    val minQty: String? = null,
    val notional: String? = null,
)

data class SymbolTradingRules(
    val symbol: String,
    val tickSize: String,
    val stepSize: String,
    val minQty: Double,
    val minNotional: Double,
)

@JsonClass(generateAdapter = true)
data class Ticker24hrDto(
    val symbol: String = "",
    val priceChangePercent: String? = null,
    val lastPrice: String? = null,
    val highPrice: String? = null,
    val lowPrice: String? = null,
    val quoteVolume: String? = null,
    val count: Long? = null,
)

@JsonClass(generateAdapter = true)
data class TickerPriceDto(
    val symbol: String = "",
    val price: String = "0",
)

@JsonClass(generateAdapter = true)
data class WsKlineEnvelope(
    val e: String? = null,
    val k: WsKlinePayload? = null,
)

@JsonClass(generateAdapter = true)
data class WsKlinePayload(
    val t: Long = 0L,
    val o: String = "0",
    val h: String = "0",
    val l: String = "0",
    val c: String = "0",
    val q: String? = null,
    val v: String? = null,
    val x: Boolean = false,
)

@Singleton
class BinanceFuturesClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val moshi: Moshi,
) {
    private val exchangeInfoAdapter = moshi.adapter(ExchangeInfoResponse::class.java)
    private val tickerListAdapter = moshi.adapter<List<Ticker24hrDto>>(
        Types.newParameterizedType(List::class.java, Ticker24hrDto::class.java),
    )
    private val priceListAdapter = moshi.adapter<List<TickerPriceDto>>(
        Types.newParameterizedType(List::class.java, TickerPriceDto::class.java),
    )
    private val wsKlineAdapter = moshi.adapter(WsKlineEnvelope::class.java)

    suspend fun fetchExchangeInfo(useTestnet: Boolean = false): ExchangeInfoResponse =
        apiGet("/fapi/v1/exchangeInfo", useTestnet) { source ->
            exchangeInfoAdapter.fromJson(source) ?: throw BinanceApiException.HttpError(500)
        }

    suspend fun fetch24hrTickers(): List<Ticker24hrDto> =
        apiGet("/fapi/v1/ticker/24hr", false) { source ->
            tickerListAdapter.fromJson(source) ?: throw BinanceApiException.HttpError(500)
        }

    suspend fun fetchAllPrices(useTestnet: Boolean = false): Map<String, Double> =
        apiGet("/fapi/v1/ticker/price", useTestnet) { source ->
            val list = priceListAdapter.fromJson(source) ?: throw BinanceApiException.HttpError(500)
            val map = HashMap<String, Double>(list.size)
            for (item in list) {
                val p = item.price.toDoubleOrNull()
                if (p != null && p > 0.0) map[item.symbol] = p
            }
            map
        }

    suspend fun fetchKlines(
        symbol: String,
        tf: String,
        limit: Int = 500,
        useTestnet: Boolean = false,
    ): List<Candle> {
        val dur = OsflEngine.TF_MS[tf] ?: throw IllegalArgumentException("Unsupported tf: $tf")
        val now = System.currentTimeMillis()
        return apiGet("/fapi/v1/klines?symbol=$symbol&interval=$tf&limit=$limit", useTestnet) { source ->
            parseKlines(source, dur, now)
        }
    }

    fun openKlineWebSocket(
        symbol: String,
        tf: String,
        @Suppress("UNUSED_PARAMETER") useTestnet: Boolean = false,
        listener: WebSocketListener,
    ): WebSocket {
        val request = Request.Builder()
            .url("$WS_BASE_URL/ws/${symbol.lowercase()}@kline_$tf")
            .build()
        return okHttpClient.newWebSocket(request, listener)
    }

    fun parseWsKlineEvent(rawJson: String): Candle? {
        val env = runCatching { wsKlineAdapter.fromJson(rawJson) }.getOrNull() ?: return null
        val k = env.k ?: return null
        val o = k.o.toDoubleOrNull() ?: return null
        val h = k.h.toDoubleOrNull() ?: return null
        val l = k.l.toDoubleOrNull() ?: return null
        val c = k.c.toDoubleOrNull() ?: return null
        val vol = (k.q ?: k.v)?.toDoubleOrNull() ?: 0.0
        return Candle(
            t = k.t,
            o = o,
            h = h,
            l = l,
            c = c,
            v = vol,
            closed = k.x,
        )
    }

    private fun parseKlines(source: BufferedSource, durMs: Long, nowMs: Long): List<Candle> {
        val reader = JsonReader.of(source)
        val result = ArrayList<Candle>(500)
        reader.beginArray()
        while (reader.hasNext()) {
            reader.beginArray()
            var openTime = 0L
            var o = 0.0
            var h = 0.0
            var l = 0.0
            var c = 0.0
            var quoteVol = 0.0
            var idx = 0
            while (reader.hasNext()) {
                when (idx) {
                    0 -> openTime = reader.nextLong()
                    1 -> o = reader.nextString().toDoubleOrNull() ?: 0.0
                    2 -> h = reader.nextString().toDoubleOrNull() ?: 0.0
                    3 -> l = reader.nextString().toDoubleOrNull() ?: 0.0
                    4 -> c = reader.nextString().toDoubleOrNull() ?: 0.0
                    7 -> quoteVol = reader.nextString().toDoubleOrNull() ?: 0.0
                    else -> reader.skipValue()
                }
                idx++
            }
            reader.endArray()
            result.add(
                Candle(
                    t = openTime,
                    o = o,
                    h = h,
                    l = l,
                    c = c,
                    v = quoteVol,
                    closed = openTime + durMs <= nowMs,
                ),
            )
        }
        reader.endArray()
        return result
    }

    private suspend fun <T> apiGet(path: String, @Suppress("UNUSED_PARAMETER") useTestnet: Boolean, parser: (BufferedSource) -> T): T {
        val base = BASE_URL
        var lastStatus = 0
        var retryDelayMs = 0L
        for (attempt in 0 until 4) {
            val request = Request.Builder()
                .url(base + path)
                .header("Cache-Control", "no-store")
                .get()
                .build()

            val response: Response = try {
                okHttpClient.newCall(request).await()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: IOException) {
                throw BinanceApiException.NetworkError
            }

            response.use { res ->
                val code = res.code
                if (code == 429 || code == 418) {
                    lastStatus = code
                    val retryAfterSec = res.header("Retry-After")?.trim()?.toLongOrNull()
                    retryDelayMs = if (retryAfterSec != null && retryAfterSec > 0L) {
                        (retryAfterSec * 1000L).coerceIn(700L, 10_000L)
                    } else {
                        800L * (attempt + 1)
                    }
                } else if (code == 451) {
                    throw BinanceApiException.RestrictedRegion
                } else if (code == 403) {
                    val bodyText = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                    if (RESTRICTED_REGEX.containsMatchIn(bodyText)) {
                        throw BinanceApiException.RestrictedRegion
                    }
                    throw BinanceApiException.HttpError(403)
                } else if (!res.isSuccessful) {
                    throw BinanceApiException.HttpError(code)
                } else {
                    val body = res.body ?: throw BinanceApiException.HttpError(code)
                    return try {
                        parser(body.source())
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: IOException) {
                        throw BinanceApiException.NetworkError
                    } catch (_: Exception) {
                        throw BinanceApiException.HttpError(code)
                    }
                }
            }

            if (lastStatus == 429 || lastStatus == 418) {
                delay(retryDelayMs.coerceAtLeast(700L))
            }
        }
        throw if (lastStatus != 0) BinanceApiException.HttpError(lastStatus) else BinanceApiException.RateLimited
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        response.close()
                    }
                }
            },
        )
    }

    companion object {
        const val BASE_URL = "https://fapi.binance.com"
        const val TESTNET_URL = "https://testnet.binancefuture.com"
        const val WS_BASE_URL = "wss://fstream.binance.com"
        const val WS_TESTNET_URL = "wss://fstream.binancefuture.com"
        private val RESTRICTED_REGEX = Regex("restricted location|Eligibility", RegexOption.IGNORE_CASE)
    }
}
