
package com.example.mysoshaven.repository

import kotlinx.coroutines.runBlocking
import org.junit.Test

class OverpassTest {
    @Test
    fun testOverpass() = runBlocking {
        val repo = OverpassRepository()
        val result = repo.getNearbySafeZones(3.1390, 101.6869, 5000)
        println("Result is: $result")
    }
}