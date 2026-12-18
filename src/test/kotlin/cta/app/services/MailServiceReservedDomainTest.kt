package cta.app.services

import com.google.api.services.gmail.model.Message
import jakarta.mail.Message.RecipientType
import jakarta.mail.internet.InternetAddress
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.mockito.Mockito.spy

/**
 * The dashboard's live e2e specs create referees on example.org. UAT sends real mail, so every
 * run used to bounce ("Address not found") into the sending mailbox. MailService now drops
 * recipients on reserved test domains (RFC 2606 / RFC 6761) and sends nothing when none is left.
 */
class MailServiceReservedDomainTest {
    private lateinit var mail: MailService
    private val sent = mutableListOf<Message>()

    @BeforeEach
    fun setUp() {
        sent.clear()
        mail = spy(MailService())
        mail.address = "no-reply@communitytechaid.org.uk"
        // Stand in for Gmail: record what would have gone out instead of calling the API.
        Mockito
            .doAnswer { invocation ->
                sent += invocation.getArgument<Message>(0)
                Message()
            }.`when`(mail)
            .sendMessage(anyGmailMessage())
    }

    @Test
    fun `reserved test domains are recognised and real ones are not`() {
        listOf(
            "referee-e2e-sample-1@example.org",
            "a@example.com",
            "a@EXAMPLE.NET",
            "a@sub.example.com",
            "a@host.example",
            "a@foo.test",
            "a@foo.invalid",
            "a@localhost",
        ).forEach { assertThat(isReservedTestAddress(it)).describedAs(it).isTrue() }

        listOf(
            "someone@communitytechaid.org.uk",
            "a@gmail.com",
            "a@example.co.uk",
            "a@myexample.org",
            "a@testing.org",
        ).forEach { assertThat(isReservedTestAddress(it)).describedAs(it).isFalse() }
    }

    @Test
    fun `an email whose only recipient is on example dot org is not sent`() {
        val msg = createEmail("referee-e2e-sample-1@example.org", mail.address, "Request received", "body")
        msg.addRecipient(RecipientType.BCC, InternetAddress("records@communitytechaid.org.uk"))

        val result = mail.sendMessage(msg)

        assertThat(result).isNull()
        assertThat(sent).isEmpty()
    }

    @Test
    fun `reserved recipients are dropped and the real ones still get the email`() {
        val msg = createEmail("staff@communitytechaid.org.uk", mail.address, "Digest", "body")
        msg.addRecipient(RecipientType.TO, InternetAddress("e2e@example.org"))

        mail.sendMessage(msg)

        assertThat(sent).hasSize(1)
        assertThat(msg.getRecipients(RecipientType.TO).map { (it as InternetAddress).address })
            .containsExactly("staff@communitytechaid.org.uk")
    }

    @Test
    fun `an email to a real address is sent unchanged`() {
        val msg = createEmail("someone@communitytechaid.org.uk", mail.address, "Hello", "body")

        mail.sendMessage(msg)

        assertThat(sent).hasSize(1)
    }

    /** Mockito's matcher returns null, which Kotlin's non-null parameter would reject. */
    private fun anyGmailMessage(): Message = Mockito.any(Message::class.java) ?: Message()
}
