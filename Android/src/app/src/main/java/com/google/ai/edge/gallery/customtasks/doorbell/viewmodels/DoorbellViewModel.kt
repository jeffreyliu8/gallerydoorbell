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

package com.google.ai.edge.gallery.customtasks.doorbell.viewmodels

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.ai.edge.gallery.customtasks.doorbell.data.DoorbellEvent
import com.google.ai.edge.gallery.customtasks.doorbell.data.DoorbellEventDao
import com.google.ai.edge.gallery.customtasks.doorbell.DOORBELL_SYSTEM_PROMPT
import com.google.ai.edge.gallery.customtasks.xrlanguageteacher.services.PcmAudioStreamPlayer
import com.google.ai.edge.gallery.data.Model
import com.google.ai.edge.gallery.data.BuiltInTaskId
import com.google.ai.edge.gallery.data.SystemPromptRepository
import com.google.ai.edge.gallery.services.asr.AsrServiceProvider
import com.google.ai.edge.gallery.services.asr.AsrSettingsRepository
import com.google.ai.edge.gallery.services.asr.AsrSessionSettings
import com.google.ai.edge.gallery.services.tts.TtsConfig
import com.google.ai.edge.gallery.services.tts.TtsOutput
import com.google.ai.edge.gallery.services.tts.TtsServiceProvider
import com.google.ai.edge.gallery.services.tts.TtsSettingsRepository
import com.google.ai.edge.gallery.ui.llmchat.LlmModelInstance
import com.google.ai.edge.gallery.common.ImageUtils
import com.google.ai.edge.gallery.runtime.runtimeHelper
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "AGDoorbellVM"

data class DoorbellUiState(
  val language: DoorbellLanguage = DoorbellLanguage.ENGLISH,
  val systemPrompt: String = DOORBELL_SYSTEM_PROMPT,
  val activeEventId: String? = null,
  val conversation: List<DoorbellChatMessage> = emptyList(),
  val asrState: DoorbellAsrState = DoorbellAsrState.STOPPED,
  val visitorCaption: String = "",
  val assistantCaption: String = "",
  val isListening: Boolean = false,
  val isThinking: Boolean = false,
  val isSpeaking: Boolean = false,
  val error: String? = null,
)

enum class DoorbellSpeaker {
  VISITOR,
  DOORBELL,
}

enum class DoorbellAsrState {
  STARTING,
  LISTENING,
  PAUSED,
  STOPPED,
  ERROR,
}

data class DoorbellChatMessage(
  val id: String = UUID.randomUUID().toString(),
  val speaker: DoorbellSpeaker,
  val text: String,
)

enum class DoorbellLanguage(
  val tag: String,
  val asrLanguageTag: String,
  val displayName: String,
) {
  ENGLISH("en-US", "en-US", "English"),
  TRADITIONAL_CHINESE("zh-TW", "cmn-Hant-TW", "繁體中文");

  companion object {
    const val PREFERENCES_NAME = "doorbell_preferences"
    const val LANGUAGE_PREFERENCE_KEY = "language"

    fun fromTag(tag: String?): DoorbellLanguage =
      entries.firstOrNull { it.tag == tag } ?: ENGLISH
  }
}

