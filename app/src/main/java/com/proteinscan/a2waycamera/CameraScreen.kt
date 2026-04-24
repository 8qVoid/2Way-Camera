package com.proteinscan.a2waycamera

import android.Manifest
import android.graphics.Bitmap
import android.view.TextureView
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.outlined.Cameraswitch
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val BackgroundStart = Color(0xFF171717)
private val BackgroundEnd = Color(0xFF050505)
private val Glass = Color(0x33181818)
private val GlassStrong = Color(0x66111111)
private val Border = Color(0x33FFFFFF)
private val AccentRed = Color(0xFFFF453A)
private val AccentBlue = Color(0xFF7FC7FF)

@OptIn(ExperimentalPermissionsApi::class)
@Composable
fun CameraScreen() {
    val permissionsState = rememberMultiplePermissionsState(
        permissions = listOf(
            Manifest.permission.CAMERA,
            Manifest.permission.RECORD_AUDIO
        )
    )

    if (permissionsState.allPermissionsGranted) {
        CameraContent()
    } else {
        PermissionPrompt(
            onRequest = { permissionsState.launchMultiplePermissionRequest() }
        )
    }
}

@Composable
private fun PermissionPrompt(onRequest: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(BackgroundStart, BackgroundEnd)
                )
            ),
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = GlassStrong,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier
                .padding(24.dp)
                .border(1.dp, Border, RoundedCornerShape(28.dp))
        ) {
            Column(
                modifier = Modifier.padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Text(
                    text = "Allow camera access",
                    color = Color.White,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Record once and export synced vertical and horizontal videos.",
                    color = Color.White.copy(alpha = 0.72f),
                    style = MaterialTheme.typography.bodyMedium,
                    textAlign = TextAlign.Center
                )
                Button(onClick = onRequest) {
                    Text("Continue")
                }
            }
        }
    }
}

