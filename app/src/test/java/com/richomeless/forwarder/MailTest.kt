package com.richomeless.forwarder

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Base64

class MailTest {
    @Test fun recipientsAreValidated() {
        assertEquals(listOf("a@x.com", "b@y.org"), Mail.recipients("a@x.com,\n b@y.org a@x.com"))
        assertNull(Mail.recipients("a@x.com, nope"))
    }

    @Test fun logsAreRedacted() {
        assertEquals("<email> from …567", Mail.redact("a@x.com from +9661234567"))
    }

    @Test fun bodyIsKeptExactly() {
        val body = "رمزك 1234\n.\nbye  "
        val msg = Mail.message("a@x.com", "b@y.com", "Bank\r\nBcc: z@z.com", body, 0)
        assertEquals(body, String(Base64.getMimeDecoder().decode(msg.substringAfter("\r\n\r\n")), Charsets.UTF_8))
        assertEquals(false, msg.contains("\r\nBcc:"))
    }
}
