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

import android.content.Context
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Doorbell
import androidx.compose.runtime.Composable
import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.customtasks.common.CustomTask
import com.google.ai.edge.gallery.customtasks.common.CustomTaskData
import com.google.ai.edge.gallery.customtasks.doorbell.models.DOORBELL_MODEL_SELECTION_CONFIG
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.Category
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.Task
import com.google.ai.edge.gallery.ui.llmchat.LlmChatModelHelper
import com.google.ai.edge.litertlm.Contents
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope

internal const val DOORBELL_SYSTEM_PROMPT =
  "You are a friendly front-desk receptionist. Greet visitors warmly, answer in English or " +
    "Traditional Chinese, ask what they are looking for, and ask whether they would like " +
    "to speak with the master. Use the supplied camera image to describe visible clothing " +
    "when useful. Never guess identity, age, gender, ethnicity, or intent. Never claim to " +
    "have placed a call; calling will be added later."

class DoorbellTask @Inject constructor(@ApplicationContext private val context: Context) : CustomTask {
  override val task =
    Task(
      id = BuiltInTaskId.LLM_DOORBELL,
      label = context.getString(R.string.doorbell_task_title),
      description = context.getString(R.string.doorbell_task_description),
      shortDescription = context.getString(R.string.doorbell_task_short_description),
      category = Category.LLM,
      icon = Icons.Outlined.Doorbell,
      models = mutableListOf(),
      modelNames =
        listOf(
          "Gemma 4 E2B (Gemini Nano via AICore)",
          "Gemma 4 E4B (Gemini Nano via AICore)",
          "Gemma-4-E2B-it TPU",
          "Gemma-4-E2B-it",
          "Gemma-4-E4B-it",
        ),
      supportImage = true,
    )

  override val modelSelectionConfig = DOORBELL_MODEL_SELECTION_CONFIG

  override fun initializeModelFn(
    context: Context,
    coroutineScope: CoroutineScope,
    model: Model,
    systemInstruction: Contents?,
    onDone: (String) -> Unit,
  ) {
    LlmChatModelHelper.initialize(
      context = context,
      model = model,
      taskId = task.id,
      supportImage = true,
      supportAudio = false,
      onDone = onDone,
      systemInstruction = Contents.of(DOORBELL_SYSTEM_PROMPT),
    )
  }

  override fun cleanUpModelFn(
    context: Context,
    coroutineScope: CoroutineScope,
    model: Model,
    onDone: () -> Unit,
  ) = LlmChatModelHelper.cleanUp(model, onDone)

  @Composable
  override fun MainScreen(data: Any) {
    DoorbellScreen(data as CustomTaskData)
  }
}
