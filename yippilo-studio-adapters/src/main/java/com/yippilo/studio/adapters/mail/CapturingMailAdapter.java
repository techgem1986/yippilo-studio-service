package com.yippilo.studio.adapters.mail;

import com.yippilo.studio.application.shared.port.MailMessage;
import com.yippilo.studio.application.shared.port.MailPort;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Local capture mail adapter. Messages are kept in memory for tests and optionally written to a
 * capture directory; message bodies (which carry one-time tokens) are never logged.
 */
@Component
public class CapturingMailAdapter implements MailPort {

  private static final Logger log = LoggerFactory.getLogger(CapturingMailAdapter.class);

  private final List<MailMessage> captured = new CopyOnWriteArrayList<>();
  private final Path captureDir;

  public CapturingMailAdapter(@Value("${yippilo.mail.capture-dir:}") String captureDir) {
    this.captureDir =
        captureDir == null || captureDir.isBlank() ? null : Path.of(captureDir.trim());
  }

  @Override
  public void send(MailMessage message) {
    captured.add(message);
    if (captureDir != null) {
      try {
        Files.createDirectories(captureDir);
        Path file = captureDir.resolve("mail-" + UUID.randomUUID() + ".txt");
        String body =
            "To: "
                + message.to()
                + System.lineSeparator()
                + "Subject: "
                + message.subject()
                + System.lineSeparator()
                + System.lineSeparator()
                + message.text()
                + System.lineSeparator();
        Files.writeString(file, body, StandardCharsets.UTF_8);
      } catch (IOException exception) {
        log.warn("Could not persist captured mail message: {}", exception.getMessage());
      }
    }
    log.info("Captured mail message for {} with subject '{}'", message.to(), message.subject());
  }

  public List<MailMessage> captured() {
    return List.copyOf(captured);
  }

  public void clear() {
    captured.clear();
  }
}
