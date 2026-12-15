package com.mailshelf.app

import org.junit.Assert.*
import org.junit.Test

class DelayedRefreshTest {
    private val removed = MailItem("removed@example.com", 1, 10, "Sender", "Old", 20, true)
    private val retained = MailItem("active@example.com", 1, 11, "Sender", "Retained", 10, false)

    @Test fun delayedSuccessCannotRestoreRemovedHeaders() {
        val outcomes = InboxLogic.activeRefreshOutcomes(
            mapOf(removed.email to listOf(removed), retained.email to null),
            setOf(retained.email)
        )
        assertEquals(listOf(retained), InboxLogic.mergeRefresh(listOf(retained), outcomes))
        assertEquals(setOf(retained.email), InboxLogic.mergeFailedAccounts(emptySet(), outcomes))
    }

    @Test fun delayedFailureCannotRestoreRemovedFailureState() {
        val outcomes = InboxLogic.activeRefreshOutcomes(
            mapOf(removed.email to null, retained.email to emptyList()),
            setOf(retained.email)
        )
        assertTrue(InboxLogic.mergeFailedAccounts(setOf(retained.email), outcomes).isEmpty())
        assertTrue(InboxLogic.mergeRefresh(listOf(retained), outcomes).isEmpty())
    }

    @Test fun switchingGroupDoesNotRelabelLateHeaders() {
        val outcomes = InboxLogic.activeRefreshOutcomes(
            mapOf(removed.email to listOf(removed)), setOf(removed.email, retained.email)
        )
        val merged = InboxLogic.mergeRefresh(listOf(retained), outcomes)
        assertEquals(listOf(retained), InboxLogic.filter(merged, null, "", includedAccounts = setOf(retained.email)))
        assertEquals(listOf(removed), InboxLogic.filter(merged, null, "", includedAccounts = setOf(removed.email)))
    }
}
