package com.oldchat.material.data.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

data class PickedMedia(
    val file: File,
    val mime: String,
    val name: String,
    val width: Int = 0,
    val height: Int = 0,
    val size: Long = file.length(),
)

/** 选图/选文件准备：图片压缩到长边 ≤2048、JPEG 85%；文件 ≤50MiB 前置校验 */
object MediaPicker {

    suspend fun prepareImage(context: Context, uri: Uri): Result<PickedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            val w0 = bounds.outWidth.coerceAtLeast(1)
            val h0 = bounds.outHeight.coerceAtLeast(1)
            var sample = 1
            while (maxOf(w0, h0) / sample > 4096) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val decoded = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                ?: error("无法解码图片")
            val maxDim = maxOf(decoded.width, decoded.height)
            val scale = if (maxDim > 2048) 2048f / maxDim else 1f
            val outW = (decoded.width * scale).toInt().coerceAtLeast(1)
            val outH = (decoded.height * scale).toInt().coerceAtLeast(1)
            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(decoded, outW, outH, true) else decoded
            var quality = 86
            var out: File
            var bytes: ByteArray
            while (true) {
                out = File(context.cacheDir, "upload_img_${System.currentTimeMillis()}.jpg")
                out.outputStream().use { scaled.compress(Bitmap.CompressFormat.JPEG, quality, it) }
                bytes = out.readBytes()
                if (bytes.size <= 5 * 1024 * 1024 || quality <= 40) break
                out.delete()
                quality -= 12
            }
            if (scale < 1f) scaled.recycle()
            if (scaled !== decoded) decoded.recycle()
            if (bytes.size > 5 * 1024 * 1024) {
                out.delete()
                error("图片压缩后仍超过 5 MiB")
            }
            PickedMedia(out, "image/jpeg", "photo.jpg", outW, outH, bytes.size.toLong())
        }
    }

    suspend fun prepareFile(context: Context, uri: Uri): Result<PickedMedia> = withContext(Dispatchers.IO) {
        runCatching {
            val resolver = context.contentResolver
            var name = "file.bin"
            var declaredSize = -1L
            resolver.query(uri, null, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (nameIdx >= 0) cursor.getString(nameIdx)?.let { name = it }
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) declaredSize = cursor.getLong(sizeIdx)
                }
            }
            if (declaredSize > 50L * 1024 * 1024) error("文件超过 50 MiB 上限")
            val out = File(context.cacheDir, "upload_file_${System.currentTimeMillis()}_${name.replace('/', '_')}")
            resolver.openInputStream(uri)?.use { input ->
                out.outputStream().use { output -> input.copyTo(output) }
            } ?: error("无法读取文件")
            if (out.length() > 50L * 1024 * 1024) {
                out.delete()
                error("文件超过 50 MiB 上限")
            }
            val mime = resolver.getType(uri) ?: "application/octet-stream"
            PickedMedia(out, mime, name, 0, 0, out.length())
        }
    }
}