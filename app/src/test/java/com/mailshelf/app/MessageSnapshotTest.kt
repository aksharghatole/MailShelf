package com.mailshelf.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageSnapshotTest {
    @Test fun acceptsTheSameLiveMessageInTheSameMailboxEpoch() {
        assertTrue(isCurrentMessageSnapshot(12, 12, 84, 84, false))
    }

    @Test fun rejectsMailboxEpochChanges() {
        assertFalse(isCurrentMessageSnapshot(12, 13, 84, 84, false))
    }

    @Test fun rejectsUnexpectedUidAndExpungedMessages() {
        assertFalse(isCurrentMessageSnapshot(12, 12, 84, 85, false))
        assertFalse(isCurrentMessageSnapshot(12, 12, 84, 84, true))
    }

    @Test fun rejectsInvalidIdentifiers() {
        assertFalse(isCurrentMessageSnapshot(0, 0, 84, 84, false))
        assertFalse(isCurrentMessageSnapshot(12, 12, 0, 0, false))
    }
}
