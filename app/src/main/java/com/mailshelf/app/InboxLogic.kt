package com.mailshelf.app

/** Pure inbox operations: no credentials, Android APIs or network access. */
internal object InboxLogic {
    fun filterAccounts(accounts: List<Account>, query: String): List<Account> {
        val needle = query.trim()
        if (needle.isEmpty()) return accounts
        return accounts.filter { account ->
            account.label.contains(needle, ignoreCase = true) ||
                account.email.contains(needle, ignoreCase = true)
        }
    }

    /** Restrict a refresh to the accounts in the chosen group. */
    fun groupEmails(accounts: List<Account>, group: String): Set<String> =
        accounts.filter { it.group == group }.map { it.email }.toSet()

    fun activeGroup(accounts: List<Account>, group: String?): String? =
        group?.takeIf { name -> name.isNotBlank() && accounts.any { it.group == name } }

    fun accountCountSummary(visible: Int, total: Int): String =
        if (visible == total) "$total ${if (total == 1) "account" else "accounts"}" else "$visible of $total accounts"

    fun accountRefreshStatus(
        email: String,
        messages: List<MailItem>,
        lastRefreshAt: Map<String, Long>,
        staleAccounts: Set<String>
    ): String {
        val count = messages.count { it.email == email }
        val retainedLabel = if (count == 1) "message" else "messages"
        return when {
            email in staleAccounts && email in lastRefreshAt -> "Refresh failed · showing $count retained $retainedLabel"
            email in staleAccounts -> "Refresh failed · no previous messages"
            email in lastRefreshAt -> "Refreshed · $count messages"
            else -> "Not refreshed"
        }
    }

    fun filter(
        messages: List<MailItem>,
        account: String?,
        query: String,
        unreadOnly: Boolean = false,
        staleOnly: Boolean = false,
        staleAccounts: Set<String> = emptySet(),
        includedAccounts: Set<String>? = null
    ): List<MailItem> {
        val needle = query.trim()
        return messages.filter { item ->
            (account == null || item.email == account) &&
                (includedAccounts == null || item.email in includedAccounts) &&
                (!unreadOnly || item.unread) &&
                (!staleOnly || item.email in staleAccounts) &&
                (item.sender.contains(needle, ignoreCase = true) ||
                    item.subject.contains(needle, ignoreCase = true) ||
                    item.email.contains(needle, ignoreCase = true))
        }
    }

    fun displaySubject(item: MailItem, stale: Boolean = false): String =
        (if (stale) "Stale · " else "") + (if (item.unread) "Unread · " else "") + item.subject

    fun accountFailureSummary(failedAccounts: List<String>): String {
        if (failedAccounts.isEmpty()) return ""
        val shown = failedAccounts.take(3).joinToString(", ")
        val remaining = failedAccounts.size - 3
        val suffix = if (remaining > 0) " and $remaining more" else ""
        return " · ${failedAccounts.size} failed: $shown$suffix"
    }

    fun emptyMessage(unreadOnly: Boolean, query: String, staleOnly: Boolean = false): String = when {
        staleOnly && unreadOnly && query.isNotBlank() -> "No stale unread messages match your search."
        staleOnly && unreadOnly -> "No stale unread messages."
        staleOnly && query.isNotBlank() -> "No stale messages match your search."
        staleOnly -> "No stale messages to display."
        unreadOnly && query.isNotBlank() -> "No unread messages match your search."
        unreadOnly -> "No unread recent messages."
        query.isNotBlank() -> "No recent messages match your search."
        else -> "No recent messages to display."
    }

    const val PAGE_SIZE = 20
    const val MAX_LOADED_PER_ACCOUNT = 200
    const val MAX_CONCURRENT_REFRESHES = 4

    /** Split refresh work into bounded batches without imposing an account-count limit. */
    fun <T> refreshBatches(accounts: List<T>): List<List<T>> =
        accounts.chunked(MAX_CONCURRENT_REFRESHES)

    fun oldest(messages: List<MailItem>, account: String): MailItem? =
        messages.filter { it.email == account }.minByOrNull { it.uid }

