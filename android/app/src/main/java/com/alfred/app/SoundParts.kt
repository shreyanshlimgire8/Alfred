package com.alfred.app

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer

/** Long recordings and the sound of videos, cut into pieces small enough to send. */
object SoundParts {
    val TYPES = setOf("opus", "ogg", "m4a", "mp3", "aac")
    private const val PIECE = 2_500_000
    private const val MOST = 6

    private fun cut(context: Context, file: File): List<Pair<String, File>> {
        val source = MediaExtractor()
        val out = ArrayList<Pair<String, File>>()
        try {
            source.setDataSource(file.path)
            val track = (0 until source.trackCount).firstOrNull {
                source.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/")
            } ?: return out
            val format = source.getTrackFormat(track)
            val kind = format.getString(MediaFormat.KEY_MIME).orEmpty()
            val ogg = kind == "audio/opus" && Build.VERSION.SDK_INT >= 29
            if (!ogg && kind != "audio/mp4a-latm") return out
            source.selectTrack(track)
            val buffer = ByteBuffer.allocate(256 * 1024)
            val info = MediaCodec.BufferInfo()
            var size = source.readSampleData(buffer, 0)
            while (size >= 0 && out.size < MOST) {
                val piece = File.createTempFile("sound", if (ogg) ".ogg" else ".m4a", context.cacheDir)
                val muxer = MediaMuxer(
                    piece.path,
                    if (ogg) MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4,
                )
                try {
                    val into = muxer.addTrack(format)
                    muxer.start()
                    val start = source.sampleTime
                    var written = 0
                    while (size >= 0 && written < PIECE) {
                        info.set(0, size, source.sampleTime - start, MediaCodec.BUFFER_FLAG_KEY_FRAME)
                        muxer.writeSampleData(into, buffer, info)
                        written += size
                        source.advance()
                        size = source.readSampleData(buffer, 0)
                    }
                    muxer.stop()
                } finally {
                    muxer.release()
                }
                out.add((if (ogg) "audio/ogg" else "audio/mp4") to piece)
            }
        } finally {
            source.release()
        }
        return out
    }

    /** What is said, or nothing if the file has no sound that can be read. */
    fun notes(context: Context, file: File): String {
        val pieces = runCatching { cut(context, file) }.getOrDefault(emptyList())
        try {
            return pieces.joinToString(" ") { (mime, piece) ->
                val body = JSONObject().put("mime", mime)
                    .put("data", Base64.encodeToString(piece.readBytes(), Base64.NO_WRAP))
                ServerCall.post(context, "/describe", body).getString("note")
            }
        } finally {
            pieces.forEach { it.second.delete() }
        }
    }
}
