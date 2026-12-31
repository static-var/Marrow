package dev.staticvar.marrow.launch

import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

private const val LINE_BREAK = '\n'.code.toByte()
private const val SPACE = ' '.code.toByte()

private fun kotlinDownmix(stereo: ShortArray, mono: ShortArray) {
    require(stereo.size == mono.size * 2)
    for (i in mono.indices) {
        mono[i] = ((stereo[i * 2] + stereo[i * 2 + 1]) / 2).toShort()
    }
}

private fun bloodDownmix(stereo: ShortArray, mono: ShortArray) {
    require(stereo.size == mono.size * 2)
    Bindings.downmix(stereo, mono)
}

private fun kotlinLineBreaks(text: ByteArray): Int = text.count { it == LINE_BREAK }

private fun bloodLineBreaks(text: ByteArray): Int = Bindings.lineBreaks(text).toInt()

/** The time per call and a checksum of all results. */
private class Batch(val ns: Double, val checksum: Long)

private inline fun batch(calls: Int, call: (Int) -> Int): Batch {
    var checksum = 0L
    val start = TimeSource.Monotonic.markNow()
    for (i in 0 until calls) checksum = checksum * 31 + call(i)
    return Batch(start.elapsedNow().inWholeNanoseconds.toDouble() / calls, checksum)
}

/** Runs both sides on the same input. [verify] compares complete outputs after each pair, outside the timer. */
private class Workload(
    val kotlin: (calls: Int) -> Batch,
    val blood: (calls: Int) -> Batch,
    val verify: () -> Unit,
)

private fun largestIndexMask(size: Int) = size.takeHighestOneBit() - 1

/** Each call sees one changed input sample, so its result cannot come from an earlier call. */
private fun downmix(frames: Int): Workload {
    val source = ShortArray(frames * 2).also { samples ->
        val random = Random(frames)
        for (i in samples.indices) samples[i] = random.nextInt().toShort()
    }
    val stereo = source.copyOf()
    val expected = ShortArray(frames)
    val actual = ShortArray(frames)
    val mask = largestIndexMask(stereo.size)
    return Workload(
        kotlin = { calls ->
            source.copyInto(stereo)
            batch(calls) {
                stereo[it and mask] = it.toShort()
                kotlinDownmix(stereo, expected)
                expected[(it and mask) / 2].toInt()
            }
        },
        blood = { calls ->
            source.copyInto(stereo)
            batch(calls) {
                stereo[it and mask] = it.toShort()
                bloodDownmix(stereo, actual)
                actual[(it and mask) / 2].toInt()
            }
        },
        verify = { check(expected.contentEquals(actual)) { "The mono samples differ" } },
    )
}

/** ASCII words in lines of up to 100 bytes. */
private fun text(size: Int): ByteArray {
    val random = Random(size)
    var lineEnd = random.nextInt(1, 100)
    return ByteArray(size) { i ->
        when {
            i == lineEnd -> LINE_BREAK.also { lineEnd = i + random.nextInt(1, 100) }
            random.nextInt(6) == 0 -> SPACE
            else -> random.nextInt('a'.code, 'z'.code + 1).toByte()
        }
    }
}

/** Each call sees one changed input byte, so its result cannot come from an earlier call. */
private fun lineBreaks(size: Int): Workload {
    val source = text(size)
    val text = source.copyOf()
    val mask = largestIndexMask(size)
    return Workload(
        kotlin = { calls ->
            source.copyInto(text)
            batch(calls) {
                text[it and mask] = if (it % 2 == 0) LINE_BREAK else SPACE
                kotlinLineBreaks(text)
            }
        },
        blood = { calls ->
            source.copyInto(text)
            batch(calls) {
                text[it and mask] = if (it % 2 == 0) LINE_BREAK else SPACE
                bloodLineBreaks(text)
            }
        },
        verify = { check(kotlinLineBreaks(text) == bloodLineBreaks(text)) { "The counts differ" } },
    )
}

private val warmUpTime = 600.milliseconds
private const val WARM_UP_CALLS = 200
private const val ROUNDS = 15
private const val ELEMENTS_PER_BATCH = 30_000_000

/** Arguments: workload, size, and which side goes first. */
fun main(args: Array<String>) {
    val (name, sizeText, first) = args
    val size = sizeText.toInt()
    val workload = when (name) {
        "downmix" -> downmix(size)
        "line_breaks" -> lineBreaks(size)
        else -> error("Unknown workload $name")
    }
    val calls = (ELEMENTS_PER_BATCH / size).coerceIn(10, 100_000)

    fun pair(kotlinFirst: Boolean): Pair<Double, Double> {
        val early = if (kotlinFirst) null else workload.blood(calls)
        val kotlin = workload.kotlin(calls)
        val blood = early ?: workload.blood(calls)
        check(kotlin.checksum == blood.checksum) { "The results differ" }
        workload.verify()
        return kotlin.ns to blood.ns
    }

    val start = TimeSource.Monotonic.markNow()
    var warmUps = 0
    while (start.elapsedNow() < warmUpTime || warmUps * calls < WARM_UP_CALLS) pair(warmUps++ % 2 == 0)

    println("workload,size,round,first,calls,kotlin_ns,blood_ns")
    repeat(ROUNDS) { round ->
        val kotlinFirst = (round % 2 == 0) == (first == "kotlin")
        val (kotlin, blood) = pair(kotlinFirst)
        println("$name,$size,${round + 1},${if (kotlinFirst) "kotlin" else "blood"},$calls,$kotlin,$blood")
    }
}
