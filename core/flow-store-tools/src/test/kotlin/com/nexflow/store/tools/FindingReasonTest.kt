package com.nexflow.store.tools

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** The app words a refusal from these; [StoreValidator.Finding.text] stays what CI prints. */
class FindingReasonTest {

    @Test
    fun `a refusal about one step says which step and setting it is about`() {
        val flow = Fixtures.flow(
            triggers = listOf(Fixtures.trigger("MANUAL")),
            actions = listOf(Fixtures.action("SEND_SMS", "number" to "0912345678", "message" to "hi")),
        )

        val report = StoreValidator(Fixtures.catalog).check("good-morning", Fixtures.meta(), flow)

        val finding = report.findings.single { it.reason == StoreValidator.Reason.PERSONAL_DATA }
        assertEquals("action", finding.kind)
        assertEquals(0, finding.index)
        assertEquals("SEND_SMS", finding.type)
        assertEquals("number", finding.key)
        assertEquals("actions[0] (SEND_SMS).number: personal data must be empty or a setup field", finding.text)
        assertEquals(report.findings.map { it.text }, report.problems)
    }
}