@HiltViewModel
class DoorbellViewModel
@Inject
constructor(
  @ApplicationContext private val context: Context,
  private val eventDao: DoorbellEventDao,
  private val asrServiceProvider: AsrServiceProvider,
  private val asrSettingsRepository: AsrSettingsRepository,
  private val ttsServiceProvider: TtsServiceProvider,
  private val ttsSettingsRepository: TtsSettingsRepository,
  private val pcmPlayer: PcmAudioStreamPlayer,
  private val systemPromptRepository: SystemPromptRepository,
) : ViewModel() {
  private val _uiState = MutableStateFlow(DoorbellUiState())
  val uiState = _uiState.asStateFlow()
  val events = eventDao.observeAll()
  private var listenerJob: Job? = null
  private var silenceJob: Job? = null
  private var currentModel: Model? = null
  private var latestFrame: Bitmap? = null
  private var activeEvent: DoorbellEvent? = null
  private var lastVisitorWords = ""
  private var lastAssistantWords = ""
  private var pendingVisitorTranscript: String? = null
  private var isMainModelReady = false
  private var language =
    DoorbellLanguage.fromTag(
      context.getSharedPreferences(DoorbellLanguage.PREFERENCES_NAME, Context.MODE_PRIVATE)
        .getString(DoorbellLanguage.LANGUAGE_PREFERENCE_KEY, null)
    )

  init {
    _uiState.value = _uiState.value.copy(language = language)
    viewModelScope.launch {
      val savedPrompt =
        systemPromptRepository.getCustomSystemPrompt(BuiltInTaskId.LLM_DOORBELL).first()
      if (savedPrompt != null) {
        _uiState.value = _uiState.value.copy(systemPrompt = savedPrompt)
      }
    }
  }

  fun updateSystemPrompt(prompt: String) {
    _uiState.value = _uiState.value.copy(systemPrompt = prompt)
    viewModelScope.launch {
      systemPromptRepository.updateSystemPrompt(BuiltInTaskId.LLM_DOORBELL, prompt)
    }
  }

  fun setLanguage(language: DoorbellLanguage) {
    this.language = language
    context.getSharedPreferences(DoorbellLanguage.PREFERENCES_NAME, Context.MODE_PRIVATE)
      .edit().putString(DoorbellLanguage.LANGUAGE_PREFERENCE_KEY, language.tag).apply()
    _uiState.value = _uiState.value.copy(language = language)
  }

  fun setLatestFrame(bitmap: Bitmap?) {
    latestFrame = bitmap
  }

  fun startListening(model: Model) {
    currentModel = model
    if (listenerJob?.isActive == true) return
    listenerJob = viewModelScope.launch { listenLoop() }
  }

  fun onMainModelReady() {
    isMainModelReady = true
    val pending = pendingVisitorTranscript ?: return
    pendingVisitorTranscript = null
    viewModelScope.launch { onVisitorUtterance(pending) }
  }

  fun onPersonDetected() {
    if (activeEvent != null) return
    viewModelScope.launch {
      val now = System.currentTimeMillis()
      val event =
        DoorbellEvent(
          id = UUID.randomUUID().toString(),
          startedAtMillis = now,
          languageTag = language.tag,
        )
      activeEvent = event
      lastVisitorWords = ""
      lastAssistantWords = ""
      eventDao.insert(event)
      _uiState.value =
        _uiState.value.copy(
          activeEventId = event.id,
          conversation = emptyList(),
          visitorCaption = "",
          assistantCaption = "",
          error = null,
          isListening = false,
          isThinking = true,
          isSpeaking = false,
        )
      asrServiceProvider.stopAll()
      try {
        currentModel?.runtimeHelper?.resetConversation(
          model = currentModel!!,
          supportImage = true,
          supportAudio = false,
          systemInstruction = Contents.of(_uiState.value.systemPrompt),
        )
      } catch (error: Exception) {
        Log.e(TAG, "Could not start a fresh visitor conversation", error)
        _uiState.value =
          _uiState.value.copy(isThinking = false, error = error.message ?: "Could not start visitor session")
        return@launch
      }
      val appearance = describeAppearance(latestFrame)
      if (appearance.isNotBlank()) {
        val updated = event.copy(appearanceDescription = appearance)
        activeEvent = updated
        eventDao.update(updated)
      }
      answerVisitor(
        "A visitor has just arrived. Greet them warmly, ask what they are looking for, and ask " +
          "whether they would like to speak with the master. If appropriate, mention this visible " +
          "clothing description: ${appearance.ifBlank { "not available" }}. The local time is " +
          java.time.ZonedDateTime.now().toString() + ".",
        latestFrame,
      )
    }
  }

  fun onVideoFinalized(videoPath: String?) {
    val event = activeEvent ?: return
    viewModelScope.launch {
      eventDao.update(
        event.copy(
          endedAtMillis = System.currentTimeMillis(),
          videoPath = videoPath?.takeIf { it.isNotBlank() } ?: event.videoPath,
        )
      )
      activeEvent = null
      _uiState.value = _uiState.value.copy(activeEventId = null)
    }
  }

  fun updateVideoPath(videoPath: String) {
    val event = activeEvent ?: return
    activeEvent = event.copy(videoPath = videoPath)
    viewModelScope.launch { eventDao.update(activeEvent!!) }
  }

  fun setVisitorAppearance(description: String) {
    val event = activeEvent ?: return
    activeEvent = event.copy(appearanceDescription = description)
    viewModelScope.launch { eventDao.update(activeEvent!!) }
  }

  fun deleteEvent(event: DoorbellEvent) {
    viewModelScope.launch {
      withContext(Dispatchers.IO) {
        listOfNotNull(event.photoPath, event.videoPath).forEach(::deleteStoredMedia)
      }
      eventDao.delete(event)
    }
  }

  private fun deleteStoredMedia(path: String) {
    val uri = Uri.parse(path)
    if (uri.scheme == "content") {
      runCatching { context.contentResolver.delete(uri, null, null) }
    } else {
      File(path).delete()
    }
  }

  fun stop() {
    listenerJob?.cancel()
    listenerJob = null
    silenceJob?.cancel()
    _uiState.value = _uiState.value.copy(isListening = false, asrState = DoorbellAsrState.STOPPED)
    val event = activeEvent
    if (event != null) {
      viewModelScope.launch {
        eventDao.update(event.copy(endedAtMillis = System.currentTimeMillis()))
        activeEvent = null
      }
    }
  }

  private suspend fun listenLoop() {
    _uiState.value = _uiState.value.copy(isListening = false, asrState = DoorbellAsrState.STARTING, error = null)
    try {
      while (true) {
        if (_uiState.value.isThinking || _uiState.value.isSpeaking) {
          _uiState.value = _uiState.value.copy(isListening = false, asrState = DoorbellAsrState.PAUSED)
          kotlinx.coroutines.delay(200L)
          continue
        }
        try {
          _uiState.value = _uiState.value.copy(isListening = false, asrState = DoorbellAsrState.STARTING, error = null)
          val settings =
            AsrSessionSettings(
              modelId = asrSettingsRepository.selectedModelId.value,
              languageCode = language.asrLanguageTag,
              showInterimResults = true,
            )
          val service = asrServiceProvider.prepareActiveService(settings)
          _uiState.value = _uiState.value.copy(isListening = true, asrState = DoorbellAsrState.LISTENING, error = null)
          val transcript = captureUtterance(service, settings)
          if (transcript.isNotBlank()) {
            onVisitorUtterance(transcript)
          } else {
            _uiState.value = _uiState.value.copy(isListening = false, asrState = DoorbellAsrState.PAUSED)
          }
        } catch (cancelled: CancellationException) {
          throw cancelled
        } catch (error: Exception) {
          Log.w(TAG, "Doorbell speech recognition failed", error)
          _uiState.value = _uiState.value.copy(
            isListening = false,
            asrState = DoorbellAsrState.ERROR,
            error = error.message ?: "Speech recognition failed",
          )
          kotlinx.coroutines.delay(1_000L)
        }
      }
    } finally {
      _uiState.value = _uiState.value.copy(isListening = false, asrState = DoorbellAsrState.STOPPED)
    }
  }

  private suspend fun captureUtterance(
    service: com.google.ai.edge.gallery.services.asr.AsrService,
    settings: AsrSessionSettings,
  ): String = coroutineScope {
    val updates = Channel<String>(Channel.CONFLATED)
    var transcript = ""
    val recording =
      launch { service.startRecording(settings.recordingOptions()).collect { updates.trySend(it) } }
    try {
      while (recording.isActive) {
        val update = withTimeoutOrNull(if (transcript.isBlank()) 12_000L else 1_700L) {
          updates.receive()
        }
        if (update == null) {
          service.stopRecording()
          break
        }
        if (update != transcript) {
          transcript = update
          _uiState.value = _uiState.value.copy(visitorCaption = transcript, isListening = true)
          if (transcript.isNotBlank()) markConversationActive()
        }
      }
      recording.join()
      updates.tryReceive().getOrNull()?.let { transcript = it }
      transcript
    } finally {
      if (recording.isActive) service.cancelRecording()
      recording.cancelAndJoin()
      updates.close()
    }
  }

  private suspend fun onVisitorUtterance(transcript: String) {
    _uiState.value =
      _uiState.value.copy(
        isListening = false,
        asrState = DoorbellAsrState.PAUSED,
        visitorCaption = "",
      )
    if (!isMainModelReady || currentModel?.instance !is LlmModelInstance) {
      pendingVisitorTranscript = transcript
      return
    }
    markConversationActive()
    _uiState.value =
      _uiState.value.copy(
        // The final transcript now lives in the conversation list. Clear the interim caption so
        // it cannot reappear as a second visitor bubble after the assistant reply is appended.
        visitorCaption = "",
        conversation =
          _uiState.value.conversation +
            DoorbellChatMessage(speaker = DoorbellSpeaker.VISITOR, text = transcript),
      )
    val event = activeEvent
    if (event != null) {
      val combined = listOf(lastVisitorWords, transcript).filter { it.isNotBlank() }.joinToString("\n")
      lastVisitorWords = combined
      val updated = event.copy(visitorTranscript = combined)
      activeEvent = updated
      eventDao.update(updated)
    }
    answerVisitor(transcript, latestFrame)
  }

  private suspend fun answerVisitor(prompt: String, frame: Bitmap?) {
    val model = currentModel ?: run {
      _uiState.value = _uiState.value.copy(isThinking = false)
      return
    }
    val instance = model.instance as? LlmModelInstance ?: run {
      _uiState.value = _uiState.value.copy(isThinking = false)
      return
    }
    _uiState.value = _uiState.value.copy(isThinking = true, error = null)
    asrServiceProvider.stopAll()
    try {
      val contents = buildList {
        if (frame != null) add(Content.ImageBytes(ImageUtils.encodeTga(frame)))
        add(Content.Text("Visitor says: $prompt. Reply in ${language.displayName}. Keep it brief and welcoming."))
      }
      val reply = instance.requireConversation().sendMessage(Contents.of(contents)).toString().trim()
      _uiState.value =
        _uiState.value.copy(
          assistantCaption = reply,
          conversation =
            _uiState.value.conversation +
              DoorbellChatMessage(speaker = DoorbellSpeaker.DOORBELL, text = reply),
          isThinking = false,
          isSpeaking = true,
        )
      val event = activeEvent
      if (event != null) {
        val combined = listOf(lastAssistantWords, reply).filter { it.isNotBlank() }.joinToString("\n")
        lastAssistantWords = combined
        val updated = event.copy(assistantTranscript = combined)
        activeEvent = updated
        eventDao.update(updated)
      }
      speak(reply)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (error: Exception) {
      Log.e(TAG, "Doorbell model turn failed", error)
      _uiState.value = _uiState.value.copy(isThinking = false, isSpeaking = false, error = error.message)
    } finally {
      _uiState.value = _uiState.value.copy(isThinking = false, isSpeaking = false)
    }
  }

  private suspend fun describeAppearance(frame: Bitmap?): String {
    val instance = currentModel?.instance as? LlmModelInstance ?: return ""
    if (frame == null) return ""
    return try {
      val result =
        instance.requireConversation().sendMessage(
          Contents.of(
            listOf(
              Content.ImageBytes(ImageUtils.encodeTga(frame)),
              Content.Text(
                "Describe only the visitor's visible clothing in one short neutral phrase. " +
                  "Do not guess identity, age, gender, ethnicity, or intent."
              ),
            )
          )
        )
      result.toString().trim().take(160)
    } catch (error: Exception) {
      Log.w(TAG, "Could not summarize visitor clothing", error)
      ""
    }
  }

  private suspend fun speak(text: String) {
    val modelId = ttsSettingsRepository.selectedTtsModelID.value
    val config =
      TtsConfig(
        modelId = modelId,
        languageCode = language.tag,
      )
    val service = ttsServiceProvider.prepareService(config)
    when (val output = service.synthesize(text, config)) {
      is TtsOutput.AudioStream -> pcmPlayer.playStream(output.flow)
      is TtsOutput.DirectPlayback -> output.statusFlow.collect {}
    }
  }

  private fun markConversationActive() {
    silenceJob?.cancel()
  }

  override fun onCleared() {
    listenerJob?.cancel()
    viewModelScope.launch { pcmPlayer.release() }
    super.onCleared()
  }
}
