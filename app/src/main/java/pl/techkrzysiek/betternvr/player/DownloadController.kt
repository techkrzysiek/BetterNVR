package pl.techkrzysiek.betternvr.player

import android.content.Context
import android.net.Uri
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import pl.techkrzysiek.betternvr.data.ChannelRef
import pl.techkrzysiek.betternvr.data.DeviceManager
import pl.techkrzysiek.betternvr.media.ClipRecorder
import pl.techkrzysiek.betternvr.media.MediaSaver
import pl.techkrzysiek.betternvr.media.PlateBurner
import pl.techkrzysiek.betternvr.media.PlateClock
import pl.techkrzysiek.betternvr.proto.DahuaClient
import pl.techkrzysiek.betternvr.proto.DhavFrame
import pl.techkrzysiek.betternvr.proto.MediaListener
import pl.techkrzysiek.betternvr.proto.RecordFile
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Duration
import java.time.LocalDateTime
import kotlin.coroutines.resume

/**
 * Saves a stretch of recording as MP4, fetched 4× faster than real time like DMSS does. Spans across files;
 * progress follows the timestamps of the frames written. The picture is stored as the recorder sent it or,
 * with the plate, encoded again with the camera name and the time drawn on it.
 */
class DownloadController(private val scope: CoroutineScope, private val manager: DeviceManager) {
    private val _progress = MutableStateFlow<Float?>(null)
    /** null = idle, 0..1 while saving. */
    val progress: StateFlow<Float?> = _progress.asStateFlow()
    private val _drawingPlate = MutableStateFlow(false)
    /** True in the second half of a save with the plate: the recording is fetched and is being encoded. */
    val drawingPlate: StateFlow<Boolean> = _drawingPlate.asStateFlow()
    private var job: Job? = null

    /**
     * [onDone] gets the saved file, or null and the reason. A file together with [PLATE_FAILED]: the plate could
     * not be drawn and the recording was saved without it.
     */
    fun start(
        context: Context, ref: ChannelRef, files: List<RecordFile>, from: LocalDateTime, to: LocalDateTime,
        label: String, plate: Boolean, onDone: (Uri?, String?) -> Unit,
    ) {
        if (job != null) return
        val parts = files.filter { it.end.isAfter(from) && it.start.isBefore(to) }.sortedBy { it.start }
        if (parts.isEmpty()) { onDone(null, null); return }
        _progress.value = 0f
        job = scope.launch(Dispatchers.IO) {
            val work = File(context.cacheDir, WORK_DIR)
            var saved: Uri? = null
            var error: String? = null
            try {
                val client = manager.client(ref.deviceId)
                if (plate) {
                    val (uri, note) = saveWithPlate(context, client, parts, from, to, label, work)
                    saved = uri
                    error = note
                } else {
                    saved = save(context, client, parts, from, to, label)
                }
            } catch (e: CancellationException) {
                error = "cancelled"
            } catch (e: Exception) {
                error = e.message ?: "error"
            }
            work.deleteRecursively()
            _progress.value = null
            _drawingPlate.value = false
            job = null
            onDone(saved, error)
        }
    }

    fun cancel() {
        job?.cancel()
    }

    /** Straight into the gallery; null when nothing usable arrived. */
    private suspend fun save(context: Context, client: DahuaClient, parts: List<RecordFile>, from: LocalDateTime, to: LocalDateTime, label: String): Uri? {
        val video = MediaSaver.createVideo(context, StreamPlayer.fileName(label)) ?: throw IOException("storage")
        val recorder = ClipRecorder(video.pfd.fileDescriptor)
        val fetched = runCatching { fetch(client, parts, from, to, recorder, 1f) }
        val ok = recorder.stop() && fetched.isSuccess
        MediaSaver.finishVideo(context, video, keep = ok)
        fetched.getOrThrow()
        return if (ok) video.uri else null
    }

    /** Into a work file first, then through [PlateBurner] into the gallery. The second value is the note for `onDone`. */
    private suspend fun saveWithPlate(
        context: Context, client: DahuaClient, parts: List<RecordFile>, from: LocalDateTime, to: LocalDateTime, label: String, work: File,
    ): Pair<Uri?, String?> {
        work.deleteRecursively()
        if (!work.mkdirs()) throw IOException("storage")
        val fetchedFile = File(work, "recording.mp4")
        val drawnFile = File(work, "plate.mp4")
        val recorder = RandomAccessFile(fetchedFile, "rw").use { file ->
            val writer = ClipRecorder(file.fd)
            val fetched = runCatching { fetch(client, parts, from, to, writer, FETCH_SHARE) }
            val ok = writer.stop()
            fetched.getOrThrow()
            if (ok) writer else null
        } ?: return null to null

        _progress.value = FETCH_SHARE
        _drawingPlate.value = true
        // Drawing the plate is a second lossy pass over the picture: it gets half as many bits again as the recorder used.
        val us = recorder.durationUs
        val bitrate = if (us > 0) (fetchedFile.length() * 8 * 1_000_000 / us * 3 / 2).coerceIn(MIN_BITRATE, MAX_BITRATE).toInt() else DEFAULT_BITRATE
        val result = try {
            PlateBurner(context).burn(fetchedFile, drawnFile, label, PlateClock(recorder.keyframeTimes), bitrate) {
                _progress.value = FETCH_SHARE + it * (1f - FETCH_SHARE)
            }
            drawnFile
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "plate not drawn, saving the recording as it is", e)
            fetchedFile
        }

        val video = MediaSaver.createVideo(context, StreamPlayer.fileName(label)) ?: throw IOException("storage")
        val copied = runCatching {
            val out = FileOutputStream(video.pfd.fileDescriptor)
            result.inputStream().use { it.copyTo(out) }
            out.flush()
        }
        MediaSaver.finishVideo(context, video, keep = copied.isSuccess)
        copied.getOrThrow()
        return video.uri to if (result === drawnFile) null else PLATE_FAILED
    }

    /** Fetches [parts] between [from] and [to] into [recorder]; the progress runs from 0 to [share]. */
    private suspend fun fetch(client: DahuaClient, parts: List<RecordFile>, from: LocalDateTime, to: LocalDateTime, recorder: ClipRecorder, share: Float) {
        val total = Duration.between(from, to).seconds.coerceAtLeast(1).toFloat()
        for (file in parts) {
            val start = maxOf(from, file.start)
            val end = minOf(to, file.end)
            suspendCancellableCoroutine<Unit> { cont ->
                val s = client.openPlayback(file, start, end, speed = 4, listener = object : MediaListener {
                    override fun onFrame(frame: DhavFrame) {
                        val t = frame.time
                        if (t != null && t.isAfter(to)) return
                        recorder.onFrame(frame)
                        if (t != null) _progress.value = (Duration.between(from, t).seconds / total).coerceIn(0f, 1f) * share
                    }
                    override fun onEnd() { if (cont.isActive) cont.resume(Unit) }
                    override fun onClosed(error: Throwable?) { if (cont.isActive) cont.resume(Unit) }
                })
                cont.invokeOnCancellation { s.close() }
            }
        }
    }

    companion object {
        /** Note of `onDone` next to a saved file: the recording is there, the plate is not. */
        const val PLATE_FAILED = "plate"

        private const val TAG = "DownloadController"
        private const val WORK_DIR = "export"

        /** Part of the progress bar that fetching takes when the plate is drawn afterwards. */
        private const val FETCH_SHARE = 0.5f
        private const val MIN_BITRATE = 1_000_000L
        private const val MAX_BITRATE = 50_000_000L
        private const val DEFAULT_BITRATE = 8_000_000
    }
}
