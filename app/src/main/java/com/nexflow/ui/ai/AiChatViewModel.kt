/*
 * Copyright 2026 NexFlow Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.nexflow.ui.ai

import android.content.Context
import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nexflow.ai.AiChatOrchestrator
import com.nexflow.ai.FlowEditMerge
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.data.toDomain
import com.nexflow.data.toFlowJson
import com.nexflow.prefs.AiPrefs
import com.nexflow.prefs.AiProvider
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Serializable so a conversation can be written to the database and read back whole. */
@Serializable
sealed interface ChatMessage {
    val id: String
    val timestamp: Long

    @Serializable
    @SerialName("user")
    data class UserText(
        val text: String,
        /** Attached images, as [com.nexflow.ai.AiImageStore] file names. */
        val images: List<String> = emptyList(),
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: Long = System.currentTimeMillis(),
    ) : ChatMessage

    @Serializable
    @SerialName("assistant")
    data class AssistantText(
        val text: String,
        /** True when the user stopped the turn mid-answer, so the bubble can say it's partial. */
        val stopped: Boolean = false,
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: Long = System.currentTimeMillis(),
    ) : ChatMessage

    @Serializable
    @SerialName("error")
    data class Error(
        val text: String,
        /** The user message this turn was carrying, so the bubble can offer a one-tap retry. */
        val retryText: String = "",
        val retryImages: List<String> = emptyList(),
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: Long = System.currentTimeMillis(),
    ) : ChatMessage

    @Serializable
    @SerialName("flow_preview")
    data class FlowPreview(
        val flow: FlowJson,
        val saved: Boolean = false,
        override val id: String = UUID.randomUUID().toString(),
        override val timestamp: Long = System.currentTimeMillis(),
    ) : ChatMessage
}

data class ChatUiState(
    val messages: List<ChatMessage> = emptyList(),
    val isThinking: Boolean = false,
    val thinkingStep: AiChatOrchestrator.Progress? = null,
    /** The reply currently streaming in, or null when nothing is in flight. */
    val streamingText: String? = null,
    /** Tokens this conversation has spent, shown in the header. */
    val tokensUsed: Int = 0,
    val apiKeyMissing: Boolean = false,
    /** True once this conversation saved a flow — later saves update it instead. */
    val hasSavedFlow: Boolean = false,
    /** Non-null while the conversation is scoped to an existing flow the user opened to edit. */
    val editingFlow: EditingFlowInfo? = null,
    /** The saved flow a proposal is compared against; null for a flow being built from nothing. */
    val baselineFlow: FlowJson? = null,
)

/** A service the assistant can talk to, and the model it would use there. */
data class ServiceChoice(val provider: AiProvider, val model: String?)

/** Where the user's messages are about to go, for the notice before the first one is sent there. */
sealed interface AiDisclosure {
    data object Gemini : AiDisclosure

    /** OpenRouter hands the request on to the provider of the model, which has its own rules. */
    data object OpenRouter : AiDisclosure
    data class Custom(val host: String) : AiDisclosure
}

