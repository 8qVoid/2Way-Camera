package com.proteinscan.a2waycamera

import android.content.Context
import android.media.MediaMetadataRetriever
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Crop
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import kotlin.coroutines.resume

object VideoProcessor {
    @OptIn(UnstableApi::class)
    suspend fun processOppositeOrientation(
        context: Context,
        inputFile: File,
        outputFile: File
    ): Boolean = suspendCancellableCoroutine { continuation ->
        try {
            val retriever = MediaMetadataRetriever()
            retriever.setDataSource(inputFile.absolutePath)
            val wString = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
            val hString = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
            val rString = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
            retriever.release()

            val rawWidth = wString?.toIntOrNull() ?: 1920
            val rawHeight = hString?.toIntOrNull() ?: 1080
            val rotation = rString?.toIntOrNull() ?: 0

            val isRotated = rotation == 90 || rotation == 270
            val width = if (isRotated) rawHeight else rawWidth
            val height = if (isRotated) rawWidth else rawHeight

            val currentRatio = width.toFloat() / height.toFloat()
            val isLandscape = currentRatio > 1.0f

            // If it's landscape, target is portrait (9:16). If portrait, target is landscape (16:9).
            val targetRatio = if (isLandscape) 9f / 16f else 16f / 9f

            var left = -1f
            var right = 1f
            var bottom = -1f
            var top = 1f

            if (currentRatio > targetRatio) {
                // Current is wider than target. Crop width.
                val widthScale = targetRatio / currentRatio
                left = -widthScale
                right = widthScale
            } else {
                // Current is taller than target. Crop height.
                val heightScale = currentRatio / targetRatio
                bottom = -heightScale
                top = heightScale
            }

            val cropEffect = Crop(left, right, bottom, top)

            val mediaItem = MediaItem.fromUri(inputFile.toURI().toString())
            val editedMediaItem = EditedMediaItem.Builder(mediaItem)
                .setEffects(
                    Effects(
                        emptyList(), 
                        listOf(cropEffect)
                    )
                )
                .build()

            val transformer = Transformer.Builder(context)
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (continuation.isActive) continuation.resume(true)
                    }

                    override fun onError(
                        composition: Composition,
                        exportResult: ExportResult,
                        exportException: ExportException
                    ) {
                        exportException.printStackTrace()
                        if (continuation.isActive) continuation.resume(false)
                    }
                })
                .build()

            transformer.start(editedMediaItem, outputFile.absolutePath)

            continuation.invokeOnCancellation {
                transformer.cancel()
            }
        } catch (e: Exception) {
            e.printStackTrace()
            if (continuation.isActive) continuation.resume(false)
        }
    }
}
