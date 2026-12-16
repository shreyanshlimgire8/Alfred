package com.alfred.app.voice

import android.content.Context
import com.alfred.app.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.apache.commons.compress.archivers.ArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

/**
 * One downloadable voice model. URL, size and SHA-256 were measured from the official release
 * files, so a corrupted or swapped download is rejected.
 */
data class ModelSpec(
    val id: String,
    val title: String,
    val purpose: String,
    val url: String,
    val sha256: String,
    val downloadBytes: Long,
    /** Folder inside the .tar.bz2, or null when the download is a single file. */
    val archiveRoot: String?,
    /** File name to store a single-file download under. */
    val fileName: String?,
    val version: String,
    /** Which files from the archive to keep (relative path inside the archive folder). */
    val include: (String) -> Boolean = { true },
    /** Stores a kept file under a different name (the engine expects fixed file names). */
    val rename: (String) -> String = { it },
)

object VoiceModels {
    private const val RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download"

    val VAD = ModelSpec(
        id = "vad-silero",
        title = "Voice detection",
        purpose = "Tells speech from background noise, and notices when you have finished talking.",
        url = "$RELEASES/asr-models/silero_vad.onnx",
        sha256 = "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6",
        downloadBytes = 643_854L,
        archiveRoot = null,
        fileName = "silero_vad.onnx",
        version = "silero-vad",
    )

    val ASR = ModelSpec(
        id = "asr-zipformer-en-2023-06-26",
        title = "Speech recognition",
        purpose = "Turns your voice into text on the phone (English, streaming model, much more accurate than the first small one).",
        url = "$RELEASES/asr-models/sherpa-onnx-streaming-zipformer-en-2023-06-26.tar.bz2",
        sha256 = "639e25b578e9e997131402199419c13a941f8e4e198e2da1ce57dbf5cf401282",
        downloadBytes = 310_414_022L,
        archiveRoot = "sherpa-onnx-streaming-zipformer-en-2023-06-26",
        fileName = null,
        version = "2023-06-26",
        // The archive holds full-size and int8 copies; only the compact int8 files are kept.
        include = { it.endsWith(".int8.onnx") || it == "tokens.txt" },
        // The files are named after the streaming chunk size; the engine looks for the short names.
        rename = { it.replace("-chunk-16-left-128", "") },
    )

    val TTS = ModelSpec(
        id = "tts-kokoro-int8-v1_0",
        title = "Alfred's voice (Kokoro)",
        purpose = "Speaks replies aloud on the phone. Includes the British male voices.",
        url = "$RELEASES/tts-models/kokoro-int8-multi-lang-v1_0.tar.bz2",
        sha256 = "72c347230107ef8a31098ec4d468a605244beef5f1ed00db97efa13518800653",
        downloadBytes = 132_353_410L,
        archiveRoot = "kokoro-int8-multi-lang-v1_0",
        fileName = null,
        version = "v1.0-int8",
    )

    val all = listOf(VAD, ASR, TTS)
}

sealed interface ModelState {
    data object NotInstalled : ModelState
    data class Downloading(val doneBytes: Long, val totalBytes: Long) : ModelState
    data object Verifying : ModelState
    data object Extracting : ModelState
    data class Installed(val sizeBytes: Long) : ModelState
    data class Failed(val message: String) : ModelState
}

/** Resolves [relative] under [root], or null if it would escape it (path traversal in an archive). */
internal fun safeChild(root: File, relative: String): File? {
    val child = File(root, relative)
    val rootPath = root.canonicalFile.path + File.separator
    return if (child.canonicalFile.path.startsWith(rootPath)) child else null
}

internal fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

private const val MARKER = ".installed"

/**
 * Downloads voice models on demand into app-private storage: resumable, checksum-verified,
 * unpacked safely, removable. Models are never bundled in the APK.
 */
class ModelManager(context: Context) {
    private val root = File(context.filesDir, "voice-models").apply { mkdirs() }
    private val _states = MutableStateFlow<Map<String, ModelState>>(emptyMap())
    val states: StateFlow<Map<String, ModelState>> = _states.asStateFlow()

    init {
        // The first, smaller recognition model was replaced; free its space.
        File(root, "asr-zipformer-en-20m").deleteRecursively()
        File(root, "asr-zipformer-en-20m.part").delete()
        File(root, "asr-zipformer-en-20m.installing").deleteRecursively()
        refresh()
    }

    fun dir(spec: ModelSpec) = File(root, spec.id)

    fun file(spec: ModelSpec, relative: String) = File(dir(spec), relative)

    fun isInstalled(spec: ModelSpec) = File(dir(spec), MARKER).exists()

    fun partialBytes(spec: ModelSpec): Long = File(root, "${spec.id}.part").let { if (it.exists()) it.length() else 0L }

    fun totalInstalledBytes(): Long = VoiceModels.all.filter { isInstalled(it) }.sumOf { sizeOf(dir(it)) }

