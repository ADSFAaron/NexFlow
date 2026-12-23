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
import com.nexflow.R
import com.nexflow.ai.AiChatOrchestrator
import com.nexflow.ai.AiImageStore
import com.nexflow.ai.FlowContextFormatter
import com.nexflow.ai.GeminiException
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.flowschema.FlowJson
import com.nexflow.ai.GeminiContent
import com.nexflow.data.store.FlowSecrets
import com.nexflow.data.store.SecretMask
import com.nexflow.data.toFlowJson
import com.nexflow.prefs.AiPrefs
import com.nexflow.prefs.AiProvider
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * App-scoped conversation state. The ViewModel dies with the nav back stack entry, so
 * everything the user would miss after "back and re-enter" lives here instead: messages,
 * the unsent input draft, the in-flight request (own scope — leaving the screen doesn't
 * cancel a running turn), and which flow this conversation already saved.
 */
@Singleton
class AiChatSession @Inject constructor(
    private val orchestrator: AiChatOrchestrator,
    private val flowRepository: FlowRepository,
    private val store: AiConversationStore,
    private val images: AiImageStore,
    @param:ApplicationContext private val context: Context,
    private val flowSecrets: FlowSecrets? = null,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val messages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val draft = MutableStateFlow("")

    /** Images picked for the next message, as [AiImageStore] names. Sent and cleared by [send]. */
    val pendingImages = MutableStateFlow<List<String>>(emptyList())
    val isThinking = MutableStateFlow(false)
    val thinkingStep = MutableStateFlow<AiChatOrchestrator.Progress?>(null)

    /**
     * The reply currently forming, or null when no turn is running. Empty string means the turn
     * has started but the model hasn't said anything yet — that's when the thinking indicator
     * shows instead.
     */
    val streamingText = MutableStateFlow<String?>(null)

    /** The existing flow this conversation is scoped to, or null for a free-form chat. */
    val editingFlow = MutableStateFlow<EditingFlowInfo?>(null)

    /** Flow id already saved from this conversation; later saves update it in place. */
    var savedFlowId: String? = null

    /** Tokens this conversation has spent, straight from the orchestrator's running total. */
    val tokensUsed: Int get() = orchestrator.tokensUsed

    /**
     * The flow as it stands on disk, for diffing against what the model proposes. Updated after
     * a save so the next proposal is compared with what the user actually has now.
     */
    val baselineFlow = MutableStateFlow<FlowJson?>(null)

    /**
     * The secrets hidden from the model in this conversation, fixed when the flow was opened. The
     * save puts the real values back with this same mask: rebuilding it from a flow the user has
     * since changed could restore the wrong value.
     */
    var secretMask: SecretMask = SecretMask.NONE
        private set

    /** Flow id this conversation was opened to edit — guards re-seeding on re-entry. */
    private var editingFlowId: String? = null

    /**
     * Bumped whenever the conversation on screen is swapped for a different one — another flow,
     * the free chat, or a fresh start — so the screen can drop the old transcript outright
     * instead of animating every message of it out over the new one.
     */
    val conversationId = MutableStateFlow(0)

    /** Takes the current conversation off the screen, ahead of loading another in its place. */
    private fun clearConversation() {
        messages.value = emptyList()
        draft.value = ""
        savedFlowId = null
        editingFlow.value = null
        baselineFlow.value = null
        secretMask = SecretMask.NONE
        orchestrator.reset()
        conversationId.value++
    }

    /** The in-flight turn, so the user can stop it. */
    private var turnJob: Job? = null

    /** The free chat is read back from the database once per process, not on every entry. */
    private var freeChatRestored = false

    /**
     * Opens (or resumes) a conversation about an existing flow. Re-entering the same flow keeps
     * the transcript; opening a different one starts over, because the model's history would
     * otherwise still describe the previous flow.
     */
    fun startFlowEdit(flowId: String) {
        if (editingFlowId == flowId || isThinking.value) return
        // Off the screen at once: the flow loads asynchronously, and until it does the previous
        // conversation — another flow's, or the free chat — would sit under this flow's name.
        clearConversation()
        // Claimed before the suspending load so a second entry can't seed the chat twice.
        editingFlowId = flowId
        scope.launch {
            val flow = flowRepository.getById(flowId)
            if (flow == null) {
                editingFlowId = null
                return@launch
            }
            // Revisions land on this flow instead of creating a near-duplicate.
            savedFlowId = flowId
            editingFlow.value = EditingFlowInfo(
                name = flow.name,
                description = flow.description,
                icon = flow.icon,
                iconColor = flow.iconColor,
            )
            draft.value = ""
            // The model never sees a flow's secrets (a store flow's setup answers, or a token in a
            // header or URL); it sees a placeholder it can echo back, and AiChatViewModel puts the
            // real value back when the revision is kept.
            val mask = flowSecrets?.maskFor(flow, includePersonal = AiPrefs.hidesPersonal(context)) ?: SecretMask.NONE
            secretMask = mask
            baselineFlow.value = mask.hide(flow.toFlowJson())

            // A conversation the user left days ago picks up where it stopped. Replaying the
            // intro over an existing transcript would read as the assistant forgetting.
            val stored = store.load(flowId)
            if (stored != null) {
                // Saved before this protection existed, or before the flow gained a secret: the
                // history may still hold the real value.
                orchestrator.restoreHistory(stored.history.map { it.hidden(mask) }, stored.tokensUsed)
                savedFlowId = stored.savedFlowId ?: flowId
                messages.value = stored.messages
                return@launch
            }

            orchestrator.startFlowEditing(mask.hide(FlowContextFormatter.format(flow)))
            messages.value = listOf(
                ChatMessage.AssistantText(context.getString(R.string.ai_editing_flow_intro, flow.name)),
            )
        }
    }

    /**
     * Opens the free-form chat: the AI entry on the Flows tab. Coming from a flow's AI edit,
     * that conversation is put away (it is stored under its flow) and the free chat's own is
     * read back — before, the flow edit simply stayed on screen, and "start over" then reloaded
     * the flow rather than giving a blank chat. A turn still running keeps its conversation.
     */
    fun restoreFreeChat() {
        if (editingFlowId != null) {
            if (isThinking.value) return
            editingFlowId = null
            clearConversation()
            scope.launch { loadFreeChat() }
            return
        }
        restoreFreeChatOnce()
    }

    private suspend fun loadFreeChat() {
        val stored = store.load(null) ?: return
        // Entering a flow edit while this was loading wins — don't stomp on it.
        if (editingFlowId != null || messages.value.isNotEmpty()) return
        orchestrator.restoreHistory(stored.history, stored.tokensUsed)
        savedFlowId = stored.savedFlowId
        messages.value = stored.messages
        conversationId.value++
    }

    /** Restores the free-form chat, once, when the app comes back after being killed. */
    private fun restoreFreeChatOnce() {
        if (freeChatRestored || messages.value.isNotEmpty()) return
        freeChatRestored = true
        scope.launch {
            store.purgeOrphans()
            // Once per process is often enough to sweep away images of chats that are gone.
            store.referencedImages()?.let { stored ->
                images.prune(stored + messages.value.imageNames() + pendingImages.value)
            }
            loadFreeChat()
        }
    }

    /** Writes the conversation as it now stands. Cheap enough to do after every change. */
    private fun persist() {
        val flowId = editingFlowId
        val snapshot = StoredConversation(
            messages = messages.value,
            history = orchestrator.exportHistory(),
            savedFlowId = savedFlowId,
            tokensUsed = orchestrator.tokensUsed,
        )
        scope.launch { store.save(flowId, snapshot) }
    }

    fun send(text: String) {
        val trimmed = text.trim()
        val attached = pendingImages.value
        if ((trimmed.isEmpty() && attached.isEmpty()) || isThinking.value) return
        messages.value += ChatMessage.UserText(trimmed, images = attached)
        draft.value = ""
        pendingImages.value = emptyList()
        runTurn(trimmed, attached)
    }

    /**
     * Copies picked images in for the next message. They're re-encoded on the way (see
     * [AiImageStore]), so the picker's URI grants don't have to outlive this call.
     */
    fun attachImages(uris: List<Uri>) {
        val room = AiImageStore.MAX_PER_MESSAGE - pendingImages.value.size
        if (room <= 0 || uris.isEmpty()) return
        scope.launch {
            val names = uris.take(room).mapNotNull { images.import(it) }
            pendingImages.value = (pendingImages.value + names).take(AiImageStore.MAX_PER_MESSAGE)
        }
    }

    fun removePendingImage(name: String) {
        pendingImages.value -= name
        scope.launch { images.delete(listOf(name)) }
    }

    fun imageFile(name: String): File = images.file(name)

    /**
     * Re-sends what a failed turn was carrying. The user's own message is still sitting in the
     * transcript above the error, so only the error bubble goes — a retry must not read as the
     * user asking the same thing twice.
     */
    fun retry(errorMessageId: String) {
        if (isThinking.value) return
        val error = messages.value.firstOrNull { it.id == errorMessageId } as? ChatMessage.Error ?: return
        if (error.retryText.isBlank() && error.retryImages.isEmpty()) return
        messages.value = messages.value.filterNot { it.id == errorMessageId }
        runTurn(error.retryText, error.retryImages)
    }

    /** The user hit stop mid-turn. [AiChatOrchestrator] rewinds its own history on cancellation. */
    fun stop() {
        turnJob?.cancel()
    }

    private fun runTurn(text: String, imageNames: List<String> = emptyList()) {
        isThinking.value = true
        streamingText.value = ""
        turnJob = scope.launch {
            try {
                // Off the main thread. A turn serialises the whole conversation into a request
                // body, parses every streamed chunk back out, validates proposed flows, and in
                // debug builds logs both bodies in 3 KB slices — none of which belongs on the
                // thread drawing the frames. The state flows it writes are thread-safe.
                val result = withContext(Dispatchers.Default) {
                    orchestrator.sendUserMessage(
                        text,
                        imageNames,
                        onProgress = { thinkingStep.value = it },
                        onDelta = { streamingText.value = it },
                        base = baselineFlow.value,
                    )
                }
                messages.value += when (result) {
                    is AiChatOrchestrator.TurnResult.Assistant ->
                        listOf(ChatMessage.AssistantText(result.text))

                    is AiChatOrchestrator.TurnResult.FlowReady -> buildList {
                        if (result.summaryText.isNotBlank()) add(ChatMessage.AssistantText(result.summaryText))
                        add(ChatMessage.FlowPreview(result.flow))
                    }

                    // The text that failed rides along, so the error bubble can offer a retry
                    // instead of making the user type it again.
                    is AiChatOrchestrator.TurnResult.Failure ->
                        listOf(
                            ChatMessage.Error(
                                result.error.toUserMessage(),
                                retryText = text,
                                retryImages = imageNames,
                            ),
                        )
                }
            } catch (e: CancellationException) {
                // Keep what the model had already said. The user watched it arrive and may
                // have stopped precisely because they had read enough.
                val partial = streamingText.value.orEmpty().trim()
                if (partial.isNotEmpty()) {
                    messages.value += ChatMessage.AssistantText(partial, stopped = true)
                }
                throw e
            } finally {
                // Also runs on cancellation, which is the only way the thinking state clears
                // when the user stops a turn.
                isThinking.value = false
                thinkingStep.value = null
                streamingText.value = null
                // Written at the end of every turn, however it ended: this is the point where
                // the transcript and the model history are consistent with each other again.
                persist()
            }
        }
    }

    fun markSaved(messageId: String, flowId: String) {
        savedFlowId = flowId
        messages.value = messages.value.map {
            if (it.id == messageId && it is ChatMessage.FlowPreview) it.copy(saved = true) else it
        }
        // What's on disk just changed, so the next proposal must be diffed against this one.
        (messages.value.firstOrNull { it.id == messageId } as? ChatMessage.FlowPreview)
            ?.let { baselineFlow.value = it.flow }
        persist()
    }

    /**
     * Start over: clears the transcript, the draft, and the model-side history.
     *
     * A conversation about a flow starts over *about that same flow* — the header says which
     * flow the user is editing, so silently turning it into a free-form chat would make the
     * button a trapdoor out of the thing they came here to change.
     */
    fun newChat() {
        if (isThinking.value) return
        val flowId = editingFlowId
        conversationId.value++
        messages.value = emptyList()
        draft.value = ""
        // The transcript's own images go with the next prune; these were never in one.
        val unsent = pendingImages.value
        pendingImages.value = emptyList()
        scope.launch { images.delete(unsent) }
        savedFlowId = null
        editingFlowId = null
        orchestrator.reset()
        if (flowId != null) {
            // Clearing and re-seeding must be ordered: startFlowEdit reads the stored
            // conversation, and if that read won the race it would restore the very transcript
            // the user just asked to throw away.
            scope.launch {
                store.clear(flowId)
                startFlowEdit(flowId)
            }
        } else {
            // "Start over" has to reach the database too, or the old transcript comes back
            // the next time the app is opened.
            scope.launch { store.clear(null) }
            editingFlow.value = null
            baselineFlow.value = null
        }
    }

    private fun GeminiException.toUserMessage(): String = when (this) {
        is GeminiException.InvalidKey -> context.getString(R.string.ai_error_invalid_key)
        is GeminiException.RateLimited -> when {
            // Google's "this model is not in your plan" advice is about Google; the other
            // services mean "out of credit" by the same signal.
            noQuota && AiPrefs.getProvider(context) == AiProvider.GEMINI ->
                context.getString(R.string.ai_error_quota_not_in_tier)
            noQuota -> context.getString(R.string.ai_error_out_of_credit)
            daily -> context.getString(R.string.ai_error_quota_daily, dailyQuotaResetTime())
            else -> context.getString(R.string.ai_error_rate_limited)
        }
        is GeminiException.Unavailable -> context.getString(R.string.ai_error_unavailable)
        is GeminiException.ModelNotFound -> context.getString(R.string.ai_error_model_not_found)
        is GeminiException.NeedsResponsesApi -> context.getString(R.string.ai_error_needs_responses)
        is GeminiException.Refused -> context.getString(R.string.ai_error_refused)
        is GeminiException.Network -> context.getString(R.string.ai_error_network)
        is GeminiException.Unknown -> context.getString(R.string.ai_error_generic, message ?: "")
    }
}

