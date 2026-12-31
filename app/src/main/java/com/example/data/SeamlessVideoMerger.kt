package com.example.data

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class MergeProgress(
    val stage: MergeStage,
    val currentClip: Int,
    val totalClips: Int,
    val percent: Int,
)

enum class MergeStage {
    DOWNLOADING_CLIPS,
    MERGING_VIDEO,
    SAVING_TO_GALLERY,
}

class SeamlessVideoMerger(
    private val context: Context,
    private val gallerySaver: MediaGallerySaver,
) {

    /**
     * Downloads the ordered video stories from the first selected video to the last selected video,
     * concatenates them end-to-end into a single continuous high-quality MP4 with zero trimming
     * or chopping using Jetpack Media3 Transformer Composition, and saves the result to Gallery.
     */
    suspend fun mergeAndSaveVideos(
        orderedVideos: List<StoryItem>,
        hideVideoWatermark: Boolean = true,
        onProgress: (MergeProgress) -> Unit,
    ): Uri {
        if (orderedVideos.size < 2) {
            throw IllegalArgumentException("يلزم اختيار فيديوهين على الأقل للدمج")
        }

        val downloadedFiles = mutableListOf<File>()
        val mergeCacheDir = File(context.cacheDir, "rahma_merge_tmp").apply { mkdirs() }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val mergedOutputFile = File(mergeCacheDir, "Snap_Merged_${timestamp}.mp4")

        try {
            // Stage 1: Download all selected videos in exact selection order (0..45%)
            orderedVideos.forEachIndexed { idx, story ->
                val stepPercent = ((idx.toFloat() / orderedVideos.size) * 45f).toInt()
                onProgress(
                    MergeProgress(
                        stage = MergeStage.DOWNLOADING_CLIPS,
                        currentClip = idx + 1,
                        totalClips = orderedVideos.size,
                        percent = stepPercent,
                    )
                )
                val downloaded = gallerySaver.downloadToCache(
                    url = story.mediaUrl,
                    mediaType = MediaType.VIDEO,
                    filePrefix = "merge_clip_${idx.toString().padStart(2, '0')}",
                )
                downloadedFiles.add(downloaded.file)
            }

            // Stage 2: Lossless-timeline continuous merge via Media3 Transformer Composition (45..95%)
            onProgress(
                MergeProgress(
                    stage = MergeStage.MERGING_VIDEO,
                    currentClip = orderedVideos.size,
                    totalClips = orderedVideos.size,
                    percent = 45,
                )
            )

            concatenateWithMedia3(
                inputFiles = downloadedFiles,
                outputFile = mergedOutputFile,
                hideVideoWatermark = hideVideoWatermark,
                onPercent = { mergePct ->
                    val overall = 45 + (mergePct * 0.50f).toInt().coerceIn(0, 50)
                    onProgress(
                        MergeProgress(
                            stage = MergeStage.MERGING_VIDEO,
                            currentClip = orderedVideos.size,
                            totalClips = orderedVideos.size,
                            percent = overall,
                        )
                    )
                },
            )

            // Stage 3: Publish merged MP4 to Gallery (95..100%)
            onProgress(
                MergeProgress(
                    stage = MergeStage.SAVING_TO_GALLERY,
                    currentClip = orderedVideos.size,
                    totalClips = orderedVideos.size,
                    percent = 96,
                )
            )

            val galleryName = "Snap_Merged_${orderedVideos.size}Clips_${timestamp}.mp4"
            val savedUri = gallerySaver.saveLocalVideoToGallery(
                localFile = mergedOutputFile,
                displayName = galleryName,
                mimeType = "video/mp4",
            )

            onProgress(
                MergeProgress(
                    stage = MergeStage.SAVING_TO_GALLERY,
                    currentClip = orderedVideos.size,
                    totalClips = orderedVideos.size,
                    percent = 100,
                )
            )

            return savedUri
        } finally {
            downloadedFiles.forEach { runCatching { it.delete() } }
            runCatching { mergedOutputFile.delete() }
        }
    }

    @OptIn(UnstableApi::class)
    private suspend fun concatenateWithMedia3(
        inputFiles: List<File>,
        outputFile: File,
        hideVideoWatermark: Boolean,
        onPercent: (Int) -> Unit,
    ) = withContext(Dispatchers.Main) {
        if (outputFile.exists()) {
            outputFile.delete()
        }

        val watermarkEffects = if (hideVideoWatermark) {
            VideoWatermarkCleaner.buildEdgeWatermarkCropEffects()
        } else {
            null
        }
        val editedItems = inputFiles.map { file ->
            // Full timeline preserved with zero chopping; optional edge-crop strips burned-in @username
            val builder = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(file)))
            if (watermarkEffects != null) {
                builder.setEffects(watermarkEffects)
            }
            builder.build()
        }

        val sequence = EditedMediaItemSequence.Builder(editedItems).build()
        val composition = Composition.Builder(listOf(sequence)).build()

        suspendCancellableCoroutine { continuation ->
            val mainHandler = Handler(Looper.getMainLooper())
            val progressHolder = ProgressHolder()
            var isFinished = false

            lateinit var transformer: Transformer
            lateinit var progressRunnable: Runnable

            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (isFinished) return
                    isFinished = true
                    mainHandler.removeCallbacks(progressRunnable)
                    onPercent(100)
                    if (continuation.isActive) {
                        if (outputFile.exists() && outputFile.length() > 0L) {
                            continuation.resume(Unit)
                        } else {
                            continuation.resumeWithException(
                                IOException("اكتمل الدمج لكن ملف الإخراج غير موجود")
                            )
                        }
                    }
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException,
                ) {
                    if (isFinished) return
                    isFinished = true
                    mainHandler.removeCallbacks(progressRunnable)
                    if (continuation.isActive) {
                        continuation.resumeWithException(exportException)
                    }
                }
            }

            transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(listener)
                .build()

            progressRunnable = object : Runnable {
                override fun run() {
                    if (isFinished) return
                    val state = transformer.getProgress(progressHolder)
                    if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                        onPercent(progressHolder.progress.coerceIn(0, 99))
                    }
                    mainHandler.postDelayed(this, 180L)
                }
            }

            continuation.invokeOnCancellation {
                isFinished = true
                mainHandler.removeCallbacks(progressRunnable)
                runCatching { transformer.cancel() }
            }

            try {
                transformer.start(composition, outputFile.absolutePath)
                mainHandler.postDelayed(progressRunnable, 180L)
            } catch (e: Exception) {
                isFinished = true
                mainHandler.removeCallbacks(progressRunnable)
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }
        }
    }
}
