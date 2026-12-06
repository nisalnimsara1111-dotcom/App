package com.example.data.network

import org.junit.Assert.assertEquals
import org.junit.Test

class BinanceSignedClientTest {

    @Test
    fun `hmacSha256Hex matches official Binance API test vector`() {
        val secret = "NhqPtmdSJYdKjVHjA7PZj4Mge3R5YNiP1e3UZjInClVN65XAbvqqM6A7H5fATj0j"
        val query = "symbol=LTCBTC&side=BUY&type=LIMIT&timeInForce=GTC&quantity=1&price=0.1&recvWindow=5000&timestamp=1499827319559"
        val expected = "c8db56825ae71d6d79447849e617115f4a920fa2acdcab2b053c4b2838bd6b71"
        assertEquals(expected, BinanceSignedClient.hmacSha256Hex(secret, query))
    }

    @Test
    fun `floorToStep floors down without exceeding available step precision`() {
        assertEquals("0.069", BinanceSignedClient.floorToStep(0.069999, "0.001"))
        assertEquals("142", BinanceSignedClient.floorToStep(142.99, "1"))
        assertEquals("0.5", BinanceSignedClient.floorToStep(0.54, "0.1"))
        assertEquals("0", BinanceSignedClient.floorToStep(0.0, "0.001"))
    }

    @Test
    fun `roundToTick aligns prices to Binance tickSize`() {
        assertEquals("142.31", BinanceSignedClient.roundToTick(142.314, "0.01"))
        assertEquals("0.000398", BinanceSignedClient.roundToTick(0.0003984, "0.000001"))
        assertEquals("68500", BinanceSignedClient.roundToTick(68500.0, "0.10"))
    }
}
