/*
 * Copyright 2026 Google LLC
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.google.ai.edge.gallery.customtasks.doorbell

import android.app.Activity
import android.content.Intent
import android.view.WindowManager
import androidx.camera.core.CameraSelector
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.outlined.Doorbell
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import com.google.ai.edge.gallery.customtasks.common.CustomTaskData
import com.google.ai.edge.gallery.customtasks.doorbell.data.DoorbellEvent
import com.google.ai.edge.gallery.customtasks.doorbell.viewmodels.DoorbellLanguage
import com.google.ai.edge.gallery.customtasks.doorbell.viewmodels.DoorbellAsrState
import com.google.ai.edge.gallery.customtasks.doorbell.viewmodels.DoorbellChatMessage
import com.google.ai.edge.gallery.customtasks.doorbell.viewmodels.DoorbellSpeaker
import com.google.ai.edge.gallery.customtasks.doorbell.viewmodels.DoorbellViewModel
import androidx.core.content.FileProvider
import com.google.ai.edge.gallery.ui.common.LiveCameraView
import com.google.ai.edge.gallery.ui.common.LiveVideoCaptureController
import com.google.ai.edge.gallery.ui.common.LiveVideoRecordingState
import com.google.ai.edge.gallery.ui.common.PermissionAccessKind
import com.google.ai.edge.gallery.ui.common.rememberPermissionAccessState
import com.google.ai.edge.gallery.ui.modelmanager.ModelManagerViewModel
import com.google.ai.edge.gallery.ui.common.ConfigTab
import com.google.ai.edge.gallery.ui.common.TaskConfigDialog
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.common.InputImage
import java.io.File
import java.security.MessageDigest
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun DoorbellScreen(
  data: CustomTaskData,
  viewModel: DoorbellViewModel = hiltViewModel(),
) {
  val context = LocalContext.current
  val activity = context as? Activity
  val modelManagerViewModel: ModelManagerViewModel = data.modelManagerViewModel
  val modelManagerState by modelManagerViewModel.uiState.collectAsStateWithLifecycle()
  val model = modelManagerState.selectedModel
  val cameraPermission = rememberPermissionAccessState(PermissionAccessKind.CAMERA)
  val microphonePermission = rememberPermissionAccessState(PermissionAccessKind.MICROPHONE)
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val events by viewModel.events.collectAsState(initial = emptyList())
  val scope = rememberCoroutineScope()
  var videoCapture by remember { mutableStateOf<LiveVideoCaptureController?>(null) }
  var faceDwellStart by remember { mutableStateOf(0L) }
  val isFaceDetectionInProgress = remember { AtomicBoolean(false) }
  var wasTriggered by remember { mutableStateOf(false) }
  var showEvents by remember { mutableStateOf(false) }
  var showLanguageMenu by remember { mutableStateOf(false) }
  var showConfigureSettings by remember { mutableStateOf(false) }
  var adminDialog by remember { mutableStateOf(false) }
  var adminPin by remember { mutableStateOf("") }
  var adminPinIsSetup by remember { mutableStateOf(false) }
  var adminMessage by remember { mutableStateOf("") }
  val pinPrefs = remember { context.getSharedPreferences("doorbell_kiosk", 0) }
  val tapCounter = remember { AtomicLong(0L) }
  val chatListState = rememberLazyListState()
  val modelInitStatus by model.initStatusFlow.collectAsStateWithLifecycle()
  val recordingStateFlow =
    remember(videoCapture) {
      videoCapture?.recordingState ?: MutableStateFlow(LiveVideoRecordingState.IDLE)
    }
  val recordingState by recordingStateFlow.collectAsStateWithLifecycle()
  val hasVisitorDraft =
    uiState.visitorCaption.isNotBlank() &&
      uiState.conversation.lastOrNull()?.let {
        it.speaker == DoorbellSpeaker.VISITOR && it.text == uiState.visitorCaption
      } != true

  LaunchedEffect(uiState.conversation.size, uiState.visitorCaption) {
    val itemCount = uiState.conversation.size + if (hasVisitorDraft) 1 else 0
    if (itemCount > 0) chatListState.animateScrollToItem(itemCount - 1)
  }
  var pinHash by remember { mutableStateOf(pinPrefs.getString("admin_pin_sha256", null)) }
  fun relockKiosk() {
    showEvents = false
    data.setTopBarVisible(false)
    data.setAppBarControlsDisabled(true)
    if (activity != null) {
      WindowCompat.setDecorFitsSystemWindows(activity.window, false)
      WindowInsetsControllerCompat(activity.window, activity.window.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
      }
      runCatching { activity.startLockTask() }
    }
  }
  val detector = remember {
    FaceDetection.getClient(
      FaceDetectorOptions.Builder()
        .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
        .setMinFaceSize(0.08f)
        .build()
    )
  }

  LaunchedEffect(pinHash) {
    if (pinHash == null) {
      adminPinIsSetup = true
      adminPin = ""
      adminDialog = true
    } else if (activity != null) {
      runCatching { activity.startLockTask() }
    }
  }

  DisposableEffect(activity) {
    data.setTopBarVisible(false)
    data.setAppBarControlsDisabled(true)
    if (activity != null) {
      activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
      WindowCompat.setDecorFitsSystemWindows(activity.window, false)
      WindowInsetsControllerCompat(activity.window, activity.window.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.systemBars())
      }
    }
    onDispose {
      viewModel.stop()
      if (activity != null) {
        runCatching { activity.stopLockTask() }
        activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowInsetsControllerCompat(activity.window, activity.window.decorView)
          .show(WindowInsetsCompat.Type.systemBars())
      }
      data.setAppBarControlsDisabled(false)
      data.setTopBarVisible(true)
      detector.close()
    }
  }

  LaunchedEffect(model, cameraPermission.isGranted, microphonePermission.isGranted) {
    if (cameraPermission.isGranted) {
      microphonePermission.requestOrRun { viewModel.startListening(model) }
    }
  }

  LaunchedEffect(modelInitStatus) {
    if (modelInitStatus is com.google.ai.edge.gallery.data.Model.InitializationStatus.Initialized) {
      viewModel.onMainModelReady()
    }
  }

  LaunchedEffect(
    uiState.activeEventId,
    uiState.visitorCaption,
    uiState.assistantCaption,
    uiState.isThinking,
    uiState.isSpeaking,
  ) {
    val eventId = uiState.activeEventId ?: return@LaunchedEffect
    if (uiState.isThinking || uiState.isSpeaking) return@LaunchedEffect
    delay(10_000L)
    val current = uiState.activeEventId
    if (current == eventId && !uiState.isThinking && !uiState.isSpeaking) {
      viewModel.onVideoFinalized(videoCapture?.stop()?.toString())
    }
  }

  Box(Modifier.fillMaxSize().background(Color.Black)) {
    LiveCameraView(
      modifier = Modifier.fillMaxSize(),
      cameraSelector = CameraSelector.DEFAULT_FRONT_CAMERA,
      preferredSize = 640,
      renderPreview = false,
      onVideoCaptureControllerChanged = { videoCapture = it },
      enableImageAnalysis = true,
      minimumAnalysisFrameIntervalMillis = 180L,
      onBitmap = { bitmap, imageProxy ->
        viewModel.setLatestFrame(bitmap)
        if (isFaceDetectionInProgress.compareAndSet(false, true)) {
          val inputImage = runCatching { InputImage.fromBitmap(bitmap, 0) }.getOrNull()
          imageProxy.close()
          if (inputImage == null) {
            isFaceDetectionInProgress.set(false)
          } else {
            detector.process(inputImage)
              .addOnSuccessListener { faces ->
                val now = System.currentTimeMillis()
                val face = faces.maxByOrNull { it.boundingBox.width() }
                val close = face != null && face.boundingBox.width().toFloat() / bitmap.width >= 0.12f
                if (!close) {
                  faceDwellStart = 0L
                  wasTriggered = false
                } else if (!wasTriggered) {
                  if (faceDwellStart == 0L) faceDwellStart = now
                  if (now - faceDwellStart >= 700L) {
                    if (
                      microphonePermission.isGranted &&
                        modelInitStatus is com.google.ai.edge.gallery.data.Model.InitializationStatus.Initialized
                    ) {
                      wasTriggered = true
                      scope.launch {
                        val displayName = "Doorbell_${now}.mp4"
                        runCatching { videoCapture?.start(displayName) }
                        viewModel.onPersonDetected()
                      }
                    } else {
                      faceDwellStart = now
                    }
                  }
                }
              }
              .addOnCompleteListener { isFaceDetectionInProgress.set(false) }
          }
        } else {
          imageProxy.close()
        }
      },
    )

    if (uiState.conversation.isEmpty() && !hasVisitorDraft) {
      Column(
        modifier = Modifier.align(Alignment.Center),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        Icon(
          imageVector = Icons.Outlined.Doorbell,
          contentDescription = null,
          tint = Color(0xFFFFC857),
          modifier = Modifier.size(68.dp),
        )
        Text("Ready for visitors", color = Color.White.copy(alpha = 0.78f))
      }
    } else {
      LazyColumn(
        state = chatListState,
        modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter)
          .padding(top = 82.dp, bottom = 142.dp, start = 18.dp, end = 18.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
      ) {
        items(uiState.conversation, key = { it.id }) { message ->
          DoorbellChatBubble(message)
        }
        if (hasVisitorDraft) {
          item(key = "visitor-live-caption") {
            DoorbellChatBubble(
              message = DoorbellChatMessage(
                id = "visitor-live-caption",
                speaker = DoorbellSpeaker.VISITOR,
                text = uiState.visitorCaption,
              ),
              live = true,
            )
          }
        }
      }
    }

    // Header and language setting.
    Row(
      Modifier.fillMaxWidth().align(Alignment.TopCenter).padding(18.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
      Text("DOORBELL", color = Color.White, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
      IconButton(
        onClick = { showConfigureSettings = true },
        enabled = modelInitStatus is com.google.ai.edge.gallery.data.Model.InitializationStatus.Initialized,
      ) {
        Icon(Icons.Rounded.Tune, contentDescription = "Configure settings", tint = Color.White)
      }
      Box {
        OutlinedButton(onClick = { showLanguageMenu = true }) { Text(uiState.language.displayName) }
        DropdownMenu(expanded = showLanguageMenu, onDismissRequest = { showLanguageMenu = false }) {
          DoorbellLanguage.entries.forEach { language ->
            DropdownMenuItem(
              text = { Text(language.displayName) },
              onClick = { viewModel.setLanguage(language); showLanguageMenu = false },
            )
          }
        }
      }
    }

    Column(
      Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      AsrIndicator(
        state = uiState.asrState,
        microphoneGranted = microphonePermission.isGranted,
        modifier = Modifier.align(Alignment.CenterHorizontally),
      )
      RecordingIndicator(recordingState)
      Text(
        text = when {
          recordingState == LiveVideoRecordingState.STARTING -> "Starting visitor video…"
          recordingState == LiveVideoRecordingState.RECORDING -> "Recording visitor video"
          recordingState == LiveVideoRecordingState.STOPPING -> "Saving visitor video…"
          recordingState == LiveVideoRecordingState.SAVED -> "Video saved"
          recordingState == LiveVideoRecordingState.FAILED -> "Video recording failed"
          !microphonePermission.isGranted -> "Microphone access is needed for visitor recognition"
          uiState.isThinking -> "Thinking…"
          uiState.isSpeaking -> "Speaking · listening resumes after reply"
          uiState.isListening -> "Listening for a visitor"
          else -> uiState.error ?: "Waiting for a visitor"
        },
        color = Color.White.copy(alpha = 0.78f),
        style = MaterialTheme.typography.labelLarge,
        modifier = Modifier.fillMaxWidth(),
        textAlign = TextAlign.Center,
      )
    }

    // A hidden five-tap corner opens the PIN gate, following ai-doorbell's admin affordance.
    Box(
      Modifier.align(Alignment.TopEnd).size(72.dp).clickable {
        if (tapCounter.incrementAndGet() % 5L == 0L) {
          adminPinIsSetup = pinHash == null
          adminPin = ""
          adminMessage = ""
          adminDialog = true
        }
      }
    )
  }

  if (showConfigureSettings) {
    val task = modelManagerViewModel.getTaskById(com.google.ai.edge.gallery.data.BuiltInTaskId.LLM_DOORBELL)
    if (task != null) {
      TaskConfigDialog(
        task = task,
        model = model,
        modelManagerViewModel = modelManagerViewModel,
        allowEditingSystemPrompt = true,
        curSystemPrompt = uiState.systemPrompt,
        defaultSystemPrompt = com.google.ai.edge.gallery.customtasks.doorbell.DOORBELL_SYSTEM_PROMPT,
        onSystemPromptChanged = viewModel::updateSystemPrompt,
        initialTab = ConfigTab.AUDIO,
        onDismissed = { showConfigureSettings = false },
      )
    }
  }

  if (showEvents) {
    AlertDialog(
      onDismissRequest = { relockKiosk() },
      title = { Text("Visitor events") },
      text = {
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          items(events, key = { it.id }) { event ->
            EventRow(event = event, onDelete = { viewModel.deleteEvent(event) })
          }
        }
      },
      confirmButton = { TextButton(onClick = { relockKiosk() }) { Text("Done") } },
    )
  }

  if (adminDialog) {
    AlertDialog(
      onDismissRequest = { if (pinHash != null) adminDialog = false },
      title = { Text(if (adminPinIsSetup) "Set admin PIN" else "Admin PIN") },
      text = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          Text("Enter a 4-digit PIN to leave Doorbell kiosk mode.")
          OutlinedTextField(value = adminPin, onValueChange = { adminPin = it.filter(Char::isDigit).take(4) }, label = { Text("4-digit PIN") })
          if (adminMessage.isNotBlank()) Text(adminMessage, color = MaterialTheme.colorScheme.error)
        }
      },
      confirmButton = {
        TextButton(onClick = {
          if (adminPin.length != 4) {
            adminMessage = "Enter four digits."
          } else {
            val hash = sha256(adminPin)
            if (adminPinIsSetup) {
              pinPrefs.edit().putString("admin_pin_sha256", hash).apply()
              pinHash = hash
              adminDialog = false
            } else if (hash == pinHash) {
              adminDialog = false
              activity?.let { runCatching { it.stopLockTask() } }
              data.setTopBarVisible(true)
              data.setAppBarControlsDisabled(false)
              showEvents = true
            } else {
              adminMessage = "That PIN did not match."
            }
          }
        }) { Text("Unlock") }
      },
      dismissButton =
        if (pinHash != null) {
          { TextButton(onClick = { adminDialog = false }) { Text("Cancel") } }
        } else {
          null
        },
    )
  }
}

@Composable
private fun RecordingIndicator(state: LiveVideoRecordingState) {
  val active = state == LiveVideoRecordingState.RECORDING
  val label =
    when (state) {
      LiveVideoRecordingState.STARTING -> "Starting video"
      LiveVideoRecordingState.RECORDING -> "RECORDING"
      LiveVideoRecordingState.STOPPING -> "Saving video"
      LiveVideoRecordingState.SAVED -> "Video saved"
      LiveVideoRecordingState.FAILED -> "Video recording failed"
      LiveVideoRecordingState.IDLE -> return
    }
  Surface(color = Color.Black.copy(alpha = 0.74f), shape = RoundedCornerShape(50)) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text("●", color = if (active) Color(0xFFFF5252) else Color(0xFFFFC857))
      Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
  }
}

@Composable
private fun AsrIndicator(
  state: DoorbellAsrState,
  microphoneGranted: Boolean,
  modifier: Modifier = Modifier,
) {
  val (label, color) =
    if (!microphoneGranted) {
      "MICROPHONE REQUIRED" to Color(0xFFFFC857)
    } else {
      when (state) {
        DoorbellAsrState.STARTING -> "STARTING" to Color(0xFF64B5F6)
        DoorbellAsrState.LISTENING -> "LISTENING" to Color(0xFF69DB9A)
        DoorbellAsrState.PAUSED -> "PAUSED" to Color(0xFFFFC857)
        DoorbellAsrState.STOPPED -> "STOPPED" to Color(0xFFB0BEC5)
        DoorbellAsrState.ERROR -> "ERROR" to Color(0xFFFF6B6B)
      }
    }
  Surface(
    modifier = modifier,
    color = Color.Black.copy(alpha = 0.74f),
    shape = RoundedCornerShape(50),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      Text("●", color = color)
      Text("ASR · $label", color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
  }
}

@Composable
private fun DoorbellChatBubble(message: DoorbellChatMessage, live: Boolean = false) {
  val isDoorbell = message.speaker == DoorbellSpeaker.DOORBELL
  Row(
    modifier = Modifier.fillMaxWidth(),
    horizontalArrangement = if (isDoorbell) Arrangement.End else Arrangement.Start,
  ) {
    Surface(
      modifier = Modifier.fillMaxWidth(0.82f),
      color = if (isDoorbell) Color(0xFF173A55) else Color(0xFF292929),
      shape = RoundedCornerShape(
        topStart = 18.dp,
        topEnd = 18.dp,
        bottomEnd = if (isDoorbell) 4.dp else 18.dp,
        bottomStart = if (isDoorbell) 18.dp else 4.dp,
      ),
    ) {
      Column(Modifier.padding(horizontal = 15.dp, vertical = 11.dp)) {
        Text(
          text = if (isDoorbell) "DOORBELL" else if (live) "VISITOR · LISTENING" else "VISITOR",
          color = if (isDoorbell) Color(0xFF9ED9FF) else Color(0xFFFFD27A),
          style = MaterialTheme.typography.labelSmall,
          fontWeight = FontWeight.Bold,
        )
        Text(message.text, color = Color.White, style = MaterialTheme.typography.bodyLarge)
      }
    }
  }
}

@Composable
private fun EventRow(event: DoorbellEvent, onDelete: () -> Unit) {
  val context = LocalContext.current
  Row(verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.weight(1f)) {
      Text(DateFormat.getDateTimeInstance().format(Date(event.startedAtMillis)), style = MaterialTheme.typography.labelMedium)
      Text(event.visitorTranscript.ifBlank { "Visitor detected" }, maxLines = 2, style = MaterialTheme.typography.bodyMedium)
      if (event.assistantTranscript.isNotBlank()) {
        Text(event.assistantTranscript, maxLines = 2, style = MaterialTheme.typography.bodySmall)
      }
      if (event.appearanceDescription.isNotBlank()) Text(event.appearanceDescription, style = MaterialTheme.typography.bodySmall)
      Row {
        event.videoPath?.takeIf { it.isNotBlank() }?.let { path ->
          TextButton(onClick = { openDoorbellMedia(context, path, "video/mp4") }) { Text("Video") }
        }
      }
    }
    TextButton(onClick = onDelete) { Icon(Icons.Default.Delete, contentDescription = "Delete event") }
  }
}

private fun openDoorbellMedia(context: android.content.Context, path: String, mimeType: String) {
  val storedUri = android.net.Uri.parse(path)
  val uri =
    if (storedUri.scheme == "content") {
      storedUri
    } else {
      val file = File(path)
      if (!file.exists()) return
      FileProvider.getUriForFile(context, "${context.packageName}.doorbellfiles", file)
    }
  context.startActivity(
    Intent(Intent.ACTION_VIEW).setDataAndType(uri, mimeType)
      .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
  )
}

private fun sha256(value: String): String =
  MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") { "%02x".format(it) }