/** What the chat header shows about the flow being edited — the flow's own identity. */
private fun List<ChatMessage>.imageNames(): Set<String> =
    flatMap { (it as? ChatMessage.UserText)?.images.orEmpty() }.toSet()

/**
 * When the daily quota comes back, in the user's own clock: Google resets it at midnight
 * Pacific time, which is the middle of the afternoon in Taiwan and means nothing to anyone
 * as "midnight PT".
 */
private fun dailyQuotaResetTime(): String {
    val pacific = ZoneId.of("America/Los_Angeles")
    val reset = ZonedDateTime.now(pacific).toLocalDate().plusDays(1).atStartOfDay(pacific)
    return reset.withZoneSameInstant(ZoneId.systemDefault()).toLocalTime()
        .format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
}

/** This turn of the conversation with every secret in its text and tool calls replaced. */
internal fun GeminiContent.hidden(mask: SecretMask): GeminiContent = if (mask.isEmpty) this else copy(
    parts = parts.map { part ->
        part.copy(
            text = part.text?.let(mask::hide),
            functionCall = part.functionCall?.let { it.copy(args = mask.hide(it.args) as JsonObject) },
            functionResponse = part.functionResponse?.let { it.copy(response = mask.hide(it.response) as JsonObject) },
        )
    },
)

data class EditingFlowInfo(
    val name: String,
    val description: String,
    val icon: String?,
    val iconColor: String?,
)
