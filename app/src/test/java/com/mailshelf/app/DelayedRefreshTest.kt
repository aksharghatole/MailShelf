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

    @Test fun delayedRefreshCannotPopulateAnAddressAfterRemoveAndReadd() {
        val oldGeneration = mapOf(removed.email to 4L)
        val newGeneration = mapOf(removed.email to 6L)
        val outcomes = InboxLogic.activeRefreshOutcomes(
            mapOf(removed.email to listOf(removed)),
            setOf(removed.email),
            oldGeneration,
            newGeneration
        )
        assertTrue(outcomes.isEmpty())
        assertEquals(emptyList<MailItem>(), InboxLogic.mergeRefresh(emptyList(), outcomes))
        assertTrue(InboxLogic.mergeFailedAccounts(emptySet(), outcomes).isEmpty())
    }

    @Test fun refreshForUnchangedAccountGenerationIsAccepted() {
        val generation = mapOf(retained.email to 2L)
        val outcomes = InboxLogic.activeRefreshOutcomes(
            mapOf(retained.email to listOf(retained)),
            setOf(retained.email),
            generation,
            generation
        )
        assertEquals(listOf(retained), outcomes[retained.email])
    }

    @Test fun switchingGroupDoesNotRelabelLateHeaders() {
        val outcomes = InboxLogic.activeRefreshOutcomes(
            mapOf(removed.email to listOf(removed)), setOf(removed.email, retained.email)
        )
        val merged = InboxLogic.mergeRefresh(listOf(retained), outcomes)
        assertEquals(listOf(retained), InboxLogic.filter(merged, null, "", includedAccounts = setOf(retained.email)))
        assertEquals(listOf(removed), InboxLogic.filter(merged, null, "", includedAccounts = setOf(removed.email)))
    }
    @Test fun olderPageRejectsWrongMailboxEpochAndNewerHeaders() {
        val anchor = retained.copy(uid = 50)
        val older = anchor.copy(uid = 40)
        val page = listOf(older, older, anchor.copy(uid = 30, validity = 99), anchor.copy(uid = 20, email = removed.email), anchor.copy(uid = 51))
        assertEquals(listOf(older), InboxLogic.olderPage(anchor, page, 20))
        assertTrue(InboxLogic.olderPage(anchor, page, 0).isEmpty())
    }
    @Test fun invalidRefreshPreservesExistingHeadersAndMarksFailure() {
        for (page in listOf(listOf(removed), listOf(retained, retained), listOf(retained, retained.copy(uid = 2, validity = 99)), listOf(retained.copy(uid = 0)), listOf(retained.copy(uid = 6), retained.copy(uid = 5)), listOf(retained.copy(uid = 5), retained.copy(uid = 7), retained.copy(uid = 6)))) {
            val outcomes = InboxLogic.activeRefreshOutcomes(mapOf(retained.email to page), setOf(retained.email))
            assertNull(outcomes[retained.email])
            assertEquals(listOf(retained), InboxLogic.mergeRefresh(listOf(retained), outcomes))
            assertEquals(setOf(retained.email), InboxLogic.mergeFailedAccounts(emptySet(), outcomes))
        }
    }
    @Test fun ascendingGmailRefreshReplacesRetainedHeadersAndClearsFailure() {
        val first = retained.copy(uid = 5, time = 30)
        val second = retained.copy(uid = 6, time = 20)
        val page = listOf(first, second)
        val outcomes = InboxLogic.activeRefreshOutcomes(mapOf(retained.email to page), setOf(retained.email))
        assertEquals(page, outcomes[retained.email])
        assertEquals(page, InboxLogic.mergeRefresh(listOf(retained), outcomes))
        assertTrue(InboxLogic.mergeFailedAccounts(setOf(retained.email), outcomes).isEmpty())
    }
    @Test fun malformedOlderSnapshotIsNotEndOfInbox() {
        val anchor = retained.copy(uid = 50)
        val first = anchor.copy(uid = 30)
        val second = anchor.copy(uid = 40)
        assertEquals(listOf(second, first), InboxLogic.validatedOlderPage(anchor, listOf(first, second), 20))
        assertEquals(emptyList<MailItem>(), InboxLogic.validatedOlderPage(anchor, emptyList(), 20))
        for (page in listOf(listOf(second, first), listOf(first, first), listOf(first, anchor), listOf(first, second.copy(validity = 99)), listOf(first, second.copy(email = removed.email)))) {
            assertNull(InboxLogic.validatedOlderPage(anchor, page, 20))
        }
        assertNull(InboxLogic.validatedOlderPage(anchor, listOf(first, second), 1))
        assertNull(InboxLogic.validatedOlderPage(anchor.copy(validity = 0), emptyList(), 20))
    }
    @Test fun olderPageRejectsNonPositiveIdentifiers() {
        val anchor = retained.copy(uid = 50)
        val valid = anchor.copy(uid = 40)
        assertEquals(listOf(valid), InboxLogic.olderPage(anchor, listOf(valid, anchor.copy(uid = 0), anchor.copy(uid = -1)), 20))
        assertTrue(InboxLogic.olderPage(anchor.copy(validity = 0), listOf(valid.copy(validity = 0)), 20).isEmpty())
    }
    @Test fun groupRefreshTargetsOnlyMatchingAccounts() {
        val accounts = listOf(Account("a@example.com", "A", "Work"), Account("b@example.com", "B", "Personal"), Account("c@example.com", "C", "Work"))
        assertEquals(setOf("a@example.com", "c@example.com"), InboxLogic.groupEmails(accounts, "Work"))
        assertTrue(InboxLogic.groupEmails(accounts, "Missing").isEmpty())
    }
    @Test fun removedLastGroupAccountClearsSelection() {
        val accounts = listOf(Account("a@example.com", "A", "Work"), Account("b@example.com", "B", "Personal"))
        assertEquals("Work", InboxLogic.activeGroup(accounts, "Work"))
        assertNull(InboxLogic.activeGroup(accounts.drop(1), "Work"))
        assertNull(InboxLogic.activeGroup(accounts, null))
    }
    @Test fun staleInboxCannotLoadOlderUntilRefreshSucceeds() {
        val messages = listOf(retained)
        assertFalse(InboxLogic.canLoadOlder(messages, retained.email, emptySet(), setOf(retained.email)))
        assertTrue(InboxLogic.canLoadOlder(messages, retained.email, emptySet(), emptySet()))
        assertFalse(InboxLogic.canLoadOlder(messages, retained.email, setOf(retained.email), emptySet()))
        assertFalse(InboxLogic.canLoadOlder(emptyList(), retained.email, emptySet(), emptySet()))
    }
}
