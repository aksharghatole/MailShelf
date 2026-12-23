package com.mailshelf.app

import org.junit.Assert.assertEquals
import org.junit.Test

class RefreshCancellationStateTest {
    @Test
    fun cancellationKeepsFailureAndHeadersForAccountsNotReached() {
        val completed = MailItem("completed@example.com", 3, 10, "A", "Updated", 30, false)
        val failed = MailItem("failed@example.com", 2, 10, "B", "Retained failure", 20, true)
        val notReached = MailItem("later@example.com", 1, 10, "C", "Not attempted", 10, false)
        val existing = listOf(completed.copy(uid = 1), failed, notReached)
        val outcomes = mapOf(
            completed.email to listOf(completed),
            failed.email to null,
        )

        assertEquals(
            listOf(completed, failed, notReached),
            InboxLogic.mergeRefresh(existing, outcomes),
        )
        assertEquals(
            setOf(failed.email, notReached.email, "previously-failed@example.com"),
            InboxLogic.mergeFailedAccounts(
                setOf(failed.email, notReached.email, "previously-failed@example.com"),
                outcomes,
            ),
        )
    }

    @Test
    fun successfulEmptyRefreshClearsOnlyTheAttemptedAccountFailure() {
        val attempted = "empty@example.com"
        val notReached = "later@example.com"

        assertEquals(
            setOf(notReached),
            InboxLogic.mergeFailedAccounts(
                setOf(attempted, notReached),
                mapOf(attempted to emptyList()),
            ),
        )
    }
}
