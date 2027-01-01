package com.example.data

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.URLDecoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DownloadLocationPreset {
    GALLERY_DEFAULT,
    DOWNLOADS_FOLDER,
    DCIM_FOLDER,
    CUSTOM_FOLDER,
}

data class DownloadLocationConfig(
    val preset: DownloadLocationPreset = DownloadLocationPreset.GALLERY_DEFAULT,
    val customTreeUri: String? = null,
    val customDisplayLabel: String? = null,
) {
    fun displayTitle(): String = when (preset) {
        DownloadLocationPreset.GALLERY_DEFAULT -> "المعرض الافتراضي"
        DownloadLocationPreset.DOWNLOADS_FOLDER -> "مجلد التنزيلات (Downloads)"
        DownloadLocationPreset.DCIM_FOLDER -> "مجلد الكاميرا (DCIM)"
        DownloadLocationPreset.CUSTOM_FOLDER -> customDisplayLabel?.takeIf { it.isNotBlank() }
            ?: "مجلد مخصص"
    }

    fun displayPathSubtitle(): String = when (preset) {
        DownloadLocationPreset.GALLERY_DEFAULT -> "Movies & Pictures / ${MediaGallerySaver.GALLERY_ALBUM_NAME}"
        DownloadLocationPreset.DOWNLOADS_FOLDER -> "Downloads / ${MediaGallerySaver.GALLERY_ALBUM_NAME}"
        DownloadLocationPreset.DCIM_FOLDER -> "DCIM / ${MediaGallerySaver.GALLERY_ALBUM_NAME}"
        DownloadLocationPreset.CUSTOM_FOLDER -> customDisplayLabel?.takeIf { it.isNotBlank() }
            ?: "لم يتم اختيار مجلد مخصص بعد"
    }
}

