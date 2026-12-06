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
import androidx.camera.video.ExperimentalVideo
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.video.Recorder
import androidx.core.content.ContextCompat
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Controls a video use case already bound by [LiveCameraView]. Recordings contain video only. */
@OptIn(ExperimentalVideo::class)
class LiveVideoCaptureController internal constructor(
  private val context: Context,
  private val capture: VideoCapture<Recorder>,
) {
  private val mutex = Mutex()
  private var recording: Recording? = null
  private var finalized: CompletableDeferred<File?>? = null

  suspend fun start(file: File): Boolean = mutex.withLock {
    if (recording != null) return@withLock false
    file.parentFile?.mkdirs()
    val result = CompletableDeferred<File?>()
    finalized = result
    recording =
      capture.output
        .prepareRecording(context, FileOutputOptions.Builder(file).build())
        .start(ContextCompat.getMainExecutor(context)) { event ->
          if (event is VideoRecordEvent.Finalize) {
            result.complete(if (event.hasError()) null else file)
            recording = null
          }
        }
    true
  }

  suspend fun stop(): File? {
    val (active, result) = mutex.withLock { recording to finalized }
    if (active == null || result == null) return null
    active.stop()
    return result.await()
  }
}
