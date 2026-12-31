package com.example.workflows

import kotlin.test.*

class NumbersTest {
    @Test fun sumsPastTheIntRange() {
        assertEquals(6_442_450_941, exactSum(IntArray(3) { Int.MAX_VALUE }))
        assertEquals(-2_147_483_648_000, exactSum(IntArray(1000) { Int.MIN_VALUE }))
        assertEquals(-1, exactSum(intArrayOf(Int.MIN_VALUE, Int.MAX_VALUE)))
        assertEquals(5_000_050_000, exactSum(IntArray(100_000) { it + 1 }))
        assertEquals(0, exactSum(IntArray(0)))
    }

    @Test fun squaresPastTheIntRange() {
        assertEquals(1_073_741_824_000, sumOfSquares(ShortArray(1000) { Short.MIN_VALUE }))
        assertEquals(30, sumOfSquares(shortArrayOf(1, -2, 3, -4)))
        // n(n + 1)(2n + 1) / 6
        assertEquals(333_383_335_000, sumOfSquares(ShortArray(10_000) { (it + 1).toShort() }))
        assertEquals(0, sumOfSquares(ShortArray(0)))
    }
}
