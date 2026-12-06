package com.example.data.network

import com.squareup.moshi.JsonClass
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.math.BigDecimal
import java.math.RoundingMode
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

@JsonClass(generateAdapter = true)
data class FuturesBalanceDto(
    val asset: String = "",
    val balance: String = "0",
    val availableBalance: String = "0",
)

@JsonClass(generateAdapter = true)
data class FuturesPositionRiskDto(
    val symbol: String = "",
    val positionAmt: String = "0",
    val entryPrice: String = "0",
    val markPrice: String = "0",
    val unRealizedProfit: String = "0",
    val leverage: String = "20",
    val isolatedMargin: String = "0",
)

@JsonClass(generateAdapter = true)
data class FuturesOrderResponseDto(
    val orderId: Long = 0L,
    val symbol: String = "",
    val status: String = "",
    val side: String = "",
    val type: String = "",
    val avgPrice: String? = null,
    val executedQty: String? = null,
    val origQty: String? = null,
)

@JsonClass(generateAdapter = true)
data class BinanceErrorDto(
    val code: Int = 0,
    val msg: String = "",
)

data class LiveOrderExecutionResult(
    val orderId: Long,
    val avgPrice: Double,
    val executedQty: Double,
    val slOrderId: Long?,
    val tpOrderId: Long?,
    val protectionWarning: String? = null,
)

