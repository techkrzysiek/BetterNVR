package pl.techkrzysiek.betternvr.media

import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.max

/** Sizes of the plate's two fonts and texts as they are drawn, per unit of font size. */
data class PlateMetrics(
    /** Height of the capital letters of the name font. */
    val nameCap: Float,
    /** Tallest letters above and deepest letters below the baseline, name font. */
    val nameAscent: Float,
    val nameDescent: Float,
    /** From the start of the line to the right end of the name. */
    val nameWidth: Float,
    /** Height of the digits of the time font and how far they reach below the baseline. */
    val timeDigit: Float,
    val timeBelow: Float,
    /** From the start of the line to the right end of the time. */
    val timeWidth: Float,
)

/** Where the plate and its lines go on a frame [PlateLayout.FRAME_HEIGHT] high. */
data class PlatePlacement(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
    val radius: Float,
    /** Start of both lines. */
    val textX: Float,
    val nameBaseline: Float,
    val nameSize: Float,
    val timeBaseline: Float,
    val timeSize: Float,
)

/**
 * The plate with the camera name and the picture time in the bottom-left corner of saved pictures and videos.
 * All sizes are those of a frame 2160 lines high and scale with the height of the real frame.
 */
object PlateLayout {
    const val FRAME_HEIGHT = 2160f

    /** Plate: distance from the left and from the bottom edge of the frame, inner padding, corner radius. */
    const val MARGIN_X = 72f
    const val MARGIN_BOTTOM = 91f
    private const val PAD = 39f
    private const val RADIUS = 25.5f

    /** Height of the capital letters of the name, of the digits of the time, and the space between the two lines. */
    private const val NAME_CAP = 56f
    private const val DIGIT = 40f
    private const val GAP = 29f

    private val TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd  HH:mm")

    fun timeText(time: LocalDateTime): String = time.format(TIME)

    /**
     * The digits stand on the padding above the bottom of the plate, the name above them with room for its deepest
     * letters; the plate ends at the tallest letters of the name plus the padding and is as wide as the longer line.
     * Without a time line the name takes its place.
     */
    fun place(m: PlateMetrics, withTime: Boolean): PlatePlacement {
        val nameSize = NAME_CAP / m.nameCap
        val timeSize = DIGIT / m.timeDigit
        val bottom = FRAME_HEIGHT - MARGIN_BOTTOM
        val lowest = bottom - PAD
        val nameBaseline = (if (withTime) lowest - DIGIT - GAP else lowest) - m.nameDescent * nameSize
        val top = nameBaseline - m.nameAscent * nameSize - PAD
        val text = max(m.nameWidth * nameSize, if (withTime) m.timeWidth * timeSize else 0f)
        return PlatePlacement(
            left = MARGIN_X,
            top = top,
            width = PAD + text + PAD,
            height = bottom - top,
            radius = RADIUS,
            textX = MARGIN_X + PAD,
            nameBaseline = nameBaseline,
            nameSize = nameSize,
            timeBaseline = lowest - m.timeBelow * timeSize,
            timeSize = timeSize,
        )
    }
}

/** The recorder's clock along a saved video: its time at the positions of the keyframes, in file order. */
class PlateClock(private val marks: List<Pair<Long, LocalDateTime>>) {
    /** Recorder time of the picture [positionUs] into the video; null when no keyframe carried a time. */
    fun at(positionUs: Long): LocalDateTime? {
        if (marks.isEmpty()) return null
        var i = marks.binarySearch { it.first.compareTo(positionUs) }
        if (i < 0) i = (-i - 2).coerceAtLeast(0)
        val (us, time) = marks[i]
        return time.plusNanos((positionUs - us).coerceAtLeast(0) * 1000)
    }
}
