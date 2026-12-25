package com.mailshelf.app

import org.junit.Assert.*
import org.junit.Test

class InboxLogicTest {
    @Test fun boundedBodyReaderOnlyMarksContentWhenItActuallyTruncates() {
        assertEquals("short", readBoundedText("short".reader(), 10))
        assertEquals("12345", readBoundedText("12345".reader(), 5))
        assertEquals("12345\n[Text truncated]", readBoundedText("123456".reader(), 5))
        assertEquals("\n[Text truncated]", readBoundedText("x".reader(), 0))
    }

    @Test fun delayedWorkIsRejectedAfterRemovalOrReAddButAcceptedForSameIncarnation() {
        val active = setOf("one@example.com")
        assertTrue(InboxLogic.isCurrentAccountIncarnation(
            "one@example.com", 4L, active, mapOf("one@example.com" to 4L)
        ))
        assertFalse(InboxLogic.isCurrentAccountIncarnation(
            "one@example.com", 3L, active, mapOf("one@example.com" to 4L)
        ))
        assertFalse(InboxLogic.isCurrentAccountIncarnation(
            "one@example.com", 4L, emptySet(), mapOf("one@example.com" to 4L)
        ))
        assertFalse(InboxLogic.isCurrentAccountIncarnation(
            "one@example.com", 4L, active, emptyMap()
        ))
    }

    @Test fun refreshOutcomesMustBelongToTheRequestSnapshot() {
        val requested = mapOf("one@example.com" to 4L)
        val outcomes = mapOf(
            "one@example.com" to listOf(first),
            "unrequested@example.com" to listOf(second),
        )

        assertEquals(
            mapOf("one@example.com" to listOf(first)),
            InboxLogic.activeRefreshOutcomes(
                outcomes,
                setOf("one@example.com", "unrequested@example.com"),
                requested,
                requested,
            ),
        )
    }

    @Test fun explicitlyEmptyRefreshSnapshotRejectsEveryOutcome() {
        val outcomes = mapOf("one@example.com" to listOf(first))
        assertTrue(
            InboxLogic.activeRefreshOutcomes(
                outcomes,
                setOf("one@example.com"),
                emptyMap(),
                emptyMap()
            ).isEmpty()
        )
    }

    @Test fun accountSearchMatchesLabelsAndAddressesIgnoringCase() {
        val accounts = listOf(Account("work@example.com", "Work"), Account("personal@example.com", "Personal Gmail"))
        assertEquals(accounts, InboxLogic.filterAccounts(accounts, "  "))
        assertEquals(listOf(accounts[0]), InboxLogic.filterAccounts(accounts, "WORK"))
        assertEquals(listOf(accounts[1]), InboxLogic.filterAccounts(accounts, "PERSONAL@"))
        assertTrue(InboxLogic.filterAccounts(accounts, "missing").isEmpty())
    }


    @Test fun accountSearchSummaryShowsFilteredAndTotalCounts() {
        assertEquals("12 accounts", InboxLogic.accountCountSummary(12, 12))
        assertEquals("1 account", InboxLogic.accountCountSummary(1, 1))
        assertEquals("3 of 12 accounts", InboxLogic.accountCountSummary(3, 12))
        assertEquals("0 of 12 accounts", InboxLogic.accountCountSummary(0, 12))
    }

    private val first = MailItem("one@example.com", 1, 10, "Alice", "Verification Code", 20, true)
    private val second = MailItem("two@example.com", 1, 10, "Bob", "Invoice", 10, false)
    private val third = MailItem("three@example.com", 1, 10, "Carol", "Report", 5, false)
    private val messages = listOf(first, second)

    @Test fun accountFailureSummaryNamesFirstThreeAndCountsTheRest() {
        assertEquals("", InboxLogic.accountFailureSummary(emptyList()))
        assertEquals(" · 2 failed: a@example.com, b@example.com", InboxLogic.accountFailureSummary(listOf("a@example.com", "b@example.com")))
        assertEquals(" · 5 failed: a@example.com, b@example.com, c@example.com and 2 more",
            InboxLogic.accountFailureSummary(listOf("a@example.com", "b@example.com", "c@example.com", "d@example.com", "e@example.com")))
    }

    @Test fun unreadStateIsExplicitInSubjectLabel() {
        val unread = MailItem("a@example.com", 1, 1, "Sender", "Notice", 1, true)
        val read = unread.copy(unread = false)
        assertEquals("Unread · Notice", InboxLogic.displaySubject(unread))
        assertEquals("Notice", InboxLogic.displaySubject(read))
    }

    @Test fun blankSearchPreservesOrder() {
        assertEquals(messages, InboxLogic.filter(messages, null, "   "))
    }

