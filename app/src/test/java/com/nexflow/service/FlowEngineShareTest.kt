package com.nexflow.service

import android.util.Log
import com.nexflow.core.automation.executor.ActionExecutor
import com.nexflow.core.automation.executor.ActionResult
import com.nexflow.core.automation.model.Action
import com.nexflow.core.automation.model.ActionType
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import com.nexflow.core.automation.repository.FlowRepository
import com.nexflow.core.automation.repository.GlobalVariableRepository
import com.nexflow.image.FlowImages
import com.nexflow.nfc.NfcBackgroundDispatch
import com.nexflow.trigger.TimeTriggerScheduler
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import io.mockk.verify
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** What `{{trigger.x}}` holds when a flow that takes a share is run. */
class FlowEngineShareTest {

    private var seen: String? = null
    private val images = mockk<FlowImages>(relaxed = true)

    private val recorder = object : ActionExecutor {
        override val supportedType = ActionType.TOAST
        override suspend fun execute(action: Action, variables: MutableMap<String, String>): ActionResult {
            seen = action.config["message"]
            return ActionResult.Success
        }
    }

    @BeforeEach
    fun mockLog() {
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
    }

    @AfterEach
    fun unmockLog() = unmockkStatic(Log::class)

    private fun run(supplied: Map<String, String>): String? {
        val flow = Flow(
            id = "f1", schemaVersion = 2, name = "t", description = "", author = null, tags = emptyList(),
            enabled = true, createdAt = 0L, updatedAt = 0L,
            triggers = listOf(Trigger("t1", TriggerType.SHARE, emptyMap())), triggerLogic = TriggerLogic.ANY,
            conditions = emptyList(),
            actions = listOf(
                Action("a0", ActionType.TOAST, mapOf("message" to "{{trigger.type}}|{{trigger.text}}|{{trigger.url}}"), 0, true),
            ),
            variables = emptyList(),
        )
        val repository = mockk<FlowRepository>(relaxed = true)
        coEvery { repository.getById("f1") } returns flow
        val prefs = mockk<android.content.SharedPreferences> { every { getBoolean(any(), any()) } returns false }
        val context = mockk<android.content.Context> { every { getSharedPreferences(any(), any()) } returns prefs }
        val engine = FlowEngine(
            repository = repository,
            globalVariableRepository = mockk<GlobalVariableRepository>(relaxed = true),
            triggerHandlerSet = emptySet(),
            actionExecutorSet = setOf(recorder),
            conditionEvaluatorSet = emptySet(),
            timeTriggerScheduler = mockk<TimeTriggerScheduler>(relaxed = true),
            nfcBackgroundDispatch = mockk<NfcBackgroundDispatch>(relaxed = true),
            context = context,
            flowImages = images,
        )
        runBlocking { engine.runNow("f1", supplied) }
        return seen
    }

    @Test
    fun `shared values reach the actions`() {
        assertEquals(
            "SHARE|hi|https://a.example",
            run(mapOf("type" to "SHARE", "text" to "hi", "url" to "https://a.example")),
        )
    }

    @Test
    fun `the run's pictures are released when it ends`() {
        run(mapOf("type" to "SHARE", "image" to "/x/in-1"))

        verify { images.release(any(), "/x/in-1") }
    }

    @Test
    fun `run from a shortcut or widget, they are empty rather than left as placeholders`() {
        assertEquals("MANUAL||", run(emptyMap()))
    }
}
