package dev.staticvar.marrow.bench

import dev.staticvar.marrow.Marrow
import kotlin.random.Random
import kotlin.time.TimeSource

private fun kotlinGray(rgb: ByteArray, gray: ByteArray) {
    require(rgb !== gray)
    require(gray.size <= rgb.size / 3)
    for (i in gray.indices) {
        val j = i * 3
        val r = rgb[j].toInt() and 255
        val g = rgb[j + 1].toInt() and 255
        val b = rgb[j + 2].toInt() and 255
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

private fun median(times: List<Double>): Double {
    val sorted = times.sorted()
    return (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2
}

private fun compare(name: String, kotlin: () -> Double, blood: () -> Double) {
    val k = mutableListOf<Double>()
    val b = mutableListOf<Double>()
    repeat(22) { i ->
        val first = if (i % 2 == 0) kotlin() else blood()
        val second = if (i % 2 == 0) blood() else kotlin()
        if (i >= 10) {
            k += if (i % 2 == 0) first else second
            b += if (i % 2 == 0) second else first
        }
    }
    println("$name,${median(k)},${median(b)}")
}

/** Diagnoses the cost of one scalar call. */
private fun compareDivide() {
    val divisor = Random(42).nextInt(2, 10)
    compare("divide", { time(100000) { it / divisor } }, { time(100000) { Marrow.divide(it, divisor) } })
    repeat(100000) { check(it / divisor == Marrow.divide(it, divisor)) }
}

private fun compareGrayscale(n: Int) {
    val input = Random(n).nextBytes(3 * n)
    val k = ByteArray(n)
    val b = ByteArray(n)
    kotlinGray(input, k)
    Marrow.grayscale(input, b)
    check(k.contentEquals(b))
    val count = (20_000_000 / n).coerceIn(10, 100_000)
    // Reads a different output pixel after each call without a timed division.
    val mask = n.takeHighestOneBit() - 1
    compare(n.toString(),
        { time(count) { kotlinGray(input, k); k[it and mask].toInt() } },
        { time(count) { Marrow.grayscale(input, b); b[it and mask].toInt() } })
    check(k.contentEquals(b))
}

/** Runs every row, or only the row named by the first argument. */
fun main(args: Array<String>) {
    val only = args.firstOrNull()
    println("pixels,kotlin_ns,blood_ns")
    if (only == null || only == "divide") compareDivide()
    for (n in listOf(1, 21, 1365, 21845, 349525, 1920 * 1080)) {
        if (only == null || only == n.toString()) compareGrayscale(n)
    }
    check(sink != 0)
}
