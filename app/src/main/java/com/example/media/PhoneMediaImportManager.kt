package com.example.media

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import com.example.model.MediaCropMode
import com.example.model.PhoneMediaBackground
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PhoneMediaImportManager(private val context: Context) {

    fun importMediaUri(
        uri: Uri,
        expectedVideo: Boolean,
        previousSettings: PhoneMediaBackground
    ): Result<PhoneMediaBackground> {
        return try {
            val contentResolver = context.contentResolver

            // Attempt persistent read permission when supported by SAF document providers
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            } catch (_: Exception) {
                // Photo Picker or temporary URIs grant read access during this session
            }

            val mimeType = contentResolver.getType(uri)?.lowercase() ?: ""
            val fileName = resolveDisplayName(uri)
            val isVideo = expectedVideo || mimeType.startsWith("video/")

            // Persist a unique local copy in private app storage so Photo Picker & SAF URIs
            // survive app/device restarts and picking a second file always yields a fresh URI.
            val persistedUri = persistMediaToInternalStorage(uri, fileName, isVideo) ?: uri

            if (isVideo) {
                val retriever = MediaMetadataRetriever()
                val durationMs = try {
                    if (persistedUri.scheme == "file" && !persistedUri.path.isNullOrBlank()) {
                        val f = File(persistedUri.path!!)
                        if (!f.exists() || f.length() <= 0L) {
                            return Result.failure(Exception("ملف الفيديو المختار غير موجود أو فارغ."))
                        }
                        retriever.setDataSource(f.absolutePath)
                    } else {
                        retriever.setDataSource(context, persistedUri)
                    }
                    val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
                    val retrDuration = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    if (hasVideo != null && retrDuration > 0L) {
                        retrDuration
                    } else {
                        val fallbackDur = inspectVideoContainerDurationMs(persistedUri)
                        if (hasVideo == null && fallbackDur <= 0L) {
                            return Result.failure(Exception("الملف المختار لا يحتوي على مسار فيديو صالح أو أن الصيغة غير مدعومة."))
                        }
                        fallbackDur.coerceAtLeast(1000L)
                    }
                } catch (_: Exception) {
                    val fallbackDur = inspectVideoContainerDurationMs(persistedUri)
                    if (fallbackDur <= 0L) {
                        return Result.failure(Exception("تعذر فتح ملف الفيديو المختار؛ تأكد من أن الصيغة مدعومة (MP4 / MOV / MKV / WEBM)."))
                    }
                    fallbackDur
                } finally {
                    try {
                        retriever.release()
                    } catch (_: Exception) {
                    }
                }

                Result.success(
                    previousSettings.copy(
                        uriString = persistedUri.toString(),
                        isVideo = true,
                        fileName = fileName.ifBlank { "فيديو من الهاتف.mp4" },
                        mimeType = mimeType.ifBlank { "video/mp4" },
                        durationMs = durationMs,
                        cropMode = MediaCropMode.CENTER_CROP,
                        scale = 1.0f,
                        offsetX = 0f,
                        offsetY = 0f,
                        curatedItemId = null
                    )
                )
            } else {
                // Validate image decoding
                val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (persistedUri.scheme == "file" && !persistedUri.path.isNullOrBlank()) {
                    BitmapFactory.decodeFile(persistedUri.path, options)
                } else {
                    contentResolver.openInputStream(persistedUri)?.use { stream ->
                        BitmapFactory.decodeStream(stream, null, options)
                    }
                }
                if (options.outWidth <= 0 || options.outHeight <= 0) {
                    return Result.failure(Exception("تعذر قراءة الصورة المختارة. يرجى اختيار صورة بصيغة JPG أو PNG أو WEBP."))
                }

                Result.success(
                    previousSettings.copy(
                        uriString = persistedUri.toString(),
                        isVideo = false,
                        fileName = fileName.ifBlank { "صورة من الهاتف" },
                        mimeType = mimeType.ifBlank { "image/jpeg" },
                        durationMs = 0L,
                        cropMode = MediaCropMode.CENTER_CROP,
                        scale = 1.0f,
                        offsetX = 0f,
                        offsetY = 0f,
                        curatedItemId = null
                    )
                )
            }
        } catch (e: Exception) {
            Result.failure(Exception("حدث خطأ أثناء استيراد الوسائط من الهاتف: ${e.localizedMessage ?: "ملف غير مدعوم"}"))
        }
    }

    private fun persistMediaToInternalStorage(uri: Uri, originalName: String, isVideo: Boolean): Uri? {
        return try {
            if (uri.scheme == "file") return uri
            val dir = File(context.filesDir, "persisted_backgrounds").apply { mkdirs() }
            val ext = originalName.substringAfterLast('.', "").lowercase()
                .takeIf { it.length in 2..5 && it.all { ch -> ch.isLetterOrDigit() } }
                ?: if (isVideo) "mp4" else "jpg"
            val prefix = if (isVideo) "bg_video_" else "bg_image_"
            val uniqueFile = File(dir, "${prefix}${System.currentTimeMillis()}.$ext")
            val tempFile = File(dir, "${prefix}tmp_${System.currentTimeMillis()}.$ext")

            context.contentResolver.openInputStream(uri)?.use { input ->
                tempFile.outputStream().buffered(64 * 1024).use { output ->
                    input.copyTo(output, bufferSize = 64 * 1024)
                    output.flush()
                }
            }

            if (tempFile.exists() && tempFile.length() > 0L) {
                if (!tempFile.renameTo(uniqueFile)) {
                    tempFile.copyTo(uniqueFile, overwrite = true)
                    tempFile.delete()
                }
                // Remove stale persisted files only after the new file is safely on disk
                dir.listFiles()?.forEach { existing ->
                    if (existing.absolutePath != uniqueFile.absolutePath &&
                        (existing.name.startsWith("bg_video_") ||
                            existing.name.startsWith("bg_image_") ||
                            existing.name.startsWith("active_background_"))
                    ) {
                        try {
                            existing.delete()
                        } catch (_: Exception) {
                        }
                    }
                }
                Uri.fromFile(uniqueFile)
            } else {
                tempFile.delete()
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun decodeSampledBitmap(uri: Uri, reqWidth: Int, reqHeight: Int): Bitmap? {
        return try {
            val resolver = context.contentResolver
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                BitmapFactory.decodeFile(uri.path, boundsOptions)
            } else {
                resolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, boundsOptions)
                }
            }
            var inSampleSize = 1
            if (boundsOptions.outHeight > reqHeight || boundsOptions.outWidth > reqWidth) {
                val halfHeight = boundsOptions.outHeight / 2
                val halfWidth = boundsOptions.outWidth / 2
                while ((halfHeight / inSampleSize) >= reqHeight && (halfWidth / inSampleSize) >= reqWidth) {
                    inSampleSize *= 2
                }
            }
            val decodeOptions = BitmapFactory.Options().apply {
                this.inSampleSize = inSampleSize
                this.inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                BitmapFactory.decodeFile(uri.path, decodeOptions)
            } else {
                resolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOptions)
                }
            }
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Bounded container inspection for video duration without ever reading a whole video into memory.
     */
    private fun inspectVideoContainerDurationMs(uri: Uri): Long {
        return try {
            val headerBytes = readBoundedHeaderBytes(uri, 512 * 1024) ?: return 0L
            if (headerBytes.size < 16) return 0L

            // Reject JPEG / PNG / GIF / WebP images immediately
            val b0 = headerBytes[0].toInt() and 0xFF
            val b1 = headerBytes[1].toInt() and 0xFF
            val b2 = headerBytes[2].toInt() and 0xFF
            val b3 = headerBytes[3].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xD8) return 0L // JPEG
            if (b0 == 0x89 && b1 == 0x50 && b2 == 0x4E && b3 == 0x47) return 0L // PNG

            // Matroska / WebM EBML header: 1A 45 DF A3
            if (b0 == 0x1A && b1 == 0x45 && b2 == 0xDF && b3 == 0xA3) {
                return 6000L
            }

            // MP4 / MOV / 3GP ISO BMFF container
            val rootType = String(headerBytes, 4, 4, Charsets.US_ASCII)
            if (rootType != "ftyp" && rootType != "moov" && rootType != "mdat" && rootType != "wide" && rootType != "free") {
                return 0L
            }

            extractMvhdDurationMs(headerBytes)?.let { return it }

            // If moov atom is placed at the tail of the MP4 file, inspect tail bytes for file:// URIs
            if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                val file = File(uri.path!!)
                if (file.exists() && file.length() > headerBytes.size) {
                    val tailSize = minOf(file.length(), 1024L * 1024L).toInt()
                    val tailBytes = ByteArray(tailSize)
                    RandomAccessFile(file, "r").use { raf ->
                        raf.seek(file.length() - tailSize)
                        raf.readFully(tailBytes)
                    }
                    extractMvhdDurationMs(tailBytes)?.let { return it }
                }
            }

            6000L
        } catch (_: Exception) {
            0L
        }
    }

    private fun readBoundedHeaderBytes(uri: Uri, maxBytes: Int): ByteArray? {
        return try {
            val stream = if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
                File(uri.path!!).inputStream()
            } else {
                context.contentResolver.openInputStream(uri)
            } ?: return null

            stream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (total < maxBytes) {
                    val read = input.read(buf, 0, minOf(buf.size, maxBytes - total))
                    if (read <= 0) break
                    out.write(buf, 0, read)
                    total += read
                }
                out.toByteArray()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractMvhdDurationMs(bytes: ByteArray): Long? {
        val ascii = String(bytes, Charsets.ISO_8859_1)
        val mvhdIdx = ascii.indexOf("mvhd")
        if (mvhdIdx >= 0 && mvhdIdx + 24 <= bytes.size) {
            val buf = ByteBuffer.wrap(bytes, mvhdIdx + 4, 20).order(ByteOrder.BIG_ENDIAN)
            val version = buf.get().toInt() and 0xFF
            buf.position(buf.position() + 3)
            if (version == 0) {
                buf.int
                buf.int
                val timescale = buf.int.toLong().coerceAtLeast(1L)
                val durUnits = buf.int.toLong() and 0xFFFFFFFFL
                val durMs = (durUnits * 1000L) / timescale
                if (durMs > 0L) return durMs
            }
        }
        return null
    }

    private fun resolveDisplayName(uri: Uri): String {
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            return File(uri.path!!).name
        }
        return try {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIdx >= 0 && cursor.moveToFirst()) {
                    cursor.getString(nameIdx) ?: ""
                } else {
                    ""
                }
            } ?: uri.lastPathSegment?.substringAfterLast('/') ?: ""
        } catch (_: Exception) {
            uri.lastPathSegment?.substringAfterLast('/') ?: ""
        }
    }
}

