package com.nexflow.share

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nexflow.core.automation.model.Flow
import com.nexflow.core.automation.model.Trigger
import com.nexflow.core.automation.model.TriggerLogic
import com.nexflow.core.automation.model.TriggerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith

/** Who sees NexFlow in the share sheet, and what another app can reach. */
@RunWith(AndroidJUnit4::class)
class ShareDispatchTest {

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val dispatch = ShareDispatch(context)
    private val alias = ComponentName(context, "com.nexflow.share.ShareTargetAlias")

    private fun state(): Int = context.packageManager.getComponentEnabledSetting(alias)

    private fun flow(enabled: Boolean, type: TriggerType, accept: String? = null) = Flow(
        id = "f-${type.name}-$enabled",
        schemaVersion = 2,
        name = "test",
        description = "",
        author = null,
        tags = emptyList(),
        enabled = enabled,
        createdAt = 0L,
        updatedAt = 0L,
        triggers = listOf(Trigger(id = "t1", type = type, config = accept?.let { mapOf("accept" to it) }.orEmpty())),
        triggerLogic = TriggerLogic.ANY,
        conditions = emptyList(),
        actions = emptyList(),
        variables = emptyList(),
    )

    @Test
    fun `the only way in from outside is the alias, shipped disabled`() {
        val info = context.packageManager.getActivityInfo(alias, PackageManager.MATCH_DISABLED_COMPONENTS)
        assertEquals("com.nexflow.share.ShareReceiveActivity", info.targetActivity)
        assertFalse(info.enabled)

        val target = context.packageManager.getActivityInfo(
            ComponentName(context, ShareReceiveActivity::class.java),
            0,
        )
        assertFalse("another app must not open the activity past the alias", target.exported)
    }

    @Test
    fun `an enabled share flow puts NexFlow in the share sheet, and removing it takes it out`() {
        dispatch.sync(listOf(flow(enabled = true, type = TriggerType.SHARE)))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state())

        val share = Intent(Intent.ACTION_SEND).setType("text/plain").setPackage(context.packageName)
        assertEquals(
            listOf("com.nexflow.share.ShareTargetAlias"),
            context.packageManager.queryIntentActivities(share, PackageManager.MATCH_DEFAULT_ONLY)
                .map { it.activityInfo.name },
        )

        dispatch.sync(emptyList())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state())
    }

    @Test
    fun `text and pictures are offered separately`() {
        val imageAlias = ComponentName(context, "com.nexflow.share.ShareImageTargetAlias")
        fun imageState() = context.packageManager.getComponentEnabledSetting(imageAlias)

        dispatch.sync(listOf(flow(enabled = true, type = TriggerType.SHARE, accept = "IMAGE")))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, imageState())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state())
        val share = Intent(Intent.ACTION_SEND).setType("image/jpeg").setPackage(context.packageName)
        assertEquals(
            listOf("com.nexflow.share.ShareImageTargetAlias"),
            context.packageManager.queryIntentActivities(share, PackageManager.MATCH_DEFAULT_ONLY)
                .map { it.activityInfo.name },
        )

        dispatch.sync(listOf(flow(enabled = true, type = TriggerType.SHARE)))
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, imageState())
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_ENABLED, state())
    }

    @Test
    fun `a disabled share flow, or a flow without the trigger, stays out`() {
        dispatch.sync(listOf(flow(enabled = false, type = TriggerType.SHARE), flow(enabled = true, type = TriggerType.MANUAL)))

        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, state())
    }
}
