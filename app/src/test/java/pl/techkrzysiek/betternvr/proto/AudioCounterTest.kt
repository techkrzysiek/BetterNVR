package pl.techkrzysiek.betternvr.proto

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AudioCounterTest {
    private fun distance(a: Int, b: Int) = Math.floorMod(a - b + 32768, 65536) - 32768

    /** 20 pictures and ~16 sound frames a second; returns the largest distance between the two counters. */
    private fun play(c: AudioCounter, fromMs: Int, toMs: Int, audioAhead: Int): Int {
        var worst = 0
        var picture = 0
        var last: Int? = null
        for (t in fromMs until toMs) {
            if (t % 50 == 0) { picture = Math.floorMod(t, 65536); c.video(picture) }
            if (t % 64 == 0) {
                val ms = c.audio(Math.floorMod(t + audioAhead, 65536))
                worst = maxOf(worst, abs(distance(ms, picture)))
                last?.let { assertEquals("even steps at $t", 64, distance(ms, it)) }
                last = ms
            }
        }
        return worst
    }

    @Test
    fun separateCountersAreJoined() {
        for (ahead in listOf(-9711, -28143, 26386, 3075, 32767, -1500)) {
            val worst = play(AudioCounter(), 0, 200_000, ahead)
            assertTrue("$ahead: $worst ms apart", worst <= 64)
        }
    }

    @Test
    fun commonCounterIsNotTouched() {
        for (ahead in listOf(0, -250, 400)) {
            val c = AudioCounter()
            for (t in 0 until 200_000 step 50) {
                c.video(Math.floorMod(t, 65536))
                val ms = Math.floorMod(t + ahead, 65536)
                assertEquals(ms, c.audio(ms))
            }
        }
    }

    @Test
    fun newDistanceAfterReconnect() {
        val c = AudioCounter()
        play(c, 0, 10_000, -9711)
        assertTrue(play(c, 12_000, 30_000, 26_386) <= 64)
        assertTrue(play(c, 30_000, 50_000, 0) <= 64)
    }

    @Test
    fun soundGoesOnWithoutPicture() {
        val c = AudioCounter()
        c.video(1000)
        var last = c.audio(40_000)
        for (i in 1..300) {
            val ms = c.audio(Math.floorMod(40_000 + i * 64, 65536))
            assertEquals(64, distance(ms, last))
            last = ms
        }
    }

    @Test
    fun parserJoinsCounters() {
        val parser = DhavParser()
        val out = mutableListOf<DhavFrame>()
        parser.feed(frame(DhavFrame.TYPE_I, 500) + frame(DhavFrame.TYPE_AUDIO, 56_325) + frame(DhavFrame.TYPE_P, 550) +
            frame(DhavFrame.TYPE_AUDIO, 56_389)) { out += it }
        assertEquals(listOf(500, 500, 550, 564), out.map { it.msCounter })
        parser.reset()
        out.clear()
        parser.feed(frame(DhavFrame.TYPE_I, 500) + frame(DhavFrame.TYPE_AUDIO, 530)) { out += it }
        assertEquals(listOf(500, 530), out.map { it.msCounter })
    }

    private fun frame(type: Int, ms: Int): ByteArray {
        val payload = byteArrayOf(0, 0, 1, 0x65, 1, 2, 3, 4)
        val total = 24 + payload.size + 8
        val b = ByteArray(total)
        "DHAV".toByteArray().copyInto(b)
        b[4] = type.toByte()
        le32(b, 12, total)
        b[20] = ms.toByte(); b[21] = (ms shr 8).toByte()
        payload.copyInto(b, 24)
        "dhav".toByteArray().copyInto(b, total - 8)
        le32(b, total - 4, total)
        return b
    }

    private fun le32(b: ByteArray, at: Int, v: Int) {
        for (i in 0..3) b[at + i] = (v shr (8 * i)).toByte()
    }
}