@Singleton
class BinanceSignedClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val moshi: Moshi,
) {
    private val balanceAdapter = moshi.adapter<List<FuturesBalanceDto>>(
        Types.newParameterizedType(List::class.java, FuturesBalanceDto::class.java),
    )
    private val positionAdapter = moshi.adapter<List<FuturesPositionRiskDto>>(
        Types.newParameterizedType(List::class.java, FuturesPositionRiskDto::class.java),
    )
    private val orderAdapter = moshi.adapter(FuturesOrderResponseDto::class.java)
    private val errorAdapter = moshi.adapter(BinanceErrorDto::class.java)

    suspend fun fetchUsdtBalance(
        apiKey: String,
        apiSecret: String,
        useTestnet: Boolean,
    ): Double {
        val raw = signedRequest(
            method = "GET",
            path = "/fapi/v2/balance",
            params = emptyList(),
            apiKey = apiKey,
            apiSecret = apiSecret,
            useTestnet = useTestnet,
        )
        val items = balanceAdapter.fromJson(raw).orEmpty()
        val usdt = items.firstOrNull { it.asset.equals("USDT", ignoreCase = true) }
        return usdt?.availableBalance?.toDoubleOrNull()
            ?: usdt?.balance?.toDoubleOrNull()
            ?: 0.0
    }

    suspend fun fetchOpenPositions(
        apiKey: String,
        apiSecret: String,
        useTestnet: Boolean,
    ): List<FuturesPositionRiskDto> {
        val raw = signedRequest(
            method = "GET",
            path = "/fapi/v2/positionRisk",
            params = emptyList(),
            apiKey = apiKey,
            apiSecret = apiSecret,
            useTestnet = useTestnet,
        )
        return positionAdapter.fromJson(raw).orEmpty()
            .filter { (it.positionAmt.toDoubleOrNull() ?: 0.0) != 0.0 }
    }

    suspend fun ensureIsolatedAndLeverage(
        apiKey: String,
        apiSecret: String,
        symbol: String,
        leverage: Int,
        useTestnet: Boolean,
    ) {
        try {
            signedRequest(
                method = "POST",
                path = "/fapi/v1/marginType",
                params = listOf("symbol" to symbol, "marginType" to "ISOLATED"),
                apiKey = apiKey,
                apiSecret = apiSecret,
                useTestnet = useTestnet,
            )
        } catch (e: BinanceApiException.HttpError) {
            // -4046: No need to change margin type (already ISOLATED)
            if (!e.detail.contains("-4046")) throw e
        }

        signedRequest(
            method = "POST",
            path = "/fapi/v1/leverage",
            params = listOf("symbol" to symbol, "leverage" to leverage.toString()),
            apiKey = apiKey,
            apiSecret = apiSecret,
            useTestnet = useTestnet,
        )
    }

    suspend fun placeSellShortBracketOrder(
        apiKey: String,
        apiSecret: String,
        symbol: String,
        rules: SymbolTradingRules,
        marginUsdt: Double,
        leverage: Int,
        referencePrice: Double,
        slPrice: Double,
        tpPrice: Double,
        useTestnet: Boolean,
    ): LiveOrderExecutionResult {
        val targetNotional = marginUsdt * leverage
        if (targetNotional < rules.minNotional) {
            throw BinanceApiException.HttpError(
                400,
                "Notional $${String.format(java.util.Locale.US, "%.2f", targetNotional)} ($marginUsdt x ${leverage}x) is below $symbol min notional $${rules.minNotional}. Increase leverage.",
            )
        }

        val rawQty = targetNotional / referencePrice
        val qtyStr = floorToStep(rawQty, rules.stepSize)
        val qtyVal = qtyStr.toDoubleOrNull() ?: 0.0
        if (qtyVal <= 0.0 || qtyVal < rules.minQty) {
            throw BinanceApiException.HttpError(
                400,
                "Computed quantity $qtyStr is below $symbol minQty ${rules.minQty}.",
            )
        }

        ensureIsolatedAndLeverage(apiKey, apiSecret, symbol, leverage, useTestnet)

        val entryRaw = signedRequest(
            method = "POST",
            path = "/fapi/v1/order",
            params = listOf(
                "symbol" to symbol,
                "side" to "SELL",
                "type" to "MARKET",
                "quantity" to qtyStr,
                "newOrderRespType" to "RESULT",
            ),
            apiKey = apiKey,
            apiSecret = apiSecret,
            useTestnet = useTestnet,
        )
        val entryOrder = orderAdapter.fromJson(entryRaw)
            ?: throw BinanceApiException.HttpError(500, "Empty order response")

        val filledQty = entryOrder.executedQty?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: qtyVal
        val filledAvgPrice = entryOrder.avgPrice?.toDoubleOrNull()?.takeIf { it > 0.0 } ?: referencePrice

        var slOrderId: Long? = null
        var tpOrderId: Long? = null
        var warning: String? = null

        try {
            val slRaw = signedRequest(
                method = "POST",
                path = "/fapi/v1/order",
                params = listOf(
                    "symbol" to symbol,
                    "side" to "BUY",
                    "type" to "STOP_MARKET",
                    "stopPrice" to roundToTick(slPrice, rules.tickSize),
                    "closePosition" to "true",
                    "workingType" to "MARK_PRICE",
                ),
                apiKey = apiKey,
                apiSecret = apiSecret,
                useTestnet = useTestnet,
            )
            slOrderId = orderAdapter.fromJson(slRaw)?.orderId
        } catch (e: Exception) {
            warning = "SL order failed: ${e.message}"
        }

        try {
            val tpRaw = signedRequest(
                method = "POST",
                path = "/fapi/v1/order",
                params = listOf(
                    "symbol" to symbol,
                    "side" to "BUY",
                    "type" to "TAKE_PROFIT_MARKET",
                    "stopPrice" to roundToTick(tpPrice, rules.tickSize),
                    "closePosition" to "true",
                    "workingType" to "MARK_PRICE",
                ),
                apiKey = apiKey,
                apiSecret = apiSecret,
                useTestnet = useTestnet,
            )
            tpOrderId = orderAdapter.fromJson(tpRaw)?.orderId
        } catch (e: Exception) {
            warning = listOfNotNull(warning, "TP order failed: ${e.message}").joinToString(" | ")
        }

        return LiveOrderExecutionResult(
            orderId = entryOrder.orderId,
            avgPrice = filledAvgPrice,
            executedQty = filledQty,
            slOrderId = slOrderId,
            tpOrderId = tpOrderId,
            protectionWarning = warning,
        )
    }

    suspend fun closeShortPosition(
        apiKey: String,
        apiSecret: String,
        symbol: String,
        quantity: Double,
        stepSize: String,
        useTestnet: Boolean,
    ): Double? {
        runCatching {
            signedRequest(
                method = "DELETE",
                path = "/fapi/v1/allOpenOrders",
                params = listOf("symbol" to symbol),
                apiKey = apiKey,
                apiSecret = apiSecret,
                useTestnet = useTestnet,
            )
        }
        val qtyStr = floorToStep(quantity, stepSize)
        val raw = signedRequest(
            method = "POST",
            path = "/fapi/v1/order",
            params = listOf(
                "symbol" to symbol,
                "side" to "BUY",
                "type" to "MARKET",
                "quantity" to qtyStr,
                "reduceOnly" to "true",
                "newOrderRespType" to "RESULT",
            ),
            apiKey = apiKey,
            apiSecret = apiSecret,
            useTestnet = useTestnet,
        )
        return orderAdapter.fromJson(raw)?.avgPrice?.toDoubleOrNull()?.takeIf { it > 0.0 }
    }

    suspend fun fetchCurrentPublicIp(): String? {
        val candidates = listOf(
            "https://api.ipify.org?format=text",
            "https://api64.ipify.org?format=text",
            "https://checkip.amazonaws.com",
        )
        for (url in candidates) {
            val ip = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("Cache-Control", "no-store")
                    .get()
                    .build()
                okHttpClient.newCall(request).await().use { res ->
                    if (!res.isSuccessful) return@use null
                    val raw = res.body?.string()?.trim().orEmpty()
                    if (raw.isNotEmpty() && raw.length <= 45 && IP_REGEX.matches(raw)) raw else null
                }
            }.getOrNull()
            if (!ip.isNullOrBlank()) return ip
        }
        return null
    }

    suspend fun diagnoseMinus2015Cause(
        apiKey: String,
        apiSecret: String,
        @Suppress("UNUSED_PARAMETER") useTestnet: Boolean = false,
    ): String? {
        val cleanKey = apiKey.trim()
        val cleanSecret = apiSecret.trim()
        if (cleanKey.isEmpty() || cleanSecret.isEmpty()) return null

        val query = "recvWindow=5000&timestamp=${System.currentTimeMillis()}"
        val sig = hmacSha256Hex(cleanSecret, query)
        val req = Request.Builder()
            .url("https://api.binance.com/api/v3/account?$query&signature=$sig")
            .header("X-MBX-APIKEY", cleanKey)
            .header("Cache-Control", "no-store")
            .get()
            .build()

        return runCatching {
            okHttpClient.newCall(req).await().use { res ->
                val bodyStr = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                if (res.isSuccessful) {
                    "Your IP whitelist & key ARE valid, so your IP is accepted — open Binance API Management and check 'Enable Futures' on this key."
                } else {
                    val code = runCatching { errorAdapter.fromJson(bodyStr)?.code }.getOrNull()
                    if (code == -2015) {
                        "Binance Mainnet Futures still rejects this key/IP (-2015). Wait ~30s after saving your IP whitelist, verify 'Enable Futures' is ticked, and confirm this is a Mainnet key."
                    } else {
                        null
                    }
                }
            }
        }.getOrNull()
    }

    private suspend fun signedRequest(
        method: String,
        path: String,
        params: List<Pair<String, String>>,
        apiKey: String,
        apiSecret: String,
        @Suppress("UNUSED_PARAMETER") useTestnet: Boolean,
    ): String {
        val cleanKey = apiKey.trim()
        val cleanSecret = apiSecret.trim()
        if (cleanKey.isEmpty() || cleanSecret.isEmpty()) {
            throw BinanceApiException.HttpError(401, "Binance API key and secret are required.")
        }
        val allParams = params + listOf(
            "recvWindow" to "5000",
            "timestamp" to System.currentTimeMillis().toString(),
        )
        val query = allParams.joinToString("&") { (k, v) -> "$k=$v" }
        val signature = hmacSha256Hex(cleanSecret, query)
        val fullQuery = "$query&signature=$signature"
        val base = BinanceFuturesClient.BASE_URL

        val builder = Request.Builder()
            .header("X-MBX-APIKEY", cleanKey)
            .header("Cache-Control", "no-store")

        val request = when (method) {
            "GET" -> builder.url("$base$path?$fullQuery").get().build()
            "DELETE" -> builder.url("$base$path?$fullQuery").delete().build()
            else -> builder.url("$base$path?$fullQuery")
                .post("".toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
        }

        val response = try {
            okHttpClient.newCall(request).await()
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: IOException) {
            throw BinanceApiException.NetworkError
        }

        return response.use { res ->
            val bodyStr = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
            if (res.code == 451) {
                throw BinanceApiException.RestrictedRegion
            }
            if (!res.isSuccessful) {
                val parsed = runCatching { errorAdapter.fromJson(bodyStr) }.getOrNull()
                val detail = if (parsed != null && parsed.code != 0) {
                    "Binance ${parsed.code}: ${parsed.msg}"
                } else {
                    "HTTP ${res.code} ${bodyStr.take(140)}"
                }
                if (res.code == 403 && bodyStr.contains("restricted location", ignoreCase = true)) {
                    throw BinanceApiException.RestrictedRegion
                }
                val code = parsed?.code ?: res.code
                if (code == -2015 ||
                    bodyStr.contains("Invalid API-key, IP, or permissions", ignoreCase = true) ||
                    (res.code == 403 && !bodyStr.contains("restricted location", ignoreCase = true))
                ) {
                    throw BinanceApiException.ApiKeyIpOrPermissionError(code, detail)
                }
                if (code == -2014 || code == -1022) {
                    throw BinanceApiException.InvalidCredentialsError(code, detail)
                }
                throw BinanceApiException.HttpError(res.code, detail)
            }
            bodyStr
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
        cont.invokeOnCancellation { cancel() }
        enqueue(
            object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) cont.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) cont.resume(response) else response.close()
                }
            },
        )
    }

    companion object {
        fun hmacSha256Hex(secret: String, payload: String): String {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            val bytes = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(bytes.size * 2)
            for (b in bytes) {
                sb.append(String.format("%02x", b.toInt() and 0xFF))
            }
            return sb.toString()
        }

        fun floorToStep(value: Double, stepSize: String): String {
            if (value <= 0.0) return "0"
            val step = stepSize.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal("0.001")
            val valBd = BigDecimal.valueOf(value)
            val units = valBd.divide(step, 0, RoundingMode.FLOOR)
            return units.multiply(step).stripTrailingZeros().toPlainString()
        }

        fun roundToTick(price: Double, tickSize: String): String {
            if (price <= 0.0) return "0"
            val tick = tickSize.toBigDecimalOrNull()?.takeIf { it > BigDecimal.ZERO } ?: BigDecimal("0.01")
            val priceBd = BigDecimal.valueOf(price)
            val units = priceBd.divide(tick, 0, RoundingMode.HALF_UP)
            return units.multiply(tick).stripTrailingZeros().toPlainString()
        }

        private val IP_REGEX = Regex("^[0-9a-fA-F.:]+$")
    }
}