    fun remainingCapacity(messages: List<MailItem>, account: String): Int =
        (MAX_LOADED_PER_ACCOUNT - messages.count { it.email == account }).coerceIn(0, PAGE_SIZE)

    fun canLoadOlder(messages: List<MailItem>, account: String, exhausted: Set<String>, stale: Set<String>): Boolean =
        account !in exhausted && account !in stale && oldest(messages, account) != null && remainingCapacity(messages, account) > 0

    fun merge(existing: List<MailItem>, older: List<MailItem>): List<MailItem> =
        (existing + older).distinctBy { it.key }.sortedByDescending { it.time }

    /** Accept only older headers from the requested mailbox and UID epoch. */
    fun olderPage(anchor: MailItem, page: List<MailItem>, limit: Int): List<MailItem> =
        page.filter { it.email == anchor.email && it.validity == anchor.validity && it.validity > 0 && it.uid > 0 && it.uid < anchor.uid }
            .distinctBy { it.key }.sortedByDescending { it.uid }.take(limit.coerceAtLeast(0))

    /** Treat an inconsistent earlier page as a failed snapshot, never end-of-inbox. */
    fun validatedOlderPage(anchor: MailItem, page: List<MailItem>, limit: Int): List<MailItem>? {
        if (limit !in 1..PAGE_SIZE || anchor.uid <= 0 || anchor.validity <= 0 || page.size > limit) return null
        if (!page.zipWithNext().all { (first, second) -> first.uid < second.uid }) return null
        val accepted = olderPage(anchor, page, limit)
        return accepted.takeIf { it.size == page.size }
    }

    /** Reject delayed work unless the address still belongs to the same connected-account incarnation. */
    fun isCurrentAccountIncarnation(
        email: String,
        expectedGeneration: Long,
        activeEmails: Set<String>,
        currentGenerations: Map<String, Long>
    ): Boolean = email in activeEmails && expectedGeneration == (currentGenerations[email] ?: 0L)

    /** Discard responses for removed accounts and for an earlier incarnation of a re-added address. */
    fun activeRefreshOutcomes(
        outcomes: Map<String, List<MailItem>?>,
        activeEmails: Set<String>,
        requestGenerations: Map<String, Long>? = null,
        currentGenerations: Map<String, Long> = requestGenerations ?: emptyMap()
    ): Map<String, List<MailItem>?> = outcomes.filterKeys { email ->
        email in activeEmails && (requestGenerations == null ||
            (requestGenerations[email] != null && requestGenerations[email] == currentGenerations[email]))
    }.mapValues { (email, page) ->
        page?.takeIf { headers ->
            headers.size <= PAGE_SIZE &&
                headers.all { it.email == email && it.uid > 0 && it.validity > 0 } &&
                headers.map { it.validity }.distinct().size <= 1 &&
                headers.distinctBy { it.key }.size == headers.size &&
                // Gmail.fetchRange maps ascending IMAP sequence numbers without reordering.
                headers.zipWithNext().all { (first, second) -> first.uid < second.uid }
        }
    }

    /** Replace only accounts that refreshed successfully; null means keep their stale headers. */
    fun mergeRefresh(existing: List<MailItem>, outcomes: Map<String, List<MailItem>?>): List<MailItem> {
        val retained = existing.filter { item ->
            outcomes[item.email] == null
        }
        val refreshed = outcomes.values.filterNotNull().flatten()
        return (retained + refreshed).distinctBy { it.key }.sortedByDescending { it.time }
    }

    /** Replace failure state only for accounts included in this refresh attempt. */
    fun mergeFailedAccounts(previous: Set<String>, outcomes: Map<String, List<MailItem>?>): Set<String> =
        (previous - outcomes.keys) + outcomes.filterValues { it == null }.keys

    /** IMAP message sequence numbers are one-based. */
    fun recentRange(count: Int, limit: Int = PAGE_SIZE): IntRange {
        require(count >= 0)
        require(limit > 0)
        return if (count == 0) IntRange.EMPTY else maxOf(1, count - limit + 1)..count
    }
}
