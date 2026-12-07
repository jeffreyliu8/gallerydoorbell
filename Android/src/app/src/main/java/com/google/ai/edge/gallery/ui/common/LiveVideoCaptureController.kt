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
import android.content.ContentValues
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.video.Recorder
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Records video through MediaStore for shared-library visibility after a clip is finalized. */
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
  private var finalized: CompletableDeferred<Uri?>? = null
  private val _recordingState = MutableStateFlow(LiveVideoRecordingState.IDLE)
  val recordingState: StateFlow<LiveVideoRecordingState> = _recordingState.asStateFlow()

  suspend fun start(displayName: String): Boolean = mutex.withLock {
    if (recording != null) return@withLock false
    _recordingState.value = LiveVideoRecordingState.STARTING
    val result = CompletableDeferred<Uri?>()
    finalized = result
    try {
      val contentValues =
        ContentValues().apply {
          put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
          put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
          put(
            MediaStore.MediaColumns.RELATIVE_PATH,
            "${Environment.DIRECTORY_MOVIES}/Doorbell",
          )
          put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
      val outputOptions =
        MediaStoreOutputOptions.Builder(
            context.contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
          )
          .setContentValues(contentValues)
          .build()
      recording =
        capture.output
          .prepareRecording(context, outputOptions)
          .withAudioEnabled()
          .start(ContextCompat.getMainExecutor(context)) { event ->
            when (event) {
              is VideoRecordEvent.Start -> _recordingState.value = LiveVideoRecordingState.RECORDING
              is VideoRecordEvent.Finalize -> {
                val outputUri = event.outputResults.outputUri.takeUnless { it == Uri.EMPTY }
                val savedUri =
                  if (event.hasError() || outputUri == null) {
                    null
                  } else {
                    val published =
                      runCatching {
                        context.contentResolver.update(
                          outputUri,
                          ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) },
                          null,
                          null,
                        ) > 0
                      }.getOrDefault(false)
                    if (published) outputUri else null
                  }
                if (savedUri == null && outputUri != null) {
                  runCatching { context.contentResolver.delete(outputUri, null, null) }
                }
                _recordingState.value =
                  if (savedUri == null) LiveVideoRecordingState.FAILED
                  else LiveVideoRecordingState.SAVED
                result.complete(savedUri)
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

  suspend fun stop(): Uri? {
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