@Composable
fun CameraContent() {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val coroutineScope = rememberCoroutineScope()
    val cameraController = remember { CameraController(context) }

    var isRecording by remember { mutableStateOf(false) }
    var exportDualFormats by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var topTextureView by remember { mutableStateOf<TextureView?>(null) }
    var bottomTextureView by remember { mutableStateOf<TextureView?>(null) }
    var recentThumbnail by remember { mutableStateOf<Bitmap?>(null) }
    var recordingSeconds by remember { mutableLongStateOf(0L) }
    var isRecordingPaused by remember { mutableStateOf(false) }
    var isFrontCamera by remember { mutableStateOf(false) }
    var isFlashAvailable by remember { mutableStateOf(true) }
    var isFlashEnabled by remember { mutableStateOf(false) }

    LaunchedEffect(isRecording) {
        if (isRecording) {
            recordingSeconds = 0L
            while (isRecording) {
                delay(1_000)
                if (!isRecordingPaused) {
                    recordingSeconds += 1
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        recentThumbnail = withContext(Dispatchers.IO) {
            StorageManager.getLatestSavedVideoThumbnail(context)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            cameraController.release()
        }
    }

    LaunchedEffect(topTextureView, bottomTextureView, isFrontCamera) {
        val topView = topTextureView ?: return@LaunchedEffect
        val bottomView = bottomTextureView ?: return@LaunchedEffect

        cameraController.bindCamera(
            lifecycleOwner = lifecycleOwner,
            primaryTextureView = topView,
            secondaryTextureView = bottomView,
            onCameraReady = { flashAvailable, frontCamera, torchEnabled ->
                isFlashAvailable = flashAvailable
                isFrontCamera = frontCamera
                isFlashEnabled = torchEnabled
            }
        )
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(BackgroundStart, Color.Black, BackgroundEnd)
                )
            )
    ) {
        val previewPanelHeight = maxHeight * 0.68f

        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.statusBars)
                .windowInsetsPadding(androidx.compose.foundation.layout.WindowInsets.navigationBars)
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            DualPreviewPanel(
                previewPanelHeight = previewPanelHeight,
                isRecording = isRecording,
                isFrontCamera = isFrontCamera,
                isFlashAvailable = isFlashAvailable,
                isFlashEnabled = isFlashEnabled,
                elapsedSeconds = recordingSeconds,
                onTopPreviewReady = { textureView -> topTextureView = textureView },
                onBottomPreviewReady = { textureView -> bottomTextureView = textureView },
                onPreviewTap = { textureView, x, y ->
                    cameraController.focusAt(textureView, x, y)
                },
                onFlashTap = {
                    if (!isRecording && isFlashAvailable) {
                        cameraController.setTorchEnabled(!isFlashEnabled) { flashAvailable, frontCamera, torchEnabled ->
                            isFlashAvailable = flashAvailable
                            isFrontCamera = frontCamera
                            isFlashEnabled = torchEnabled
                        }
                    }
                },
                onFlipTap = {
                    if (!isRecording) {
                        cameraController.flipCamera { flashAvailable, frontCamera, torchEnabled ->
                            isFlashAvailable = flashAvailable
                            isFrontCamera = frontCamera
                            isFlashEnabled = torchEnabled
                        }
                    }
                }
            )

            Spacer(modifier = Modifier.height(18.dp))

            BottomControls(
                isRecording = isRecording,
                isRecordingPaused = isRecordingPaused,
                isProcessing = isProcessing,
                recentThumbnail = recentThumbnail,
                exportDualFormats = exportDualFormats,
                onToggleDualFormats = { exportDualFormats = it },
                onRecentClick = {
                    val opened = StorageManager.openLatestSavedVideo(context)
                    if (!opened) {
                        Toast.makeText(context, "No recent saved video yet", Toast.LENGTH_SHORT).show()
                    }
                },
                onPauseResumeClick = {
                    if (!isRecording) {
                        Toast.makeText(context, "Start recording first", Toast.LENGTH_SHORT).show()
                    } else if (isRecordingPaused) {
                        val resumed = cameraController.resumeRecording()
                        if (resumed) {
                            isRecordingPaused = false
                        }
                    } else {
                        val paused = cameraController.pauseRecording()
                        if (paused) {
                            isRecordingPaused = true
                        }
                    }
                },
                onRecordClick = {
                    if (isRecording) {
                        cameraController.stopRecording()
                        isRecording = false
                        isRecordingPaused = false
                    } else {
                        val timestamp =
                            SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                        val originalFile = File(context.cacheDir, "REC_$timestamp.mp4")

                        isRecording = true
                        isRecordingPaused = false
                        cameraController.startRecording(
                            outputFile = originalFile,
                            onVideoSaved = { savedFile ->
                                coroutineScope.launch {
                                    isProcessing = true
                                    try {
                                        StorageManager.saveVideoToGallery(
                                            context = context,
                                            videoFile = savedFile,
                                            displayName = "REC_${timestamp}_VerticalMaster"
                                        )

                                        if (exportDualFormats) {
                                            val processedFile =
                                                File(context.cacheDir, "REC_${timestamp}_Horizontal.mp4")
                                            val success = VideoProcessor.processOppositeOrientation(
                                                context = context,
                                                inputFile = savedFile,
                                                outputFile = processedFile
                                            )
                                            if (success) {
                                                StorageManager.saveVideoToGallery(
                                                    context = context,
                                                    videoFile = processedFile,
                                                    displayName = "REC_${timestamp}_Horizontal"
                                                )
                                                processedFile.delete()
                                            }
                                        }

                                        val latestThumbnail = withContext(Dispatchers.IO) {
                                            StorageManager.getLatestSavedVideoThumbnail(context)
                                        }

                                        withContext(Dispatchers.Main) {
                                            recentThumbnail = latestThumbnail
                                            Toast.makeText(
                                                context,
                                                if (exportDualFormats) {
                                                    "Saved synced vertical and horizontal videos"
                                                } else {
                                                    "Saved master recording"
                                                },
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    } catch (e: Exception) {
                                        e.printStackTrace()
                                        withContext(Dispatchers.Main) {
                                            Toast.makeText(
                                                context,
                                                "Export failed: ${e.message ?: "Unknown error"}",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        }
                                    } finally {
                                        isProcessing = false
                                        isRecording = false
                                        isRecordingPaused = false
                                        savedFile.delete()
                                    }
                                }
                            },
                            onError = { err ->
                                isRecording = false
                                isRecordingPaused = false
                                coroutineScope.launch(Dispatchers.Main) {
                                    Toast.makeText(
                                        context,
                                        "Recording failed: ${err.message}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        )
                    }
                }
            )
        }

        if (isProcessing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    CircularProgressIndicator(color = Color.White)
                    Text(
                        text = "Finishing your second format...",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
            }
        }
    }
}

@Composable
private fun DualPreviewPanel(
    previewPanelHeight: Dp,
    isRecording: Boolean,
    isFrontCamera: Boolean,
    isFlashAvailable: Boolean,
    isFlashEnabled: Boolean,
    elapsedSeconds: Long,
    onTopPreviewReady: (TextureView) -> Unit,
    onBottomPreviewReady: (TextureView) -> Unit,
    onPreviewTap: (TextureView, Float, Float) -> Unit,
    onFlashTap: () -> Unit,
    onFlipTap: () -> Unit
) {
    var topPreviewView by remember { mutableStateOf<TextureView?>(null) }
    var bottomPreviewView by remember { mutableStateOf<TextureView?>(null) }
    var topFocusPoint by remember { mutableStateOf<Offset?>(null) }
    var bottomFocusPoint by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(topFocusPoint) {
        if (topFocusPoint != null) {
            delay(700)
            topFocusPoint = null
        }
    }

    LaunchedEffect(bottomFocusPoint) {
        if (bottomFocusPoint != null) {
            delay(700)
            bottomFocusPoint = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .height(previewPanelHeight),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .clip(RoundedCornerShape(34.dp))
                .background(Color(0xFF111111))
                .border(1.dp, Border, RoundedCornerShape(34.dp))
                .padding(12.dp)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .aspectRatio(9f / 16f)
                    .align(Alignment.Center)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Color.Black)
            ) {
                CameraTextureLayer(
                    modifier = Modifier.fillMaxSize(),
                    focusPoint = topFocusPoint,
                    onPreviewReady = { textureView ->
                        topPreviewView = textureView
                        onTopPreviewReady(textureView)
                    },
                    onTap = { offset ->
                        topFocusPoint = offset
                        topPreviewView?.let { onPreviewTap(it, offset.x, offset.y) }
                    }
                )

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Black.copy(alpha = 0.5f), Color.Transparent)
                            )
                        )
                        .padding(16.dp)
                ) {
                    TopOverlayBar(
                        isRecording = isRecording,
                        elapsedSeconds = elapsedSeconds,
                        isFrontCamera = isFrontCamera,
                        isFlashAvailable = isFlashAvailable,
                        isFlashEnabled = isFlashEnabled,
                        onFlashTap = onFlashTap,
                        onFlipTap = onFlipTap
                    )
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 9f)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF101010))
                .border(1.dp, Border, RoundedCornerShape(28.dp))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .clip(RoundedCornerShape(22.dp))
                    .background(Color.Black)
            ) {
                CameraTextureLayer(
                    modifier = Modifier.fillMaxSize(),
                    focusPoint = bottomFocusPoint,
                    onPreviewReady = { textureView ->
                        bottomPreviewView = textureView
                        onBottomPreviewReady(textureView)
                    },
                    onTap = { offset ->
                        bottomFocusPoint = offset
                        bottomPreviewView?.let { onPreviewTap(it, offset.x, offset.y) }
                    }
                )

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(
                            Brush.verticalGradient(
                                colors = listOf(Color.Transparent, Color.Black.copy(alpha = 0.3f))
                            )
                        )
                )
            }
        }
    }
}

