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

package com.google.ai.edge.gallery.customtasks.doorbell.models

import com.google.ai.edge.gallery.R
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.ModelSelectionConfig
import com.google.ai.edge.gallery.data.ModelSelectionSection
import com.google.ai.edge.gallery.data.ModelSelectionTarget
import com.google.ai.edge.gallery.data.ModelType
import com.google.ai.edge.gallery.data.SpeechLanguageOverlap
import com.google.ai.edge.gallery.services.asr.AsrModelRegistry

private const val MAIN_SECTION = "doorbell_main"
private const val ASR_SECTION = "doorbell_asr"
private const val TTS_SECTION = "doorbell_tts"

private fun supportsLocale(tags: List<String>, requested: String): Boolean =
  tags.isEmpty() || tags.any { tag ->
    val normalized = tag.replace('_', '-')
    when {
      requested.startsWith("en", ignoreCase = true) -> normalized.startsWith("en", ignoreCase = true)
      normalized.startsWith("zh", ignoreCase = true) ->
        normalized.equals("zh", ignoreCase = true) ||
          normalized.contains("Hant", ignoreCase = true) ||
          normalized.contains("TW", ignoreCase = true) ||
          normalized.contains("HK", ignoreCase = true) ||
          normalized.contains("MO", ignoreCase = true)
      else -> false
    }
  }

private fun supportsDoorbellLanguages(tags: List<String>): Boolean =
  supportsLocale(tags, "en-US") && supportsLocale(tags, "zh-TW")

private fun supportsDoorbellAsr(model: Model): Boolean =
  model.modelType == ModelType.ASR &&
    supportsDoorbellLanguages(AsrModelRegistry.supportedLanguages(model))

private fun supportsDoorbellTts(model: Model): Boolean =
  model.modelType == ModelType.TTS && supportsDoorbellLanguages(model.ttsProfile?.languages.orEmpty())

val DOORBELL_MODEL_SELECTION_CONFIG =
  ModelSelectionConfig(
    sections =
      listOf(
        ModelSelectionSection(
          id = MAIN_SECTION,
          titleResId = R.string.model_selection_main_models_title,
          availableCountResId = R.plurals.model_selection_main_models_available,
          selectedCountResId = R.plurals.model_selection_main_models_selected,
          selectedShortCountResId = R.plurals.model_selection_main_models_selected_short,
          emptyMessageResId = R.string.model_selection_no_main_models,
          target = ModelSelectionTarget.MAIN_MODEL,
          modelFilter = { it.supportImage },
        ),
        ModelSelectionSection(
          id = ASR_SECTION,
          titleResId = R.string.model_selection_asr_models_title,
          availableCountResId = R.plurals.model_selection_asr_models_available,
          selectedCountResId = R.plurals.model_selection_asr_models_selected,
          selectedShortCountResId = R.plurals.model_selection_asr_models_selected_short,
          emptyMessageResId = R.string.model_selection_no_asr_models,
          target = ModelSelectionTarget.ASR_MODEL,
          modelFilter = ::supportsDoorbellAsr,
        ),
        ModelSelectionSection(
          id = TTS_SECTION,
          titleResId = R.string.model_selection_tts_models_title,
          availableCountResId = R.plurals.model_selection_tts_models_available,
          selectedCountResId = R.plurals.model_selection_tts_models_selected,
          selectedShortCountResId = R.plurals.model_selection_tts_models_selected_short,
          emptyMessageResId = R.string.model_selection_no_tts_models,
          target = ModelSelectionTarget.TTS_MODEL,
          modelFilter = ::supportsDoorbellTts,
        ),
      ),
    hideSystemSpeechDefaults = true,
    ignoreDeviceMemoryCheck = true,
    speechLanguageOverlap = { asr, tts ->
      SpeechLanguageOverlap(
        listOf("en-US", "zh-TW").filter { tag ->
          supportsLocale(asr, tag) && supportsLocale(tts, tag)
        }
      )
    },
  )