class DownloadLocationStore(private val context: Context) {
    private val prefs by lazy {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun load(): DownloadLocationConfig {
        val rawPreset = prefs.getString(KEY_PRESET, DownloadLocationPreset.GALLERY_DEFAULT.name)
        val preset = runCatching {
            DownloadLocationPreset.valueOf(rawPreset.orEmpty())
        }.getOrDefault(DownloadLocationPreset.GALLERY_DEFAULT)
        val customUri = prefs.getString(KEY_CUSTOM_URI, null)?.takeIf { it.isNotBlank() }
        val customLabel = prefs.getString(KEY_CUSTOM_LABEL, null)?.takeIf { it.isNotBlank() }

        // If custom folder was selected but URI is missing or permission was revoked, fall back safely
        if (preset == DownloadLocationPreset.CUSTOM_FOLDER && (customUri == null || !hasPersistedTreeAccess(customUri))) {
            return DownloadLocationConfig(
                preset = DownloadLocationPreset.GALLERY_DEFAULT,
                customTreeUri = null,
                customDisplayLabel = null,
            )
        }
        return DownloadLocationConfig(
            preset = preset,
            customTreeUri = customUri,
            customDisplayLabel = customLabel,
        )
    }

    fun setPreset(preset: DownloadLocationPreset): DownloadLocationConfig {
        prefs.edit().putString(KEY_PRESET, preset.name).apply()
        return load()
    }

    fun setCustomFolder(treeUri: Uri): DownloadLocationConfig {
        runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
        val label = extractReadableFolderName(treeUri)
        prefs.edit()
            .putString(KEY_PRESET, DownloadLocationPreset.CUSTOM_FOLDER.name)
            .putString(KEY_CUSTOM_URI, treeUri.toString())
            .putString(KEY_CUSTOM_LABEL, label)
            .apply()
        return load()
    }

    fun hasPersistedTreeAccess(uriString: String): Boolean {
        return runCatching {
            val target = Uri.parse(uriString)
            context.contentResolver.persistedUriPermissions.any { perm ->
                perm.uri == target && perm.isWritePermission
            }
        }.getOrDefault(false)
    }

    companion object {
        private const val PREFS_NAME = "download_location_prefs"
        private const val KEY_PRESET = "download_location_preset"
        private const val KEY_CUSTOM_URI = "download_location_custom_tree_uri"
        private const val KEY_CUSTOM_LABEL = "download_location_custom_label"

        fun extractReadableFolderName(treeUri: Uri): String {
            return runCatching {
                val docId = DocumentsContract.getTreeDocumentId(treeUri)
                val decoded = URLDecoder.decode(docId, "UTF-8")
                val cleaned = when {
                    decoded.startsWith("primary:", ignoreCase = true) -> {
                        val rel = decoded.substringAfter(":").trim('/')
                        if (rel.isBlank()) "التخزين الداخلي" else "التخزين الداخلي / $rel"
                    }
                    decoded.contains(":") -> {
                        val volume = decoded.substringBefore(":")
                        val rel = decoded.substringAfter(":").trim('/')
                        if (rel.isBlank()) volume else "$volume / $rel"
                    }
                    else -> decoded.trim('/')
                }
                cleaned.ifBlank { "مجلد مخصص" }
            }.getOrDefault("مجلد مخصص")
        }
    }
}

class MediaGallerySaver(
    private val context: Context,
    private val httpClient: OkHttpClient,
    private val locationStore: DownloadLocationStore = DownloadLocationStore(context),
) {

    data class DownloadedAsset(
        val file: File,
        val mimeType: String,
        val extension: String,
    )

    fun currentLocationConfig(): DownloadLocationConfig = locationStore.load()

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
        hideVideoWatermark: Boolean = false,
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

        val config = locationStore.load()
        if (config.preset == DownloadLocationPreset.CUSTOM_FOLDER && !config.customTreeUri.isNullOrBlank()) {
            saveToCustomSafFolder(
                treeUri = Uri.parse(config.customTreeUri),
                localFile = localFile,
                displayName = displayName,
                mimeType = mimeType,
            )
        } else if (config.preset == DownloadLocationPreset.DOWNLOADS_FOLDER) {
            saveToDownloadsCollection(
                localFile = localFile,
                displayName = displayName,
                mimeType = mimeType,
            )
        } else {
            val baseDir = if (config.preset == DownloadLocationPreset.DCIM_FOLDER) {
                Environment.DIRECTORY_DCIM
            } else {
                Environment.DIRECTORY_MOVIES
            }
            saveVideoToMediaStore(
                localFile = localFile,
                displayName = displayName,
                mimeType = mimeType,
                baseDirectory = baseDir,
            )
        }
    }

    private fun saveLocalImageToGallery(
        localFile: File,
        displayName: String,
        mimeType: String,
    ): Uri {
        val config = locationStore.load()
        return if (config.preset == DownloadLocationPreset.CUSTOM_FOLDER && !config.customTreeUri.isNullOrBlank()) {
            saveToCustomSafFolder(
                treeUri = Uri.parse(config.customTreeUri),
                localFile = localFile,
                displayName = displayName,
                mimeType = mimeType,
            )
        } else if (config.preset == DownloadLocationPreset.DOWNLOADS_FOLDER) {
            saveToDownloadsCollection(
                localFile = localFile,
                displayName = displayName,
                mimeType = mimeType,
            )
        } else {
            val baseDir = if (config.preset == DownloadLocationPreset.DCIM_FOLDER) {
                Environment.DIRECTORY_DCIM
            } else {
                Environment.DIRECTORY_PICTURES
            }
            saveImageToMediaStore(
                localFile = localFile,
                displayName = displayName,
                mimeType = mimeType,
                baseDirectory = baseDir,
            )
        }
    }

    private fun saveToCustomSafFolder(
        treeUri: Uri,
        localFile: File,
        displayName: String,
        mimeType: String,
    ): Uri {
        val resolver = context.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val createdUri = DocumentsContract.createDocument(
            resolver,
            parentDocUri,
            mimeType,
            displayName,
        ) ?: throw IOException("تعذّر إنشاء الملف في المجلد المخصص")

        try {
            resolver.openOutputStream(createdUri)?.use { out ->
                FileInputStream(localFile).use { input ->
                    input.copyTo(out, bufferSize = 64 * 1024)
                }
                out.flush()
            } ?: throw IOException("تعذّر الكتابة إلى المجلد المخصص")
            return createdUri
        } catch (e: Exception) {
            runCatching { DocumentsContract.deleteDocument(resolver, createdUri) }
            throw e
        }
    }

