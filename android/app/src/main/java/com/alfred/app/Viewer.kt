package com.alfred.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.media.MediaPlayer
import android.os.ParcelFileDescriptor
import android.widget.MediaController
import android.widget.VideoView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Opens a photo, video, voice note, PDF or text file inside Alfred. */
@Composable
fun MediaViewer(file: File, onClose: () -> Unit) {
    val context = LocalContext.current
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            Text("\u2715  Close", color = Manor.Gold, fontSize = 15.sp, modifier = Modifier.clickable(onClick = onClose).padding(18.dp))
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when (file.extension.lowercase()) {
                    "jpg", "jpeg", "png", "webp", "gif" -> Picture(file)
                    "mp4", "3gp", "mkv", "webm", "mov" -> AndroidView(
                        factory = { ctx ->
                            VideoView(ctx).apply {
                                val controls = MediaController(ctx)
                                controls.setAnchorView(this)
                                setMediaController(controls)
                                setVideoPath(file.path)
                                setOnPreparedListener { start() }
                            }
                        },
                    )
                    "opus", "m4a", "mp3", "aac", "ogg", "wav", "amr" -> Sound(file)
                    "pdf" -> Pdf(file)
                    "txt", "csv", "json", "vcf", "md" -> {
                        val text = remember(file) { runCatching { file.readText().take(60_000) }.getOrDefault("") }
                        Text(
                            text, color = Manor.Ivory, fontSize = 14.sp,
                            modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
                        )
                    }
                    else -> Text(
                        "${file.name}\n\nAlfred cannot draw this type yet. Tap to open it in another app.",
                        color = Manor.Ivory, fontSize = 15.sp,
                        modifier = Modifier.clickable { MediaMemory.open(context, file) }.padding(28.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun Picture(file: File) {
    val picture by produceState<Bitmap?>(null, file) {
        value = withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 2560) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        }
    }
    var zoom by remember { mutableFloatStateOf(1f) }
    var x by remember { mutableFloatStateOf(0f) }
    var y by remember { mutableFloatStateOf(0f) }
    picture?.let {
        Image(
            it.asImageBitmap(), file.name, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize()
                .pointerInput(Unit) {
                    detectTransformGestures { _, pan, change, _ ->
                        zoom = (zoom * change).coerceIn(1f, 6f)
                        x = if (zoom == 1f) 0f else x + pan.x
                        y = if (zoom == 1f) 0f else y + pan.y
                    }
                }
                .graphicsLayer {
                    scaleX = zoom
                    scaleY = zoom
                    translationX = x
                    translationY = y
                },
        )
    }
}

@Composable
private fun Sound(file: File) {
    var playing by remember { mutableStateOf(false) }
    val player = remember(file) {
        runCatching {
            MediaPlayer().apply {
                setDataSource(file.path)
                prepare()
                setOnCompletionListener { playing = false }
            }
        }.getOrNull()
    }
    DisposableEffect(player) { onDispose { player?.release() } }
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(
            if (player == null) "This recording will not play." else if (playing) "\u275A\u275A  Pause" else "\u25B6  Play",
            color = Manor.Gold, fontSize = 24.sp,
            modifier = Modifier.clickable {
                player?.let {
                    if (it.isPlaying) it.pause() else it.start()
                    playing = it.isPlaying
                }
            }.padding(24.dp),
        )
        Text(file.name, color = Manor.Muted, fontSize = 12.sp)
    }
}

@Composable
private fun Pdf(file: File) {
    val pages by produceState(emptyList<Bitmap>(), file) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                    PdfRenderer(fd).use { pdf ->
                        (0 until minOf(pdf.pageCount, 30)).map { i ->
                            pdf.openPage(i).use { page ->
                                val width = 1080
                                val bitmap = Bitmap.createBitmap(width, width * page.height / page.width, Bitmap.Config.ARGB_8888)
                                bitmap.eraseColor(android.graphics.Color.WHITE)
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                bitmap
                            }
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
    LazyColumn(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(pages) {
            Image(it.asImageBitmap(), null, contentScale = ContentScale.FillWidth, modifier = Modifier.fillMaxWidth())
        }
    }
}
