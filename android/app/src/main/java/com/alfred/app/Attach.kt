package com.alfred.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream

/** Turns a picked photo or file into something that fits in one message. */
object Attach {
    private const val LIMIT = 3_000_000
    private const val SIDE = 1600

    /** The attachment, or null and what was wrong. */
    fun read(context: Context, uri: Uri): Pair<Attachment?, String> = runCatching {
        val resolver = context.contentResolver
        val type = resolver.getType(uri).orEmpty()
        var name = "file"
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst()) name = it.getString(0) ?: name
        }
        name = name.takeLast(100)
        val bytes: ByteArray
        val mime: String
        if (type.startsWith("image/")) {
            bytes = picture(context, uri) ?: return@runCatching null to "That picture could not be opened."
            mime = "image/jpeg"
        } else {
            mime = when {
                type == "application/pdf" -> type
                type.startsWith("text/") || type == "application/json" || type == "application/xml" -> "text/plain"
                else -> return@runCatching null to "Only pictures, PDFs and text files can be attached."
            }
            val data = resolver.openInputStream(uri)?.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(16_384)
                while (out.size() <= LIMIT) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                }
                out.toByteArray()
            } ?: return@runCatching null to "That file could not be opened."
            if (data.isEmpty()) return@runCatching null to "That file is empty."
            if (data.size > LIMIT) return@runCatching null to "That file is over 3 MB."
            bytes = data
        }
        Attachment(name, mime, Base64.encodeToString(bytes, Base64.NO_WRAP)) to ""
    }.getOrElse { null to "That file could not be read." }

    /** Shrunk to a sensible size; newer Android also turns it the right way up. */
    private fun picture(context: Context, uri: Uri): ByteArray? {
        val bitmap = if (Build.VERSION.SDK_INT >= 28) {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val long = maxOf(info.size.width, info.size.height)
                if (long > SIDE) {
                    decoder.setTargetSize(info.size.width * SIDE / long, info.size.height * SIDE / long)
                }
            }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > SIDE) sample *= 2
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
        } ?: return null
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return out.toByteArray()
    }
}
