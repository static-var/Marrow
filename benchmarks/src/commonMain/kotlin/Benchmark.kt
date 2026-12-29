package dev.staticvar.marrow.bench

import dev.staticvar.marrow.Marrow
import kotlin.random.Random
import kotlin.time.TimeSource

private fun kotlinGray(rgb: ByteArray, gray: ByteArray) {
    var j = 0
    for (i in gray.indices) {
        val r = rgb[j++].toInt() and 255
        val g = rgb[j++].toInt() and 255
        val b = rgb[j++].toInt() and 255
        gray[i] = ((77 * r + 150 * g + 29 * b + 128) ushr 8).toByte()
    }
}

private var sink = 0

private inline fun time(count: Int, call: (Int) -> Int): Double {
    var result = 0
    val start = TimeSource.Monotonic.markNow()
    repeat(count) { result += call(it) }
    val elapsed = start.elapsedNow().inWholeNanoseconds
    sink = sink * 31 + result
    return elapsed.toDouble() / count
}

private fun compare(name: String, kotlin: () -> Double, blood: () -> Double) {
    val k = mutableListOf<Double>()
    val b = mutableListOf<Double>()
    repeat(20) { i ->
        val first = if (i % 2 == 0) kotlin() else blood()
        val second = if (i % 2 == 0) blood() else kotlin()
        if (i >= 9) {
            k += if (i % 2 == 0) first else second
            b += if (i % 2 == 0) second else first
        }
    }
    println("$name,${k.sorted()[5]},${b.sorted()[5]}")
}

fun main() {
    println("pixels,kotlin_ns,blood_ns")
    val divisor = Random(42).nextInt(2, 10)
    compare("divide", { time(100000) { it / divisor } }, { time(100000) { Marrow.divide(it, divisor) } })
    for (n in listOf(1, 21, 1365, 21845, 349525, 1920 * 1080)) {
        val input = Random(n).nextBytes(3 * n)
        val k = ByteArray(n)
        val b = ByteArray(n)
        kotlinGray(input, k)
        Marrow.grayscale(input, b)
        check(k.contentEquals(b))
        val count = (1000000 / n).coerceIn(2, 50000)
        compare(n.toString(),
            { time(count) { kotlinGray(input, k); k[it % n].toInt() } },
            { time(count) { Marrow.grayscale(input, b); b[it % n].toInt() } })
        check(k.contentEquals(b))
    }
    check(sink != 0)
}