    private fun saveToDownloadsCollection(
        localFile: File,
        displayName: String,
        mimeType: String,
    ): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/$GALLERY_ALBUM_NAME",
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IOException("تعذّر إنشاء الملف في مجلد التنزيلات")
            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(localFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                    out.flush()
                } ?: throw IOException("تعذّر فتح مجرى الحفظ في مجلد التنزيلات")
                val publishValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, publishValues, null, null)
                return uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                GALLERY_ALBUM_NAME,
            ).apply { mkdirs() }
            val destFile = File(downloadsDir, displayName)
            localFile.copyTo(destFile, overwrite = true)
            MediaScannerConnection.scanFile(
                context,
                arrayOf(destFile.absolutePath),
                arrayOf(mimeType),
                null,
            )
            return Uri.fromFile(destFile)
        }
    }

    private fun saveVideoToMediaStore(
        localFile: File,
        displayName: String,
        mimeType: String,
        baseDirectory: String,
    ): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                put(
                    MediaStore.Video.Media.RELATIVE_PATH,
                    "$baseDirectory/$GALLERY_ALBUM_NAME"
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
                return uri
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        } else {
            @Suppress("DEPRECATION")
            val moviesDir = File(
                Environment.getExternalStoragePublicDirectory(baseDirectory),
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
            return Uri.fromFile(destFile)
        }
    }

    private fun saveImageToMediaStore(
        localFile: File,
        displayName: String,
        mimeType: String,
        baseDirectory: String,
    ): Uri {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(
                    MediaStore.Images.Media.RELATIVE_PATH,
                    "$baseDirectory/$GALLERY_ALBUM_NAME"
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
                Environment.getExternalStoragePublicDirectory(baseDirectory),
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
            queryDownloadsMediaStore(out = results)
        } else {
            @Suppress("DEPRECATION")
            val legacyDirs = listOf(
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), GALLERY_ALBUM_NAME) to MediaType.VIDEO,
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), GALLERY_ALBUM_NAME) to MediaType.PHOTO,
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM), GALLERY_ALBUM_NAME) to null,
                File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), GALLERY_ALBUM_NAME) to null,
            )
            legacyDirs.forEach { (dir, forcedType) ->
                scanLegacyDirectory(dir, forcedType, results)
            }
        }

        // Also include files saved inside the user's selected Custom SAF folder
        val config = locationStore.load()
        if (!config.customTreeUri.isNullOrBlank() && locationStore.hasPersistedTreeAccess(config.customTreeUri)) {
            scanCustomSafFolder(Uri.parse(config.customTreeUri), results)
        }

        results
            .distinctBy { it.uri.toString() }
            .sortedByDescending { it.dateAddedSec }
    }

    suspend fun deleteDownloadedItem(item: DownloadedMediaItem): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            if (item.uri.scheme == "content") {
                if (DocumentsContract.isDocumentUri(context, item.uri)) {
                    DocumentsContract.deleteDocument(context.contentResolver, item.uri)
                } else {
                    context.contentResolver.delete(item.uri, null, null) > 0
                }
            } else {
                val path = item.uri.path ?: return@runCatching false
                File(path).delete()
            }
        }.getOrDefault(false)
    }

    private fun queryDownloadsMediaStore(out: MutableList<DownloadedMediaItem>) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
        )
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

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = cursor.getString(nameCol).orEmpty()
                    val dateAdded = cursor.getLong(dateCol)
                    val size = cursor.getLong(sizeCol)
                    val mime = cursor.getString(mimeCol).orEmpty().lowercase(Locale.US)
                    val isVideo = mime.startsWith("video/") ||
                        displayName.endsWith(".mp4", ignoreCase = true) ||
                        displayName.endsWith(".mov", ignoreCase = true) ||
                        displayName.endsWith(".webm", ignoreCase = true)
                    val isImage = mime.startsWith("image/") ||
                        displayName.endsWith(".jpg", ignoreCase = true) ||
                        displayName.endsWith(".jpeg", ignoreCase = true) ||
                        displayName.endsWith(".png", ignoreCase = true) ||
                        displayName.endsWith(".webp", ignoreCase = true)
                    if (!isVideo && !isImage) continue

                    val mediaType = if (isVideo) MediaType.VIDEO else MediaType.PHOTO
                    val contentUri = android.content.ContentUris.withAppendedId(collection, id)
                    out.add(
                        DownloadedMediaItem(
                            id = "dl_${mediaType.name.lowercase(Locale.US)}_$id",
                            uri = contentUri,
                            displayName = displayName,
                            mimeType = mime.ifBlank {
                                if (mediaType == MediaType.VIDEO) "video/mp4" else "image/jpeg"
                            },
                            mediaType = mediaType,
                            dateAddedSec = dateAdded,
                            sizeBytes = size,
                            durationMs = null,
                            isMerged = displayName.contains("Merged", ignoreCase = true),
                        )
                    )
                }
            }
        }
    }

    private fun scanCustomSafFolder(
        treeUri: Uri,
        out: MutableList<DownloadedMediaItem>,
    ) {
        runCatching {
            val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
            val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
            val projection = arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE,
            )
            context.contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val modCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val sizeCol = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                if (idCol < 0) return

                while (cursor.moveToNext()) {
                    val docId = cursor.getString(idCol) ?: continue
                    val displayName = if (nameCol >= 0) cursor.getString(nameCol).orEmpty() else ""
                    val mime = if (mimeCol >= 0) cursor.getString(mimeCol).orEmpty().lowercase(Locale.US) else ""
                    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) continue

                    val isVideo = mime.startsWith("video/") || displayName.endsWith(".mp4", ignoreCase = true)
                    val isImage = mime.startsWith("image/") ||
                        displayName.endsWith(".jpg", ignoreCase = true) ||
                        displayName.endsWith(".jpeg", ignoreCase = true) ||
                        displayName.endsWith(".png", ignoreCase = true) ||
                        displayName.endsWith(".webp", ignoreCase = true)
                    if (!isVideo && !isImage) continue

                    val lastModMs = if (modCol >= 0) cursor.getLong(modCol) else 0L
                    val size = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
                    val mediaType = if (isVideo) MediaType.VIDEO else MediaType.PHOTO
                    out.add(
                        DownloadedMediaItem(
                            id = "saf_${docUri.toString().hashCode()}",
                            uri = docUri,
                            displayName = displayName.ifBlank { "Snap_${lastModMs / 1000L}" },
                            mimeType = mime.ifBlank {
                                if (mediaType == MediaType.VIDEO) "video/mp4" else "image/jpeg"
                            },
                            mediaType = mediaType,
                            dateAddedSec = if (lastModMs > 0L) lastModMs / 1000L else 0L,
                            sizeBytes = size,
                            durationMs = null,
                            isMerged = displayName.contains("Merged", ignoreCase = true),
                        )
                    )
                }
            }
        }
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
        forcedType: MediaType?,
        out: MutableList<DownloadedMediaItem>,
    ) {
        if (!dir.exists() || !dir.isDirectory) return
        val files = dir.listFiles().orEmpty()
        for (file in files) {
            if (!file.isFile || file.length() <= 0L) continue
            val name = file.name
            val mediaType = forcedType ?: when {
                name.endsWith(".mp4", ignoreCase = true) ||
                    name.endsWith(".mov", ignoreCase = true) ||
                    name.endsWith(".webm", ignoreCase = true) -> MediaType.VIDEO
                name.endsWith(".jpg", ignoreCase = true) ||
                    name.endsWith(".jpeg", ignoreCase = true) ||
                    name.endsWith(".png", ignoreCase = true) ||
                    name.endsWith(".webp", ignoreCase = true) -> MediaType.PHOTO
                else -> continue
            }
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
