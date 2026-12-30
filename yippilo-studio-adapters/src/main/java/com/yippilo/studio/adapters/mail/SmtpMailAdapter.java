package com.yippilo.studio.adapters.mail;

import com.yippilo.studio.application.shared.port.MailMessage;
import com.yippilo.studio.application.shared.port.MailPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * SMTP-backed {@link MailPort} enabled when {@code yippilo.mail.enabled=true} (env {@code
 * MAIL_ENABLED=true}). Works with Mailpit ({@code --profile mail}) locally or any standard SMTP
 * relay in production. Message bodies and tokens are never logged.
 */
@Component
@ConditionalOnProperty(name = "yippilo.mail.enabled", havingValue = "true")
public class SmtpMailAdapter implements MailPort {

  private static final Logger log = LoggerFactory.getLogger(SmtpMailAdapter.class);

  private final JavaMailSender mailSender;
  private final String from;

  public SmtpMailAdapter(
      JavaMailSender mailSender,
      @Value("${yippilo.mail.from:no-reply@yippilo.local}") String from) {
    this.mailSender = mailSender;
    this.from = from == null || from.isBlank() ? "no-reply@yippilo.local" : from.trim();
  }

  @Override
  public void send(MailMessage message) {
    SimpleMailMessage mail = new SimpleMailMessage();
    mail.setFrom(from);
    mail.setTo(message.to());
    mail.setSubject(message.subject());
    mail.setText(message.text());
    mailSender.send(mail);
    log.info("Sent SMTP mail message to {} with subject '{}'", message.to(), message.subject());
  }
}
