package com.yippilo.studio.adapters.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yippilo.studio.application.shared.port.MailMessage;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CapturingMailAdapterTest {

  @TempDir Path tempDir;

  @Test
  void persistsRecoveryMessageForLocalAccess() throws Exception {
    CapturingMailAdapter adapter = new CapturingMailAdapter(tempDir.resolve("mail").toString());
    adapter.send(new MailMessage("user@example.test", "Reset", "One-time token"));
    try (var files = Files.list(tempDir.resolve("mail"))) {
      Path message = files.findFirst().orElseThrow();
      assertThat(Files.readString(message)).contains("user@example.test", "One-time token");
    }
  }

  @Test
  void reportsCaptureFailure() throws Exception {
    Path file = Files.createFile(tempDir.resolve("not-a-directory"));
    CapturingMailAdapter adapter = new CapturingMailAdapter(file.toString());
    assertThatThrownBy(() -> adapter.send(new MailMessage("user@example.test", "Reset", "token")))
        .isInstanceOf(UncheckedIOException.class);
  }
}
