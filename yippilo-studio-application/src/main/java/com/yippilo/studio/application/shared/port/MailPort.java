package com.yippilo.studio.application.shared.port;

/** Outbound email boundary; local profiles capture messages instead of sending them. */
public interface MailPort {

  void send(MailMessage message);
}