    @Test fun accountRefreshStatusDistinguishesNeverEmptyAndStale() {
        assertEquals("Not refreshed", InboxLogic.accountRefreshStatus("one@example.com", emptyList(), emptyMap(), emptySet()))
        assertEquals("Refreshed · 0 messages", InboxLogic.accountRefreshStatus(
            "one@example.com", emptyList(), mapOf("one@example.com" to 100L), emptySet()
        ))
        assertEquals("Refresh failed · no previous messages", InboxLogic.accountRefreshStatus(
            "one@example.com", emptyList(), emptyMap(), setOf("one@example.com")
        ))
        assertEquals("Refresh failed · showing 1 retained message", InboxLogic.accountRefreshStatus(
            "one@example.com", listOf(first), mapOf("one@example.com" to 100L), setOf("one@example.com")
        ))
        assertEquals("Refresh failed · showing 2 retained messages", InboxLogic.accountRefreshStatus(
            "one@example.com", listOf(first, first.copy(uid = 2)), mapOf("one@example.com" to 100L), setOf("one@example.com")
        ))
    }

    @Test fun staleFilterOnlyShowsHeadersFromFailedAccounts() {
        assertEquals(
            listOf(first),
            InboxLogic.filter(messages, null, "", staleOnly = true, staleAccounts = setOf(first.email))
        )
        assertTrue(InboxLogic.filter(messages, null, "", staleOnly = true).isEmpty())
    }

    @Test fun searchMatchesSenderSubjectAndAddressIgnoringCase() {
        assertEquals(listOf(first), InboxLogic.filter(messages, null, "  ALICE "))
        assertEquals(listOf(first), InboxLogic.filter(messages, null, "code"))
        assertEquals(listOf(second), InboxLogic.filter(messages, null, "TWO@"))
    }

    @Test fun accountSelectionCombinesWithSearch() {
        assertEquals(listOf(second), InboxLogic.filter(messages, second.email, ""))
        assertTrue(InboxLogic.filter(messages, second.email, "Alice").isEmpty())
        assertTrue(InboxLogic.filter(messages, "missing@example.com", "").isEmpty())
    }

    @Test fun retryReplacesOnlyAttemptedAccountFailures() {
        val previous = setOf("failed@example.com", "still-failed@example.com")
        val afterRetry = InboxLogic.mergeFailedAccounts(
            previous,
            mapOf("failed@example.com" to emptyList(), "new-failure@example.com" to null)
        )
        assertEquals(setOf("still-failed@example.com", "new-failure@example.com"), afterRetry)
    }

