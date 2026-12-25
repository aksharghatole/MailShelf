package com.mailshelf.app

import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMultipart

class GmailMimeTest {
    @Test fun plainTextTraversalHasAGlobalPartBudget() {
        val multipart = MimeMultipart()
        repeat(200) {
            multipart.addBodyPart(MimeBodyPart().apply {
                setContent("not readable in this version", "text/html; charset=UTF-8")
            })
        }
        multipart.addBodyPart(MimeBodyPart().apply { setText("late body", "UTF-8") })
        val root = MimeBodyPart().apply { setContent(multipart) }

        assertNull(Gmail.plainText(root))
    }

    @Test fun plainTextTraversalStillFindsAnEarlyPlainTextPart() {
        val multipart = MimeMultipart()
        multipart.addBodyPart(MimeBodyPart().apply { setText("first body", "UTF-8") })
        multipart.addBodyPart(MimeBodyPart().apply { setText("second body", "UTF-8") })
        val root = MimeBodyPart().apply { setContent(multipart) }

        assertEquals("first body", Gmail.plainText(root))
    }
}
