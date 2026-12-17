package com.mailshelf.app

import org.junit.Assert.*
import org.junit.Test

class LateRefreshRemovalTest {
    private val removed = MailItem("removed@example.com", 1, 10, "Sender", "Removed", 20, true)
    private val retained = MailItem("retained@example.com", 2, 10, "Sender", "Retained", 10, false)

    @Test fun delayedSuccessCannotRestoreRemovedAccountHeaders() {
        val delayed = mapOf(removed.email to listOf(removed.copy(uid = 3)))
        val accepted = InboxLogic.activeRefreshOutcomes(delayed, setOf(retained.email))
        assertTrue(accepted.isEmpty())
        assertEquals(listOf(retained), InboxLogic.mergeRefresh(listOf(retained), accepted))
    }

    @Test fun delayedFailureCannotRestoreRemovedAccountFailureState() {
        val delayed = mapOf<String, List<MailItem>?>(removed.email to null)
        val accepted = InboxLogic.activeRefreshOutcomes(delayed, setOf(retained.email))
        assertEquals(setOf(retained.email), InboxLogic.mergeFailedAccounts(setOf(retained.email), accepted))
    }

    @Test fun mixedBatchStillRefreshesActiveAccountAfterRemoval() {
        val fresh = retained.copy(uid = 4)
        val delayed = mapOf(removed.email to listOf(removed), retained.email to listOf(fresh))
        val accepted = InboxLogic.activeRefreshOutcomes(delayed, setOf(retained.email))
        assertEquals(setOf(retained.email), accepted.keys)
        assertEquals(listOf(fresh), InboxLogic.mergeRefresh(listOf(retained), accepted))
        assertTrue(InboxLogic.filter(listOf(fresh), null, "", includedAccounts = setOf(removed.email)).isEmpty())
    }
}
