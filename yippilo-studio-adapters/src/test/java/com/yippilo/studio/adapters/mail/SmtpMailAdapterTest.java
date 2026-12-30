package com.yippilo.studio.adapters.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import com.yippilo.studio.application.shared.port.MailMessage;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

class SmtpMailAdapterTest {

  @Test
  void sendsPlainTextMessageWithConfiguredFromAddress() {
    JavaMailSender sender = mock(JavaMailSender.class);
    SmtpMailAdapter adapter = new SmtpMailAdapter(sender, "studio@yippilo.local");

    adapter.send(new MailMessage("user@example.com", "Verify email", "Token: secret-123"));

    ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(sender).send(captor.capture());
    SimpleMailMessage sent = captor.getValue();
    assertThat(sent.getFrom()).isEqualTo("studio@yippilo.local");
    assertThat(sent.getTo()).containsExactly("user@example.com");
    assertThat(sent.getSubject()).isEqualTo("Verify email");
    assertThat(sent.getText()).isEqualTo("Token: secret-123");
  }

  @Test
  void fallsBackToDefaultFromWhenBlankAndPropagatesFailures() {
    JavaMailSender sender = mock(JavaMailSender.class);
    doThrow(new MailSendException("SMTP unavailable"))
        .when(sender)
        .send(org.mockito.ArgumentMatchers.any(SimpleMailMessage.class));
    SmtpMailAdapter adapter = new SmtpMailAdapter(sender, "   ");

    assertThatThrownBy(
            () -> adapter.send(new MailMessage("user@example.com", "Reset", "Reset body")))
        .isInstanceOf(MailSendException.class)
        .hasMessageContaining("SMTP unavailable");

    ArgumentCaptor<SimpleMailMessage> captor = ArgumentCaptor.forClass(SimpleMailMessage.class);
    verify(sender).send(captor.capture());
    assertThat(captor.getValue().getFrom()).isEqualTo("no-reply@yippilo.local");
  }
}
