package de.pierelucas.openjobnet.mail

import de.pierelucas.openjobnet.session.SmtpSecurity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Properties
import javax.mail.Authenticator
import javax.mail.Message
import javax.mail.PasswordAuthentication
import javax.mail.Session
import javax.mail.Transport
import javax.mail.internet.InternetAddress
import javax.mail.internet.MimeBodyPart
import javax.mail.internet.MimeMessage
import javax.mail.internet.MimeMultipart
import javax.mail.util.ByteArrayDataSource

data class SmtpConfig(
    val host: String,
    val port: Int,
    val security: SmtpSecurity,
    val user: String,
    val password: String,
    val fromName: String,
    val fromEmail: String,
) {
    val configured: Boolean
        get() = host.isNotBlank() && port > 0 && fromEmail.isNotBlank() &&
            (user.isBlank() || password.isNotBlank())
}

data class MailAttachment(
    val name: String,
    val mime: String,
    val bytes: ByteArray,
)

class SmtpSender {
    suspend fun send(
        config: SmtpConfig,
        to: String,
        subject: String,
        body: String,
        attachments: List<MailAttachment> = emptyList(),
    ) = withContext(Dispatchers.IO) {
        require(config.configured) { "SMTP ist nicht vollständig konfiguriert" }
        require(to.isNotBlank() && to.contains('@')) { "Kein gültiger Empfänger" }

        val props = Properties().apply {
            put("mail.smtp.host", config.host)
            put("mail.smtp.port", config.port.toString())
            put("mail.smtp.auth", (config.user.isNotBlank()).toString())
            put("mail.smtp.connectiontimeout", "15000")
            put("mail.smtp.timeout", "30000")
            put("mail.smtp.writetimeout", "30000")
            put("mail.mime.charset", "UTF-8")
            when (config.security) {
                SmtpSecurity.Ssl -> {
                    put("mail.smtp.ssl.enable", "true")
                    putTlsDefaults()
                }
                SmtpSecurity.StartTls -> {
                    put("mail.smtp.starttls.enable", "true")
                    put("mail.smtp.starttls.required", "true")
                    putTlsDefaults()
                }
                SmtpSecurity.None -> Unit
            }
        }

        val session = Session.getInstance(
            props,
            object : Authenticator() {
                override fun getPasswordAuthentication(): PasswordAuthentication =
                    PasswordAuthentication(config.user, config.password)
            },
        )

        val message = MimeMessage(session).apply {
            setFrom(InternetAddress(config.fromEmail, config.fromName.ifBlank { null }, "UTF-8"))
            setRecipients(Message.RecipientType.TO, InternetAddress.parse(to, false))
            setSubject(subject, "UTF-8")
            sentDate = java.util.Date()
            setHeader("X-Mailer", "OpenJobnet")
        }

        val multipart = MimeMultipart()
        multipart.addBodyPart(MimeBodyPart().apply {
            setText(body, "UTF-8")
        })
        attachments.forEach { attachment ->
            multipart.addBodyPart(MimeBodyPart().apply {
                dataHandler = javax.activation.DataHandler(
                    ByteArrayDataSource(attachment.bytes, attachment.mime),
                )
                fileName = attachment.name
                disposition = MimeBodyPart.ATTACHMENT
            })
        }
        message.setContent(multipart)
        message.saveChanges()

        Transport.send(message)
    }

    companion object {
        /**
         * JavaMail 1.6 checks the certificate chain but not the host name unless this is set.
         * Without it any valid certificate for another host would be accepted (MITM).
         */
        internal fun Properties.putTlsDefaults() {
            put("mail.smtp.ssl.checkserveridentity", "true")
            put("mail.smtp.ssl.protocols", "TLSv1.2 TLSv1.3")
        }

        /** Exposed for tests: the properties [send] uses for a configuration. */
        internal fun tlsProperties(security: SmtpSecurity): Properties = Properties().apply {
            if (security != SmtpSecurity.None) putTlsDefaults()
        }
    }
}
