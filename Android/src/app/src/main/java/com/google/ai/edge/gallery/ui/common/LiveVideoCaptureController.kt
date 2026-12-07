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

package com.google.ai.edge.gallery.ui.common

import android.content.Context
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.video.Recorder
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Controls a video use case already bound by [LiveCameraView]. Recordings contain video only. */
enum class LiveVideoRecordingState {
  IDLE,
  STARTING,
  RECORDING,
  STOPPING,
  SAVED,
  FAILED,
}

class LiveVideoCaptureController internal constructor(
  private val context: Context,
  private val capture: VideoCapture<Recorder>,
) {
  private val mutex = Mutex()
  private var recording: Recording? = null
  private var finalized: CompletableDeferred<File?>? = null
  private val _recordingState = MutableStateFlow(LiveVideoRecordingState.IDLE)
  val recordingState: StateFlow<LiveVideoRecordingState> = _recordingState.asStateFlow()

  suspend fun start(file: File): Boolean = mutex.withLock {
    if (recording != null) return@withLock false
    file.parentFile?.mkdirs()
    _recordingState.value = LiveVideoRecordingState.STARTING
    val result = CompletableDeferred<File?>()
    finalized = result
    try {
      recording =
        capture.output
          .prepareRecording(context, FileOutputOptions.Builder(file).build())
          .start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
              is VideoRecordEvent.Start -> _recordingState.value = LiveVideoRecordingState.RECORDING
              is VideoRecordEvent.Finalize -> {
                val savedFile = if (event.hasError()) null else file
                _recordingState.value =
                  if (savedFile == null) LiveVideoRecordingState.FAILED
                  else LiveVideoRecordingState.SAVED
                result.complete(savedFile)
                recording = null
              }
            }
          }
      true
    } catch (error: Exception) {
      recording = null
      _recordingState.value = LiveVideoRecordingState.FAILED
      throw error
    }
  }

  suspend fun stop(): File? {
    val (active, result) = mutex.withLock { recording to finalized }
    if (active == null || result == null) return null
    _recordingState.value = LiveVideoRecordingState.STOPPING
    return try {
      active.stop()
      result.await()
    } catch (error: Exception) {
      _recordingState.value = LiveVideoRecordingState.FAILED
      throw error
    }
  }
}