@Composable
private fun CameraTextureLayer(
    modifier: Modifier,
    focusPoint: Offset?,
    onPreviewReady: (TextureView) -> Unit,
    onTap: (Offset) -> Unit
) {
    Box(
        modifier = modifier
    ) {
        AndroidView(
            factory = { ctx ->
                TextureView(ctx).apply {
                    onPreviewReady(this)
                }
            },
            modifier = Modifier.fillMaxSize()
        )

        PreviewTapOverlay(
            focusPoint = focusPoint,
            onTap = onTap
        )
    }
}

@Composable
private fun PreviewTapOverlay(
    focusPoint: Offset?,
    onTap: (Offset) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(Unit) {
                detectTapGestures { offset -> onTap(offset) }
            }
    ) {
        FocusIndicator(focusPoint = focusPoint)
    }
}

@Composable
private fun FocusIndicator(focusPoint: Offset?) {
    val point = focusPoint ?: return
    Canvas(modifier = Modifier.fillMaxSize()) {
        drawCircle(
            color = AccentBlue,
            radius = 32.dp.toPx(),
            center = point,
            style = Stroke(width = 2.dp.toPx())
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.75f),
            radius = 20.dp.toPx(),
            center = point,
            style = Stroke(width = 1.dp.toPx())
        )
    }
}

