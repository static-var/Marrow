package com.example.workflows

import kotlin.test.*

class RawAviTest {
    private class Chunk(val tag: String, val at: Int, val data: ByteArray)

    private fun ByteArray.u32(at: Int) = (0..3).sumOf { (this[at + it].toLong() and 0xFF) shl (it * 8) }.toInt()
    private fun ByteArray.tag(at: Int) = decodeToString(at, at + 4)

    /** Reads the chunks in [from] until [to]. The last one must end there. */
    private fun ByteArray.chunks(from: Int, to: Int): List<Chunk> {
        val chunks = mutableListOf<Chunk>()
        var at = from
        while (at < to) {
            val size = u32(at + 4)
            chunks += Chunk(tag(at), at, copyOfRange(at + 8, at + 8 + size))
            at += 8 + size
        }
        assertEquals(to, at)
        return chunks
    }

    @Test fun storesOneFrameAsPaddedBottomUpBgr() {
        val avi = RawAvi(width = 1, height = 2, frameRate = 240, sampleRate = 8_000)
        val file = ByteArray(avi.size(1)) { 0x55 }
        val pcm = ShortArray(33).also { it[0] = 0x1234; it[32] = -2 }
        assertEquals(file.size, avi.mux(bytes(1, 2, 3, 253, 254, 255), pcm, file))
        val movi = 324
        assertContentEquals("00db".encodeToByteArray() + bytes(8, 0, 0, 0), file.copyOfRange(movi, movi + 8))
        assertContentEquals(bytes(255, 254, 253, 0, 3, 2, 1, 0), file.copyOfRange(movi + 8, movi + 16))
        assertContentEquals(
            "01wb".encodeToByteArray() + bytes(66, 0, 0, 0, 0x34, 0x12), file.copyOfRange(movi + 16, movi + 26),
        )
        assertContentEquals(bytes(0xFE, 0xFF) + "idx1".encodeToByteArray(), file.copyOfRange(movi + 88, movi + 94))
    }

    @Test fun interleavesAndIndexesEveryFrame() {
        // 44,100 / 24 is 1837.5, so the audio chunks alternate between 1837 and 1838 samples.
        val avi = RawAvi(width = 3, height = 2, frameRate = 24, sampleRate = 44_100)
        val rgb = ByteArray(5 * 18) { (it * 7).toByte() }
        val pcm = ShortArray(avi.sampleCount(5)) { (it * 13 - 30_000).toShort() }
        assertEquals(9187, pcm.size)
        // A larger buffer with old data must not change the file.
        val file = ByteArray(avi.size(5) + 9) { 0x55 }
        val size = avi.mux(rgb, pcm, file)
        assertEquals(avi.size(5), size)
        assertTrue(file.drop(size).all { it.toInt() == 0x55 })

        val (riff) = file.chunks(0, size)
        assertEquals("RIFF", riff.tag)
        val (header, movi, index) = file.chunks(12, size)
        assertEquals(listOf("LIST", "LIST", "idx1"), listOf(header.tag, movi.tag, index.tag))
        val chunks = file.chunks(movi.at + 12, index.at)
        assertEquals(List(10) { if (it % 2 == 0) "00db" else "01wb" }, chunks.map { it.tag })
        assertEquals(listOf(1837, 1838, 1837, 1838, 1837), chunks.filter { it.tag == "01wb" }.map { it.data.size / 2 })

        val images = chunks.filter { it.tag == "00db" }.map { it.data }
        for (i in rgb.indices) {
            val row = i % 18 / 9
            val column = i % 9
            assertEquals(rgb[i], images[i / 18][(1 - row) * 12 + column / 3 * 3 + 2 - column % 3], "RGB byte $i")
        }
        val audio = chunks.filter { it.tag == "01wb" }.flatMap { it.data.asList() }
        assertEquals(pcm.flatMap { listOf(it.toByte(), (it.toInt() shr 8).toByte()) }, audio)

        assertEquals(chunks.size * 16, index.data.size)
        chunks.forEachIndexed { i, chunk ->
            assertEquals(chunk.tag, index.data.tag(i * 16))
            assertEquals(chunk.at, movi.at + 8 + index.data.u32(i * 16 + 8), "Offset $i")
            assertEquals(chunk.data.size, index.data.u32(i * 16 + 12), "Size $i")
        }
    }

    @Test fun rejectsBuffersThatDoNotMatch() {
        val avi = RawAvi(width = 2, height = 2, frameRate = 25, sampleRate = 8_000)
        val rgb = ByteArray(24)
        val pcm = ShortArray(640)
        val file = ByteArray(avi.size(2))
        assertFailsWith<IllegalArgumentException> { avi.mux(ByteArray(0), ShortArray(0), file) }
        for (size in listOf(23, 25)) assertFailsWith<IllegalArgumentException> { avi.mux(ByteArray(size), pcm, file) }
        for (size in listOf(639, 641)) assertFailsWith<IllegalArgumentException> { avi.mux(rgb, ShortArray(size), file) }
        assertFailsWith<IllegalArgumentException> { avi.mux(rgb, pcm, ByteArray(file.size - 1)) }
        val shared = ByteArray(12 * 200)
        assertFailsWith<IllegalArgumentException> { avi.mux(shared, ShortArray(avi.sampleCount(200)), shared) }
    }

    @Test fun rejectsFormatsAndSizesOutsideTheLimits() {
        for (side in listOf(0, -1, 32_768)) {
            assertFailsWith<IllegalArgumentException> { RawAvi(side, 1, 30, 48_000) }
            assertFailsWith<IllegalArgumentException> { RawAvi(1, side, 30, 48_000) }
        }
        for (rate in listOf(0, 241)) assertFailsWith<IllegalArgumentException> { RawAvi(1, 1, rate, 48_000) }
        for (rate in listOf(7_999, 192_001)) assertFailsWith<IllegalArgumentException> { RawAvi(1, 1, 30, rate) }

        val hd = RawAvi(1920, 1080, 30, 48_000)
        // 332 + 345 * (6,220,800 + 48 + 3,200)
        assertEquals(2_147_296_892, hd.size(345))
        for (frames in listOf(-1, 0, 346, Int.MAX_VALUE)) {
            assertFailsWith<IllegalArgumentException> { hd.size(frames) }
        }
        val largest = RawAvi(32_767, 32_767, 1, 8_000)
        for (frames in listOf(1, Int.MAX_VALUE)) assertFailsWith<IllegalArgumentException> { largest.size(frames) }
    }
}
