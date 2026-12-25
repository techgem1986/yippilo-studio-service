package com.yippilo.studio.application.shared.port;

/** Email payload. Bodies may contain one-time tokens and must never be logged verbatim. */
public record MailMessage(String to, String subject, String text) {}