    @Test fun recentRangeHandlesEmptySmallAndLargeInboxes() {
        assertTrue(InboxLogic.recentRange(0).isEmpty())
        assertEquals(1..1, InboxLogic.recentRange(1))
        assertEquals(1..20, InboxLogic.recentRange(20))
        assertEquals(81..100, InboxLogic.recentRange(100))
        assertEquals(999981..1000000, InboxLogic.recentRange(1000000))
        assertEquals(8..10, InboxLogic.recentRange(10, 3))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNegativeMessageCount() {
        InboxLogic.recentRange(-1)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsZeroPageSize() {
        InboxLogic.recentRange(10, 0)
    }

    @Test fun messageIdentityIncludesAccountAndMailboxValidity() {
        assertNotEquals(first.key, second.key)
        assertNotEquals(first.key, first.copy(validity = 11).key)
        assertNotEquals(first.key, first.copy(uid = 2).key)
        assertEquals(first.key, first.copy(unread = false).key)
    }
    @Test fun staleEmptyStateExplainsTheActiveFilter() {
        assertEquals("No stale messages to display.", InboxLogic.emptyMessage(false, "", staleOnly = true))
        assertEquals("No stale unread messages match your search.", InboxLogic.emptyMessage(true, "invoice", staleOnly = true))
    }

    @Test fun emptyStateReflectsUnreadAndSearchFilters() {
        assertEquals("No recent messages to display.", InboxLogic.emptyMessage(false, ""))
        assertEquals("No recent messages match your search.", InboxLogic.emptyMessage(false, "invoice"))
        assertEquals("No unread recent messages.", InboxLogic.emptyMessage(true, ""))
        assertEquals("No unread messages match your search.", InboxLogic.emptyMessage(true, "invoice"))
        assertEquals("No recent messages to display.", InboxLogic.emptyMessage(false, "   "))
    }

    @Test fun groupFilterShowsOnlyAccountsAssignedToThatGroup() {
        val work = setOf(first.email)
        assertEquals(listOf(first), InboxLogic.filter(messages, null, "", includedAccounts = work))
        assertTrue(InboxLogic.filter(messages, null, "", includedAccounts = emptySet()).isEmpty())
        assertEquals(messages, InboxLogic.filter(messages, null, "", includedAccounts = null))
    }
    @Test fun groupRefreshTargetsOnlyMembersAndDeduplicatesAddresses() {
        val accounts = listOf(
            Account("work@example.com", "Work", "Work"),
            Account("personal@example.com", "Personal", "Personal"),
            Account("second-work@example.com", "Work 2", "Work"),
            Account("unassigned@example.com", "Unassigned")
        )
        assertEquals(
            setOf("work@example.com", "second-work@example.com"),
            InboxLogic.groupEmails(accounts, "Work")
        )
        assertTrue(InboxLogic.groupEmails(accounts, "Missing").isEmpty())
    }

    @Test fun activeGroupClearsSelectionWhenItsLastAccountLeaves() {
        val accounts = listOf(Account("work@example.com", "Work", "Work"))
        assertEquals("Work", InboxLogic.activeGroup(accounts, "Work"))
        assertNull(InboxLogic.activeGroup(accounts, "Personal"))
        assertNull(InboxLogic.activeGroup(emptyList(), "Work"))
        assertNull(InboxLogic.activeGroup(accounts, "  "))
    }


    @Test fun refreshReplacesOnlySuccessfulAccountsAndRetainsFailedSnapshots() {
        val retained = listOf(first, second)
        val replacement = first.copy(uid = 3, subject = "Updated")
        val merged = InboxLogic.mergeRefresh(retained, mapOf(first.email to listOf(replacement), second.email to null))
        assertEquals(listOf(replacement, second), merged)
    }

    @Test fun successfulEmptyRefreshClearsOnlyThatAccountsHeaders() {
        assertEquals(listOf(second), InboxLogic.mergeRefresh(messages, mapOf(first.email to emptyList())))
    }

    @Test fun cancelledRefreshKeepsAccountsNotReachedAfterTheLastCompletedBatch() {
        val replacement = first.copy(uid = 3, subject = "Updated")
        val retained = listOf(first, second, third)
        // Only the first batch produced outcomes before cancellation; the third account was never attempted.
        val merged = InboxLogic.mergeRefresh(retained, mapOf(first.email to listOf(replacement), second.email to null))
        assertEquals(listOf(replacement, second, third), merged)
    }

    @Test fun refreshSnapshotRejectsMixedMailboxEpochsDuplicatesAndOutOfOrderHeaders() {
        val requested = mapOf(first.email to 7L)
        val invalidPages = listOf(
            listOf(first, first.copy(uid = 2, validity = 11)),
            listOf(first, first),
            listOf(first.copy(uid = 3), first.copy(uid = 2))
        )
        invalidPages.forEach { page ->
            val accepted = InboxLogic.activeRefreshOutcomes(mapOf(first.email to page), setOf(first.email), requested, requested)
            assertNull(accepted[first.email])
        }
    }

    @Test fun refreshSnapshotRejectsOversizedAndCrossAccountPages() {
        val requested = mapOf(first.email to 7L)
        val invalidPages = listOf(
            (1..InboxLogic.PAGE_SIZE + 1).map { first.copy(uid = it.toLong()) },
            listOf(first, second)
        )
        invalidPages.forEach { page ->
            val accepted = InboxLogic.activeRefreshOutcomes(mapOf(first.email to page), setOf(first.email, second.email), requested, requested)
            assertNull(accepted[first.email])
        }
    }

    @Test fun refreshBatchesBoundConcurrencyWithoutDroppingAccounts() {
        for (count in listOf(0, 1, 4, 5, 20, 50, 101)) {
            val accounts = (0 until count).toList()
            val batches = InboxLogic.refreshBatches(accounts)
            assertEquals(accounts, batches.flatten())
            assertTrue(batches.all { it.isNotEmpty() && it.size <= InboxLogic.MAX_CONCURRENT_REFRESHES })
            assertEquals(if (count == 0) 0 else (count + 3) / 4, batches.size)
        }
    }
    @Test fun staleStatusUsesRetainedHeadersRatherThanRefreshTimestamp() {
        assertEquals(
            "Refresh failed · showing 1 retained message",
            InboxLogic.accountRefreshStatus("one@example.com", listOf(first), emptyMap(), setOf("one@example.com"))
        )
        assertEquals(
            "Refresh failed · no previous messages",
            InboxLogic.accountRefreshStatus("one@example.com", emptyList(), mapOf("one@example.com" to 100L), setOf("one@example.com"))
        )
    }

}
