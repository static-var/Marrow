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

/** The idiomatic Kotlin count. It is not tuned for speed. */
private fun kotlinLineBreaks(text: ByteArray): Int = text.count { it == LINE_BREAK }

private fun bloodLineBreaks(text: ByteArray): Int = Bindings.lineBreaks(text).toInt()

private fun bloodLineBreaksLoop(text: ByteArray): Int = Bindings.lineBreaksLoop(text).toInt()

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

/**
 * [text] never starts with a line break, so toggling the first byte changes the count on every call.
 * Inlining keeps the call to [blood] direct.
 */
private inline fun lineBreaks(size: Int, crossinline blood: (ByteArray) -> Int): Workload {
    val source = text(size)
    val text = source.copyOf()
    return Workload(
        kotlin = { calls ->
            source.copyInto(text)
            batch(calls) {
                text[0] = if (it % 2 == 0) LINE_BREAK else SPACE
                kotlinLineBreaks(text)
            }
        },
        blood = { calls ->
            source.copyInto(text)
            batch(calls) {
                text[0] = if (it % 2 == 0) LINE_BREAK else SPACE
                blood(text)
            }
        },
        verify = { check(kotlinLineBreaks(text) == blood(text)) { "The counts differ" } },
    )
}

/** Compares every counter with a count that is known from how the input was made. */
private fun checkLineBreaks() {
    val counters = mapOf(
        "Kotlin count" to ::kotlinLineBreaks,
        "Blood line_breaks" to ::bloodLineBreaks,
        "Blood line_breaks_loop" to ::bloodLineBreaksLoop,
    )
    fun checkAll(content: String, text: ByteArray, expected: Int) {
        for ((name, count) in counters) {
            val actual = count(text)
            check(actual == expected) { "$name returned $actual for ${text.size} bytes with $content, expected $expected" }
        }
    }

    // All short tails, and both sides of the 512-byte and 32,640-byte limits in std.bytes.count_byte.
    val sizes = (0..1_100) + (32_639..32_641) + (65_279..65_281) + (65_535..65_537)
    // Bytes that a wrong comparison could take for a line break.
    val otherBytes = byteArrayOf(0x00, 0x09, 0x0B, 0x0D, 0x8A.toByte(), 0xFF.toByte())
    val random = Random(1)
    for (size in sizes) {
        val none = ByteArray(size) { otherBytes[it % otherBytes.size] }
        checkAll("no line breaks", none, 0)
        checkAll("only line breaks", ByteArray(size) { LINE_BREAK }, size)
        if (size > 0) checkAll("a line break at the end", none.copyOf().also { it[size - 1] = LINE_BREAK }, 1)

        var expected = 0
        val mixed = ByteArray(size) {
            if (random.nextInt(4) == 0) LINE_BREAK.also { expected++ } else otherBytes.random(random)
        }
        checkAll("mixed bytes", mixed, expected)
    }
    println("All line break counters are correct for ${sizes.size} sizes")
}

private val warmUpTime = 600.milliseconds
private const val WARM_UP_CALLS = 200
private const val ROUNDS = 15
private const val ELEMENTS_PER_BATCH = 30_000_000

/** Arguments: workload, size, and which side goes first. Or only `check`, to test the line break counters. */
fun main(args: Array<String>) {
    if (args.singleOrNull() == "check") return checkLineBreaks()
    val (name, sizeText, first) = args
    val size = sizeText.toInt()
    val workload = when (name) {
        "downmix" -> downmix(size)
        "line_breaks" -> lineBreaks(size) { bloodLineBreaks(it) }
        "line_breaks_loop" -> lineBreaks(size) { bloodLineBreaksLoop(it) }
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
