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
import okio.BufferedSource
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

sealed class BinanceApiException(message: String) : Exception(message) {
    data object RestrictedRegion : BinanceApiException("Binance refused this network (restricted region).")
    data object NetworkError : BinanceApiException("Could not reach the Binance futures API.")
    data class HttpError(val code: Int) : BinanceApiException("Binance HTTP error $code")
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
}

@JsonClass(generateAdapter = true)
data class SymbolFilterDto(
    val filterType: String = "",
    val tickSize: String? = null,
)

@JsonClass(generateAdapter = true)
data class Ticker24hrDto(
    val symbol: String = "",
    val quoteVolume: String? = null,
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

    suspend fun fetchExchangeInfo(): ExchangeInfoResponse =
        apiGet("/fapi/v1/exchangeInfo") { source ->
            exchangeInfoAdapter.fromJson(source) ?: throw BinanceApiException.HttpError(500)
        }

    suspend fun fetch24hrTickers(): List<Ticker24hrDto> =
        apiGet("/fapi/v1/ticker/24hr") { source ->
            tickerListAdapter.fromJson(source) ?: throw BinanceApiException.HttpError(500)
        }

    suspend fun fetchKlines(symbol: String, tf: String, limit: Int = 500): List<Candle> {
        val dur = OsflEngine.TF_MS[tf] ?: throw IllegalArgumentException("Unsupported tf: $tf")
        val now = System.currentTimeMillis()
        return apiGet("/fapi/v1/klines?symbol=$symbol&interval=$tf&limit=$limit") { source ->
            parseKlines(source, dur, now)
        }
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

    private suspend fun <T> apiGet(path: String, parser: (BufferedSource) -> T): T {
        var lastStatus = 0
        for (attempt in 0 until 4) {
            val request = Request.Builder()
                .url(BASE_URL + path)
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
                    // fall through to backoff outside use block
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
                delay(700L * (attempt + 1))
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
        private val RESTRICTED_REGEX = Regex("restricted location|Eligibility", RegexOption.IGNORE_CASE)
    }
}
