package com.example.data

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Removes burned-in Snapchat account username watermarks located near the video's outer edges
 * using Jetpack Media3 Transformer + GPU Crop effect, preserving original aspect quality.
 */
@OptIn(UnstableApi::class)
class VideoWatermarkCleaner(
    private val context: Context,
) {

    suspend fun stripEdgeWatermark(
        inputFile: File,
        outputFile: File,
    ): File = withContext(Dispatchers.Main) {
        if (outputFile.exists()) {
            outputFile.delete()
        }

        val editedItem = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(inputFile)))
            .setEffects(buildEdgeWatermarkCropEffects())
            .build()

        suspendCancellableCoroutine { continuation ->
            var isFinished = false

            val listener = object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    if (isFinished) return
                    isFinished = true
                    if (continuation.isActive) {
                        if (outputFile.exists() && outputFile.length() > 0L) {
                            continuation.resume(outputFile)
                        } else {
                            continuation.resumeWithException(
                                IOException("اكتملت المعالجة لكن ملف الإخراج غير موجود")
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
                    if (continuation.isActive) {
                        continuation.resumeWithException(exportException)
                    }
                }
            }

            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .addListener(listener)
                .build()

            continuation.invokeOnCancellation {
                isFinished = true
                runCatching { transformer.cancel() }
            }

            try {
                transformer.start(editedItem, outputFile.absolutePath)
            } catch (e: Exception) {
                isFinished = true
                if (continuation.isActive) {
                    continuation.resumeWithException(e)
                }
            }
        }
    }

    companion object {
        /**
         * Normalized device coordinates [-1, 1]: trims ~5% left/right and ~8% top/bottom edges
         * where Snapchat burns the ghost badge + `@username` handle into web/Spotlight videos.
         */
        const val LIVE_PREVIEW_SCALE = 1.20f

        fun buildEdgeWatermarkCropEffects(): Effects {
            val cropEffect = Crop(
                /* left = */ -0.90f,
                /* right = */ 0.90f,
                /* bottom = */ -0.84f,
                /* top = */ 0.84f,
            )
            return Effects(emptyList(), listOf(cropEffect))
        }
    }
}
