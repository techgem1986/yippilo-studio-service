package com.yippilo.studio.adapters.security;

import com.yippilo.studio.application.shared.port.PasswordHasher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/** Password hashing adapter backed by Spring Security's delegating encoder (BCrypt default). */
@Component
public class SpringPasswordHasher implements PasswordHasher {

  private final PasswordEncoder encoder;

  public SpringPasswordHasher(PasswordEncoder encoder) {
    this.encoder = encoder;
  }

  @Override
  public String hash(String rawPassword) {
    return encoder.encode(rawPassword);
  }

  @Override
  public boolean matches(String rawPassword, String encodedPassword) {
    if (rawPassword == null || encodedPassword == null) {
      return false;
    }
    try {
      return encoder.matches(rawPassword, encodedPassword);
    } catch (IllegalArgumentException malformedHash) {
      return false;
    }
  }
}
