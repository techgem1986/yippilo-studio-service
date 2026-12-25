package com.yippilo.studio.application.shared.port;

/** Hashes and verifies user passwords (BCrypt via the adapters module). */
public interface PasswordHasher {

  String hash(String rawPassword);

  boolean matches(String rawPassword, String encodedPassword);
}
