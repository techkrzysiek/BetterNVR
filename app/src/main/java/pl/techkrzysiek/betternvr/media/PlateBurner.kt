package pl.techkrzysiek.betternvr.media

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BitmapOverlay
import androidx.media3.effect.OverlayEffect
import androidx.media3.effect.OverlaySettings
import androidx.media3.effect.TextureOverlay
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Encodes a saved video again with the camera plate drawn on every frame; the sound track is copied. */
@OptIn(UnstableApi::class)
class PlateBurner(context: Context) {
    private val context = context.applicationContext

    /**
     * Writes [input] to [output] with the plate of camera [name]; [clock] gives the time shown at each position,
     * [bitrate] is that of the new picture in bits per second. [onProgress] gets 0..1. Throws when the phone
     * cannot decode or encode the video.
     */
    suspend fun burn(input: File, output: File, name: String, clock: PlateClock, bitrate: Int, onProgress: (Float) -> Unit) =
        withContext(Dispatchers.Main) {
            val overlay = PlateOverlay(CameraPlate(context), name, clock)
            val item = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(input)))
                .setEffects(Effects(emptyList(), listOf<Effect>(OverlayEffect(listOf<TextureOverlay>(overlay)))))
                .build()
            val encoders = DefaultEncoderFactory.Builder(context)
                .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(bitrate).build())
                .build()
            var transformer: Transformer? = null
            val watcher = launch {
                val holder = ProgressHolder()
                while (true) {
                    delay(250)
                    if (transformer?.getProgress(holder) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(holder.progress / 100f)
                }
            }
            try {
                suspendCancellableCoroutine<Unit> { cont ->
                    val t = Transformer.Builder(context)
                        .setEncoderFactory(encoders)
                        .addListener(object : Transformer.Listener {
                            override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                                if (cont.isActive) cont.resume(Unit)
                            }

                            override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                                if (cont.isActive) cont.resumeWithException(exportException)
                            }
                        })
                        .build()
                    transformer = t
                    t.start(item, output.absolutePath)
                    // A transformer is used from the thread that made it.
                    cont.invokeOnCancellation { Handler(Looper.getMainLooper()).post { t.cancel() } }
                }
            } finally {
                watcher.cancel()
            }
        }

    /** The plate as a video overlay: one bitmap per time text, anchored where [PlateLayout] puts it. */
    private class PlateOverlay(private val plate: CameraPlate, private val name: String, private val clock: PlateClock) : BitmapOverlay() {
        private var frame = Size(0, 0)
        private var settings = OverlaySettings.Builder().build()
        private var shown: String? = null
        private var bitmap: Bitmap? = null

        override fun configure(videoSize: Size) {
            super.configure(videoSize)
            if (videoSize == frame) return
            frame = videoSize
            bitmap = null
            // Corners of the overlay and of the frame run from -1 to 1, y upwards.
            val k = videoSize.height / PlateLayout.FRAME_HEIGHT
            settings = OverlaySettings.Builder()
                .setOverlayFrameAnchor(-1f, -1f)
                .setBackgroundFrameAnchor(
                    (2f * PlateLayout.MARGIN_X * k / videoSize.width - 1f).coerceIn(-1f, 1f),
                    (2f * PlateLayout.MARGIN_BOTTOM * k / videoSize.height - 1f).coerceIn(-1f, 1f),
                )
                .build()
        }

        override fun getBitmap(presentationTimeUs: Long): Bitmap {
            val time = clock.at(presentationTimeUs)?.let(PlateLayout::timeText)
            bitmap?.let { if (time == shown) return it }
            return plate.bitmap(frame.height, name, time).also {
                bitmap = it
                shown = time
            }
        }

        override fun getOverlaySettings(presentationTimeUs: Long): OverlaySettings = settings
    }
}
