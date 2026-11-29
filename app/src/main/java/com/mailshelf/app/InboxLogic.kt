package com.mailshelf.app

/** Pure inbox operations: no credentials, Android APIs or network access. */
internal object InboxLogic {
    fun filter(messages: List<MailItem>, account: String?, query: String, unreadOnly: Boolean = false): List<MailItem> {
        val needle = query.trim()
        return messages.filter { item ->
            (account == null || item.email == account) &&
                (!unreadOnly || item.unread) &&
                (item.sender.contains(needle, ignoreCase = true) ||
                    item.subject.contains(needle, ignoreCase = true) ||
                    item.email.contains(needle, ignoreCase = true))
        }
    }

    fun emptyMessage(unreadOnly: Boolean, query: String): String = when {
        unreadOnly && query.isNotBlank() -> "No unread messages match your search."
        unreadOnly -> "No unread recent messages."
        query.isNotBlank() -> "No recent messages match your search."
        else -> "No recent messages to display."
    }

    /** IMAP message sequence numbers are one-based. */
    fun recentRange(count: Int, limit: Int = 20): IntRange {
        require(count >= 0)
        require(limit > 0)
        return if (count == 0) IntRange.EMPTY else maxOf(1, count - limit + 1)..count
    }
}
