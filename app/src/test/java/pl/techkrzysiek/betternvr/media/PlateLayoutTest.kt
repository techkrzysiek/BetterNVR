package pl.techkrzysiek.betternvr.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class PlateLayoutTest {
    private val metrics = PlateMetrics(
        nameCap = 0.4f, nameAscent = 0.45f, nameDescent = 0.15f, nameWidth = 3f,
        timeDigit = 0.42f, timeBelow = 0f, timeWidth = 5.5f,
    )

    @Test
    fun plateHoldsBothLines() {
        val p = PlateLayout.place(metrics, withTime = true)
        assertEquals(72f, p.left, 0f)
        assertEquals(25.5f, p.radius, 0f)
        assertEquals(2069f, p.top + p.height, EPS)
        // The time text is the wider one: 5.5 per unit at the size that makes its digits 40 high.
        assertEquals(140f, p.nameSize, EPS)
        assertEquals(40f / 0.42f, p.timeSize, EPS)
        assertEquals(2 * 39f + 5.5f * p.timeSize, p.width, EPS)
        assertEquals(72f + 39f, p.textX, 0f)
        // Digits stand on the padding, the capitals of the name end 29 above the digits plus the depth of its letters.
        assertEquals(2030f, p.timeBaseline, EPS)
        assertEquals(2030f - 40f - 29f - 0.15f * 140f, p.nameBaseline, EPS)
        assertEquals(p.nameBaseline - 0.45f * 140f - 39f, p.top, EPS)
    }

    @Test
    fun digitsThatReachBelowTheBaselineStillStandOnThePadding() {
        val p = PlateLayout.place(metrics.copy(timeBelow = 0.01f), withTime = true)
        assertEquals(2030f - 0.01f * p.timeSize, p.timeBaseline, EPS)
        assertEquals(PlateLayout.place(metrics, withTime = true).top, p.top, EPS)
    }

    @Test
    fun nameAloneTakesThePlaceOfTheTime() {
        val p = PlateLayout.place(metrics, withTime = false)
        assertEquals(2069f, p.top + p.height, EPS)
        assertEquals(2030f - 0.15f * 140f, p.nameBaseline, EPS)
        assertEquals(2 * 39f + 3f * 140f, p.width, EPS)
    }

    @Test
    fun timeText() {
        assertEquals("2026-12-26  13:04", PlateLayout.timeText(LocalDateTime.of(2026, 12, 26, 13, 4, 30)))
    }

    @Test
    fun clockFollowsTheKeyframes() {
        val start = LocalDateTime.of(2026, 12, 26, 12, 59, 50)
        val clock = PlateClock(
            listOf(
                0L to start,
                2_000_000L to start.plusSeconds(2),
                // The next file of the recorder begins later than the previous one ended.
                60_000_000L to LocalDateTime.of(2026, 12, 26, 14, 10, 0),
            ),
        )
        assertEquals(start, clock.at(0))
        assertEquals(start, clock.at(-5))
        assertEquals(start.plusSeconds(1), clock.at(1_000_000))
        assertEquals("2026-12-26  13:00", PlateLayout.timeText(clock.at(11_000_000)!!))
        assertEquals(LocalDateTime.of(2026, 12, 26, 14, 10, 1), clock.at(61_000_000))
        assertNull(PlateClock(emptyList()).at(0))
    }

    private companion object {
        const val EPS = 0.01f
    }
}
