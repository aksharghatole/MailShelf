package com.mailshelf.app

/**
 * Confirms that a message lookup still refers to the same mailbox epoch and UID.
 * IMAP UIDs are only stable within one UIDVALIDITY epoch.
 */
internal fun isCurrentMessageSnapshot(
    expectedValidity: Long,
    actualValidity: Long,
    expectedUid: Long,
    actualUid: Long,
    expunged: Boolean
): Boolean = expectedValidity > 0 &&
    expectedValidity == actualValidity &&
    expectedUid > 0 &&
    expectedUid == actualUid &&
    !expunged