    fun refresh() {
        _states.value = VoiceModels.all.associate { spec ->
            spec.id to (if (isInstalled(spec)) ModelState.Installed(sizeOf(dir(spec))) else ModelState.NotInstalled)
        }
    }

    private fun set(id: String, state: ModelState) {
        _states.update { it + (id to state) }
    }

    private fun sizeOf(dir: File): Long = dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun delete(spec: ModelSpec) {
        dir(spec).deleteRecursively()
        File(root, "${spec.id}.part").delete()
        File(root, "${spec.id}.installing").deleteRecursively()
        set(spec.id, ModelState.NotInstalled)
    }

    /** Downloads, verifies and installs [spec]. Safe to cancel; a partial download is kept and resumed. */
    suspend fun install(spec: ModelSpec) = withContext(Dispatchers.IO) {
        val part = File(root, "${spec.id}.part")
        try {
            if (root.usableSpace < spec.downloadBytes * 2) {
                throw IOException("Not enough free storage. About ${spec.downloadBytes * 2 / 1_048_576} MB is needed.")
            }
            set(spec.id, ModelState.Downloading(partialBytes(spec), spec.downloadBytes))
            download(spec, part)

            set(spec.id, ModelState.Verifying)
            val actual = sha256Of(part)
            if (!actual.equals(spec.sha256, ignoreCase = true)) {
                part.delete()
                throw IOException("The download was corrupted (checksum mismatch). Please try again.")
            }

            set(spec.id, ModelState.Extracting)
            val staging = File(root, "${spec.id}.installing")
            staging.deleteRecursively()
            staging.mkdirs()
            if (spec.archiveRoot != null) {
                extract(spec, part, staging)
                part.delete()
            } else {
                if (!part.renameTo(File(staging, spec.fileName ?: spec.id))) {
                    part.copyTo(File(staging, spec.fileName ?: spec.id), overwrite = true)
                    part.delete()
                }
            }
            File(staging, MARKER).writeText("${spec.version} ${spec.sha256}")
            dir(spec).deleteRecursively()
            if (!staging.renameTo(dir(spec))) throw IOException("Could not finish installing ${spec.title}.")
            set(spec.id, ModelState.Installed(sizeOf(dir(spec))))
        } catch (e: CancellationException) {
            set(spec.id, ModelState.NotInstalled) // the partial file stays so the download can resume
            throw e
        } catch (e: Exception) {
            set(spec.id, ModelState.Failed(e.message ?: "The download failed."))
        }
    }

    private suspend fun download(spec: ModelSpec, part: File, retried: Boolean = false) {
        val existing = if (part.exists()) part.length() else 0L
        val request = Request.Builder().url(spec.url).apply {
            if (existing > 0) header("Range", "bytes=$existing-")
        }.build()
        val ctx = currentCoroutineContext()
        Http.streamClient.newCall(request).execute().use { resp ->
            if (resp.code == 416 && !retried) {
                part.delete()
                download(spec, part, retried = true)
                return
            }
            if (!resp.isSuccessful) throw IOException("Download failed (HTTP ${resp.code}).")
            val resume = resp.code == 206 && existing > 0
            var done = if (resume) existing else 0L
            val body = resp.body ?: throw IOException("The server sent an empty download.")
            var lastUpdate = 0L
            FileOutputStream(part, resume).use { out ->
                body.byteStream().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        ctx.ensureActive()
                        val n = input.read(buffer)
                        if (n < 0) break
                        out.write(buffer, 0, n)
                        done += n
                        val now = System.nanoTime()
                        if (now - lastUpdate > 300_000_000L) {
                            lastUpdate = now
                            set(spec.id, ModelState.Downloading(done, spec.downloadBytes))
                        }
                    }
                }
            }
        }
    }

    private suspend fun sha256Of(file: File): String {
        val ctx = currentCoroutineContext()
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                ctx.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return hex(digest.digest())
    }

    private suspend fun extract(spec: ModelSpec, archive: File, into: File) {
        val ctx = currentCoroutineContext()
        val prefix = spec.archiveRoot + "/"
        TarArchiveInputStream(
            BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive), 1 shl 16)),
        ).use { tar ->
            var entry: ArchiveEntry? = tar.nextEntry
            while (entry != null) {
                ctx.ensureActive()
                val name = entry.name
                if (!entry.isDirectory && name.startsWith(prefix)) {
                    val relative = name.removePrefix(prefix)
                    if (relative.isNotEmpty() && spec.include(relative)) {
                        val out = safeChild(into, spec.rename(relative)) ?: throw IOException("The download contained an unsafe file path.")
                        out.parentFile?.mkdirs()
                        FileOutputStream(out).use { tar.copyTo(it) }
                    }
                }
                entry = tar.nextEntry
            }
        }
    }
}
