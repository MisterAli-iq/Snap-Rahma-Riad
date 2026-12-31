package com.example.data

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MediaGallerySaver(
    private val context: Context,
    private val httpClient: OkHttpClient,
) {

    data class DownloadedAsset(
        val file: File,
        val mimeType: String,
        val extension: String,
    )

    suspend fun downloadToCache(
        url: String,
        mediaType: MediaType,
        filePrefix: String,
    ): DownloadedAsset = withContext(Dispatchers.IO) {
        val cacheDir = File(context.cacheDir, "rahma_stories_tmp").apply { mkdirs() }
        val cookie = SnapchatCookieBridge.getCookieIfWebViewActive(url)
        val requestBuilder = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
            )
            .header("Accept", "*/*")
        if (!cookie.isNullOrBlank()) {
            requestBuilder.header("Cookie", cookie)
        }
        val request = requestBuilder.build()

        httpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("فشل تنزيل الملف (HTTP ${response.code})")
            }
            val body = response.body ?: throw IOException("محتوى الملف فارغ")
            val contentTypeHeader = response.header("Content-Type").orEmpty().lowercase(Locale.US)
            val (mimeType, extension) = resolveMimeAndExtension(contentTypeHeader, mediaType)

            val outputFile = File(cacheDir, "${filePrefix}_${System.currentTimeMillis()}.$extension")
            body.byteStream().use { input ->
                FileOutputStream(outputFile).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }

            if (!outputFile.exists() || outputFile.length() == 0L) {
                outputFile.delete()
                throw IOException("الملف الذي تم تنزيله فارغ")
            }

            DownloadedAsset(
                file = outputFile,
                mimeType = mimeType,
                extension = extension,
            )
        }
    }

    suspend fun saveStoryToGallery(
        story: StoryItem,
        hideVideoWatermark: Boolean = true,
    ): Uri = withContext(Dispatchers.IO) {
        val safeId = story.id.replace(Regex("[^a-zA-Z0-9_-]"), "").take(12)
        val timestampTag = formatFileTimestamp(story.timestampSec)
        val prefix = "Snap_${timestampTag}_${safeId}"
        val downloaded = downloadToCache(story.mediaUrl, story.mediaType, prefix)
        var cleanedFile: File? = null
        try {
            val isVideo = story.mediaType == MediaType.VIDEO || downloaded.mimeType.startsWith("video/")
            val fileName = "${prefix}.${downloaded.extension}"
            if (isVideo) {
                val fileToSave = if (hideVideoWatermark) {
                    val tempClean = File(
                        downloaded.file.parentFile,
                        "${prefix}_clean_${System.currentTimeMillis()}.mp4",
                    )
                    runCatching {
                        VideoWatermarkCleaner(context).stripEdgeWatermark(downloaded.file, tempClean)
                    }.onSuccess {
                        cleanedFile = it
                    }.getOrElse {
                        runCatching { tempClean.delete() }
                        downloaded.file
                    }
                } else {
                    downloaded.file
                }
                val finalName = if (fileToSave === cleanedFile) "${prefix}.mp4" else fileName
                val finalMime = if (fileToSave === cleanedFile) "video/mp4" else downloaded.mimeType
                saveLocalVideoToGallery(fileToSave, finalName, finalMime)
            } else {
                saveLocalImageToGallery(downloaded.file, fileName, downloaded.mimeType)
            }
        } finally {
            runCatching { downloaded.file.delete() }
            runCatching { cleanedFile?.delete() }
        }
    }

    suspend fun saveLocalVideoToGallery(
        localFile: File,
        displayName: String,
        mimeType: String = "video/mp4",
    ): Uri = withContext(Dispatchers.IO) {
        if (!localFile.exists() || localFile.length() == 0L) {
            throw IOException("ملف الفيديو غير صالح للحفظ")
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_MOVIES}/$GALLERY_ALBUM_NAME"
                )
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("تعذّر إنشاء ملف الفيديو في المعرض")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(localFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                    out.flush()
                } ?: throw IOException("تعذّر فتح مجرى الحفظ في المعرض")

                val publishValues = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                resolver.update(uri, publishValues, null, null)
                uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                GALLERY_ALBUM_NAME
            ).apply { mkdirs() }
            val destFile = File(moviesDir, displayName)
            localFile.copyTo(destFile, overwrite = true)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            Uri.fromFile(destFile)
        }
    }

    private fun saveLocalImageToGallery(
        localFile: File,
        displayName: String,
        mimeType: String,
    ): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "${Environment.DIRECTORY_PICTURES}/$GALLERY_ALBUM_NAME"
                )
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("تعذّر إنشاء ملف الصورة في المعرض")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(localFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                    out.flush()
                } ?: throw IOException("تعذّر فتح مجرى حفظ الصورة")

                val publishValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, publishValues, null, null)
                return uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val picturesDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                GALLERY_ALBUM_NAME
            ).apply { mkdirs() }
            val destFile = File(picturesDir, displayName)
            localFile.copyTo(destFile, overwrite = true)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf(mimeType),
                null
            )
            return Uri.fromFile(destFile)
        }
    }

    suspend fun listSavedDownloads(): List<DownloadedMediaItem> = withContext(Dispatchers.IO) {
        val results = mutableListOf<DownloadedMediaItem>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            queryMediaStoreCollection(
                collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                mediaType = MediaType.VIDEO,
                includeDuration = true,
                out = results,
            )
            queryMediaStoreCollection(
                collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                mediaType = MediaType.PHOTO,
                includeDuration = false,
                out = results,
            )
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES),
                GALLERY_ALBUM_NAME,
            )
            @Suppress("DEPRECATION")
            val picturesDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES),
                GALLERY_ALBUM_NAME,
            )
            scanLegacyDirectory(moviesDir, MediaType.VIDEO, results)
            scanLegacyDirectory(picturesDir, MediaType.PHOTO, results)
        }
        results.sortedByDescending { it.dateAddedSec }
    }

    suspend fun deleteDownloadedItem(item: DownloadedMediaItem): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (item.uri.scheme == "content") {
                context.contentResolver.delete(item.uri, null, null) > 0
            } else {
                val path = item.uri.path ?: return@runCatching false
                File(path).delete()
            }
        }.getOrDefault(false)
    }

    private fun queryMediaStoreCollection(
        collection: Uri,
        mediaType: MediaType,
        includeDuration: Boolean,
        out: MutableList<DownloadedMediaItem>,
    ) {
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.MIME_TYPE)
            if (includeDuration) {
                add(MediaStore.Video.Media.DURATION)
            }
        }.toTypedArray()

        val selection = "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val selectionArgs = arrayOf("%$GALLERY_ALBUM_NAME%")
        val sortOrder = "${MediaStore.MediaColumns.DATE_ADDED} DESC"

        runCatching {
            context.contentResolver.query(
                collection,
                projection,
                selection,
                selectionArgs,
                sortOrder,
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val sizeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val mimeCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.MIME_TYPE)
                val durCol = if (includeDuration) cursor.getColumnIndex(MediaStore.Video.Media.DURATION) else -1

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = cursor.getString(nameCol).orEmpty()
                    val dateAdded = cursor.getLong(dateCol)
                    val size = cursor.getLong(sizeCol)
                    val mime = cursor.getString(mimeCol).orEmpty()
                    val duration = if (durCol >= 0) cursor.getLong(durCol).takeIf { it > 0L } else null
                    val contentUri = android.content.ContentUris.withAppendedId(collection, id)

                    out.add(
                        DownloadedMediaItem(
                            id = "${mediaType.name.lowercase(Locale.US)}_$id",
                            uri = contentUri,
                            displayName = displayName,
                            mimeType = mime.ifBlank {
                                if (mediaType == MediaType.VIDEO) "video/mp4" else "image/jpeg"
                            },
                            mediaType = mediaType,
                            dateAddedSec = dateAdded,
                            sizeBytes = size,
                            durationMs = duration,
                            isMerged = displayName.contains("Merged", ignoreCase = true),
                        )
                    )
                }
            }
        }
    }

    private fun scanLegacyDirectory(
        dir: File,
        mediaType: MediaType,
        out: MutableList<DownloadedMediaItem>,
    ) {
        if (!dir.exists() || !dir.isDirectory) return
        val files = dir.listFiles().orEmpty()
        for (file in files) {
            if (!file.isFile || file.length() <= 0L) continue
            val name = file.name
            val mime = if (mediaType == MediaType.VIDEO) "video/mp4" else "image/jpeg"
            out.add(
                DownloadedMediaItem(
                    id = "${mediaType.name.lowercase(Locale.US)}_${file.absolutePath.hashCode()}",
                    uri = Uri.fromFile(file),
                    displayName = name,
                    mimeType = mime,
                    mediaType = mediaType,
                    dateAddedSec = file.lastModified() / 1000L,
                    sizeBytes = file.length(),
                    durationMs = null,
                    isMerged = name.contains("Merged", ignoreCase = true),
                )
            )
        }
    }

    private fun resolveMimeAndExtension(
        contentTypeHeader: String,
        mediaType: MediaType,
    ): Pair<String, String> {
        return when {
            contentTypeHeader.contains("video/mp4") -> "video/mp4" to "mp4"
            contentTypeHeader.contains("video/quicktime") -> "video/mp4" to "mp4"
            contentTypeHeader.contains("video/") -> "video/mp4" to "mp4"
            contentTypeHeader.contains("image/png") -> "image/png" to "png"
            contentTypeHeader.contains("image/webp") -> "image/webp" to "webp"
            contentTypeHeader.contains("image/jpeg") || contentTypeHeader.contains("image/jpg") ->
                "image/jpeg" to "jpg"
            mediaType == MediaType.VIDEO -> "video/mp4" to "mp4"
            else -> "image/jpeg" to "jpg"
        }
    }

    private fun formatFileTimestamp(timestampSec: Long): String {
        val date = if (timestampSec > 0L) Date(timestampSec * 1000L) else Date()
        return SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(date)
    }

    companion object {
        const val GALLERY_ALBUM_NAME = "RahmaRiadStories"
    }
}

data class DownloadedMediaItem(
    val id: String,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val mediaType: MediaType,
    val dateAddedSec: Long,
    val sizeBytes: Long,
    val durationMs: Long?,
    val isMerged: Boolean,
) {
    fun toViewerStoryItem(index: Int): StoryItem = StoryItem(
        id = id,
        index = index,
        mediaUrl = uri.toString(),
        thumbnailUrl = uri.toString(),
        mediaType = mediaType,
        timestampSec = dateAddedSec,
        durationSec = durationMs?.let { (it / 1000L).toInt().coerceAtLeast(1) },
        section = ContentSection.STORIES,
        title = if (isMerged) "فيديو مدمج" else displayName,
    )
}