/** Thin screen adapter over [AiChatSession]; the conversation itself outlives this ViewModel. */
@HiltViewModel
class AiChatViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val session: AiChatSession,
    private val repository: FlowRepository,
    @param:ApplicationContext private val context: Context,
) : ViewModel() {

    private val apiKeyMissing = MutableStateFlow(!AiPrefs.isConfigured(context))

    init {
        // Entered from a flow's "edit with Gemini" button: scope the conversation to that flow.
        val flowId = savedStateHandle.get<String>(ARG_FLOW_ID)?.takeIf { it.isNotBlank() }
        if (flowId != null) {
            session.startFlowEdit(flowId)
        } else {
            // Plain chat entry: bring back whatever was going on before the app was killed.
            session.restoreFreeChat()
        }
    }

    /** Everything about the turn in flight, bundled so [uiState] stays within combine's arity. */
    private data class TurnState(
        val isThinking: Boolean,
        val step: AiChatOrchestrator.Progress?,
        val streamingText: String?,
    )

    private val turnState = combine(
        session.isThinking,
        session.thinkingStep,
        session.streamingText,
    ) { thinking, step, streaming -> TurnState(thinking, step, streaming) }

    val uiState: StateFlow<ChatUiState> = combine(
        session.messages,
        turnState,
        apiKeyMissing,
        session.editingFlow,
        session.baselineFlow,
    ) { messages, turn, keyMissing, editing, baseline ->
        ChatUiState(
            messages = messages,
            isThinking = turn.isThinking,
            thinkingStep = turn.step,
            streamingText = turn.streamingText,
            // Read at emission time like hasSavedFlow: every turn ends with a state change
            // that re-emits, so the count is never stale by more than an in-flight request.
            tokensUsed = session.tokensUsed,
            apiKeyMissing = keyMissing,
            hasSavedFlow = session.savedFlowId != null,
            editingFlow = editing,
            baselineFlow = baseline,
        )
    }.stateIn(viewModelScope, SharingStarted.Eagerly, ChatUiState(apiKeyMissing = apiKeyMissing.value))

    /** Unsent input, preserved across navigation. */
    val draft: StateFlow<String> = session.draft

    /** Images picked for the next message, not sent yet. */
    val pendingImages: StateFlow<List<String>> = session.pendingImages

    private val _navigateToFlow = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val navigateToFlow: SharedFlow<String> = _navigateToFlow.asSharedFlow()

    /** Saved while editing: the chat stays put and offers a way over to the flow. */
    private val _flowSaved = MutableSharedFlow<String>(extraBufferCapacity = 1)
    val flowSaved: SharedFlow<String> = _flowSaved.asSharedFlow()

    private fun activeService(): ServiceChoice =
        AiPrefs.getProvider(context).let { ServiceChoice(it, AiPrefs.getServiceModel(context, it)) }

    private val _service = MutableStateFlow(activeService())

    /** The service and model the next message would go to, for the chat header. */
    val service: StateFlow<ServiceChoice> = _service.asStateFlow()

    /** Called on resume — the user may have just added the key in Settings. */
    fun refreshApiKeyState() {
        apiKeyMissing.value = !AiPrefs.isConfigured(context)
        _service.value = activeService()
    }

    /** Every service that has what it needs to run, to switch between without a trip to Settings. */
    fun serviceChoices(): List<ServiceChoice> = AiProvider.entries
        .filter { AiPrefs.isConfigured(context, it) }
        .map { ServiceChoice(it, AiPrefs.getServiceModel(context, it)) }

    /**
     * Sends the following messages to [provider] instead. The conversation goes along, so the
     * first message there asks for the user's agreement again, as for any service not yet agreed to.
     * Ignored while a reply is on its way (it would arrive from the service that was asked) and
     * for a service that isn't set up.
     */
    fun selectService(provider: AiProvider) {
        if (session.isThinking.value || !AiPrefs.isConfigured(context, provider)) return
        AiPrefs.setProvider(context, provider)
        refreshApiKeyState()
    }

    fun updateDraft(text: String) {
        session.draft.value = text
    }

    /**
     * What the first message to a service has to be told before it is sent. Null when nothing is
     * waiting on the user. The message itself waits in [pendingSend].
     */
    private val _disclosure = MutableStateFlow<AiDisclosure?>(null)
    val disclosure: StateFlow<AiDisclosure?> = _disclosure.asStateFlow()
    private var pendingSend: (() -> Unit)? = null

    /** Runs [send] now, or after the user has accepted where this service sends their data. */
    private fun afterDisclosure(send: () -> Unit) {
        if (AiPrefs.hasSeenDisclosure(context)) {
            send()
            return
        }
        pendingSend = send
        _disclosure.value = when (AiPrefs.getProvider(context)) {
            AiProvider.GEMINI -> AiDisclosure.Gemini
            AiProvider.OPENROUTER -> AiDisclosure.OpenRouter
            // OpenAI, Claude and an own address all say the same thing: who gets it.
            else -> AiDisclosure.Custom(AiPrefs.serviceHost(context))
        }
    }

    fun acceptDisclosure() {
        AiPrefs.markDisclosureSeen(context)
        val send = pendingSend
        pendingSend = null
        _disclosure.value = null
        send?.invoke()
    }

    /** The message stays in the box, unsent. */
    fun declineDisclosure() {
        pendingSend = null
        _disclosure.value = null
    }

    fun sendMessage(text: String) = afterDisclosure { session.send(text) }

    fun attachImages(uris: List<Uri>) = session.attachImages(uris)

    fun removePendingImage(name: String) = session.removePendingImage(name)

    fun imageFile(name: String): File = session.imageFile(name)

    /** Stop the running turn. Nothing half-generated is kept in the model's history. */
    fun stop() = session.stop()

    fun retry(errorMessageId: String) = afterDisclosure { session.retry(errorMessageId) }

    fun newChat() = session.newChat()

    /** Changes whenever a different conversation replaces the one on screen. */
    val conversationId: StateFlow<Int> = session.conversationId

    fun saveFlow(message: ChatMessage.FlowPreview) {
        if (message.saved) return
        val wasEditing = uiState.value.editingFlow != null
        viewModelScope.launch {
            // Revisions from the same conversation keep the first save's id, so "small
            // improvements" update the flow in place instead of piling up near-duplicates.
            val flowId = session.savedFlowId ?: message.flow.id
            // Mirrors the import path: AI-generated flows land disabled; enabling routes
            // through the existing missing-permission wizard.
            // The chat showed placeholders for the flow's secrets; the saved flow gets them back.
            val revision = session.secretMask.restore(message.flow.copy(id = flowId))
            // The proposal only describes what the assistant can see and set. Laid over the stored
            // flow, in one transaction, so the icon, tags, conditions and variables the user set up
            // by hand survive; a flow that isn't stored yet (a first save) is simply inserted.
            val merged = repository.updateExisting(flowId) { current ->
                FlowEditMerge.apply(current.toFlowJson(), revision).toDomain(forceDisabled = true)
            }
            if (!merged) repository.save(revision.toDomain(forceDisabled = true))
            session.markSaved(message.id, flowId)
            if (wasEditing) {
                // Editing is iterative — "change this, look, change that again". Navigating away
                // on every save would throw the user out of the loop they're in. Offer the trip
                // instead of making it.
                _flowSaved.tryEmit(flowId)
            } else {
                // A flow built from nothing is finished business: go look at what was made.
                _navigateToFlow.tryEmit(flowId)
            }
        }
    }

    companion object {
        /** Optional nav argument: the existing flow this chat should edit. */
        const val ARG_FLOW_ID = "flowId"
    }
}
