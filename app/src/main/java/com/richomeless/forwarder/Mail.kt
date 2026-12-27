package com.richomeless.forwarder

import java.io.BufferedReader
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Minimal SMTP over TLS to Gmail: no library, no server in the middle. */
object Mail {
    private val address = Regex("[^\\s<>,;@]+@[^\\s<>,;@]+\\.[^\\s<>,;@]+")

    /** Returns the addresses, or null if any entry is not an address. */
    fun recipients(text: String): List<String>? {
        val parts = text.split(Regex("[\\s,;]+")).filter { it.isNotEmpty() }
        return if (parts.all { address.matches(it) }) parts.distinct() else null
    }

    /** Hides addresses and phone numbers in logs that get shared. */
    fun redact(s: String) = s.replace(address, "<email>").replace(Regex("\\+?\\d{6,}")) { "…" + it.value.takeLast(3) }

    private fun b64(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))

    fun message(from: String, to: String, sender: String, body: String, time: Long): String {
        val date = SimpleDateFormat("EEE, d MMM yyyy HH:mm:ss Z", Locale.US).format(Date(time))
        // Base64 keeps the SMS text byte for byte, and the sender cannot inject headers.
        val encoded = Base64.getMimeEncoder().encodeToString(body.toByteArray(Charsets.UTF_8))
        return "From: Forwarder <$from>\r\n" +
            "To: $to\r\n" +
            "Subject: =?UTF-8?B?${b64("SMS: " + sender.take(40))}?=\r\n" +
            "Date: $date\r\n" +
            "MIME-Version: 1.0\r\n" +
            "Content-Type: text/plain; charset=UTF-8\r\n" +
            "Content-Transfer-Encoding: base64\r\n\r\n" +
            encoded + "\r\n"
    }

    /** Throws with a short reason on any failure. */
    fun send(user: String, pass: String, to: String, sender: String, body: String, time: Long) {
        val plain = Socket()
        plain.connect(InetSocketAddress("smtp.gmail.com", 465), 20_000)
        plain.soTimeout = 30_000
        plain.use {
            val tls = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(plain, "smtp.gmail.com", 465, true) as SSLSocket
            // SSLSocket does not check the host name unless told to.
            tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
            tls.startHandshake()
            val input = tls.inputStream.bufferedReader()
            val out = tls.outputStream

            fun write(s: String) { out.write(s.toByteArray(Charsets.UTF_8)); out.flush() }
            fun expect(vararg codes: String) {
                val line = reply(input)
                if (line.take(3) !in codes) throw IllegalStateException(line.take(80))
            }
            fun cmd(s: String, vararg codes: String) { write("$s\r\n"); expect(*codes) }

            expect("220")
            cmd("EHLO forwarder", "250")
            cmd("AUTH PLAIN " + b64("\u0000$user\u0000$pass"), "235")
            cmd("MAIL FROM:<$user>", "250")
            cmd("RCPT TO:<$to>", "250", "251")
            cmd("DATA", "354")
            write(message(user, to, sender, body, time))
            cmd(".", "250")
            // Already accepted: a failing QUIT must not cause a duplicate.
            runCatching { write("QUIT\r\n") }
        }
    }

    private fun reply(input: BufferedReader): String {
        while (true) {
            val line = input.readLine() ?: throw IllegalStateException("connection closed")
            if (line.length < 4 || line[3] != '-') return line
        }
    }
}