@Composable
private fun TopOverlayBar(
    isRecording: Boolean,
    elapsedSeconds: Long,
    isFrontCamera: Boolean,
    isFlashAvailable: Boolean,
    isFlashEnabled: Boolean,
    onFlashTap: () -> Unit,
    onFlipTap: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassIconButton(
                enabled = isFlashAvailable,
                onClick = onFlashTap
            ) {
                Icon(
                    imageVector = if (isFlashEnabled) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                    contentDescription = "Flash",
                    tint = if (isFlashAvailable) Color.White else Color.White.copy(alpha = 0.35f)
                )
            }

            GlassIconButton(onClick = onFlipTap) {
                Icon(
                    imageVector = Icons.Outlined.Cameraswitch,
                    contentDescription = "Flip camera",
                    tint = Color.White
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            RecordingChip(
                isRecording = isRecording,
                elapsedSeconds = elapsedSeconds
            )
            Text(
                text = if (isFrontCamera) "FRONT" else "REC",
                color = Color.White,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold
            )
            Icon(
                imageVector = Icons.Rounded.FiberManualRecord,
                contentDescription = null,
                tint = if (isRecording) AccentRed else Color.White.copy(alpha = 0.4f),
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

@Composable
private fun RecordingChip(
    isRecording: Boolean,
    elapsedSeconds: Long
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(if (isRecording) AccentRed else GlassStrong)
            .border(1.dp, Border, RoundedCornerShape(16.dp))
            .padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text(
            text = formatElapsedTime(elapsedSeconds),
            color = Color.White,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun BottomControls(
    isRecording: Boolean,
    isRecordingPaused: Boolean,
    isProcessing: Boolean,
    recentThumbnail: Bitmap?,
    exportDualFormats: Boolean,
    onToggleDualFormats: (Boolean) -> Unit,
    onRecentClick: () -> Unit,
    onPauseResumeClick: () -> Unit,
    onRecordClick: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp)
    ) {
        Surface(
            color = Glass,
            shape = RoundedCornerShape(26.dp),
            modifier = Modifier.border(1.dp, Border, RoundedCornerShape(26.dp))
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "Dual export",
                        color = Color.White,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Save both vertical and horizontal cuts",
                        color = Color.White.copy(alpha = 0.66f),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Switch(
                    checked = exportDualFormats,
                    onCheckedChange = onToggleDualFormats,
                    enabled = !isProcessing
                )
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically
        ) {
            RecentThumbnailButton(
                thumbnail = recentThumbnail,
                label = "Recent",
                enabled = !isProcessing,
                onClick = onRecentClick
            )

            RecordButton(
                isRecording = isRecording,
                enabled = !isProcessing,
                onClick = onRecordClick
            )

            SecondaryCircleButton(
                icon = if (isRecordingPaused) Icons.Filled.PlayArrow else Icons.Outlined.Pause,
                label = if (isRecordingPaused) "Resume" else "Pause",
                enabled = isRecording && !isProcessing,
                onClick = onPauseResumeClick
            )
        }
    }
}

@Composable
private fun RecordButton(
    isRecording: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(104.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.08f))
            .border(3.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        Button(
            onClick = onClick,
            enabled = enabled,
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isRecording) AccentRed else Color.White
            ),
            modifier = Modifier.size(78.dp)
        ) {
            if (isRecording) {
                Icon(
                    imageVector = Icons.Rounded.Stop,
                    contentDescription = "Stop recording",
                    tint = Color.White,
                    modifier = Modifier.size(34.dp)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(AccentRed)
                )
            }
        }
    }
}

@Composable
private fun SecondaryCircleButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(66.dp)
                .clip(CircleShape)
                .background(if (enabled) GlassStrong else Glass)
                .border(1.dp, Border, CircleShape)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f),
                modifier = Modifier.size(28.dp)
            )
        }
        Text(
            text = label,
            color = if (enabled) Color.White.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.35f),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun RecentThumbnailButton(
    thumbnail: Bitmap?,
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Box(
            modifier = Modifier
                .size(66.dp)
                .clip(CircleShape)
                .background(if (enabled) GlassStrong else Glass)
                .border(1.dp, Border, CircleShape)
                .clickable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center
        ) {
            if (thumbnail != null) {
                Image(
                    bitmap = thumbnail.asImageBitmap(),
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.18f))
                )
            } else {
                Icon(
                    imageVector = Icons.Outlined.PhotoLibrary,
                    contentDescription = label,
                    tint = if (enabled) Color.White else Color.White.copy(alpha = 0.35f),
                    modifier = Modifier.size(28.dp)
                )
            }
        }
        Text(
            text = label,
            color = if (enabled) Color.White.copy(alpha = 0.7f) else Color.White.copy(alpha = 0.35f),
            style = MaterialTheme.typography.labelMedium
        )
    }
}

@Composable
private fun GlassIconButton(
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .background(if (enabled) GlassStrong else Glass)
            .border(1.dp, Border, CircleShape)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

private fun formatElapsedTime(elapsedSeconds: Long): String {
    val minutes = elapsedSeconds / 60
    val seconds = elapsedSeconds % 60
    return String.format(Locale.US, "00:%02d:%02d", minutes, seconds)
}
