package com.example.data.repository

import com.example.data.network.BinanceFuturesClient
import com.example.domain.model.Candle
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveCandleRepositoryTest {

    private val client = BinanceFuturesClient(
        okHttpClient = OkHttpClient(),
        moshi = Moshi.Builder().addLast(KotlinJsonAdapterFactory()).build(),
    )

    @Test
    fun `parseWsKlineEvent extracts live forming and closed klines`() {
        val rawJson = """
            {
              "e": "kline",
              "E": 1700000050000,
              "s": "SOLUSDT",
              "k": {
                "t": 1700000000000,
                "T": 1700000899999,
                "s": "SOLUSDT",
                "i": "15m",
                "o": "142.10",
                "c": "141.75",
                "h": "142.45",
                "l": "141.60",
                "v": "1200.5",
                "q": "170420.25",
                "x": false
              }
            }
        """.trimIndent()

        val candle = client.parseWsKlineEvent(rawJson)
        assertNotNull(candle)
        assertEquals(1700000000000L, candle!!.t)
        assertEquals(142.10, candle.o, 1e-6)
        assertEquals(142.45, candle.h, 1e-6)
        assertEquals(141.60, candle.l, 1e-6)
        assertEquals(141.75, candle.c, 1e-6)
        assertEquals(170420.25, candle.v, 1e-6)
        assertFalse(candle.closed)
    }

    @Test
    fun `mergeCandle updates forming candle in place and appends newer candle`() {
        val base = listOf(
            Candle(1000L, 10.0, 11.0, 9.5, 10.5, 100.0, closed = true),
            Candle(2000L, 10.5, 10.8, 10.2, 10.4, 50.0, closed = false),
        )
        val tickUpdate = Candle(2000L, 10.5, 10.9, 10.1, 10.2, 75.0, closed = false)
        val updated = LiveCandleRepository.mergeCandle(base, tickUpdate)
        assertEquals(2, updated.size)
        assertEquals(10.2, updated.last().c, 1e-6)
        assertEquals(75.0, updated.last().v, 1e-6)

        val nextBar = Candle(3000L, 10.2, 10.3, 9.9, 10.0, 20.0, closed = false)
        val appended = LiveCandleRepository.mergeCandle(updated, nextBar)
        assertEquals(3, appended.size)
        assertTrue(appended.last().t == 3000L)
    }
}
