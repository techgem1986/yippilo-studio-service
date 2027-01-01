package com.yippilo.studio.application.content;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.yippilo.studio.application.content.port.PromptTemplateRepository;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.content.PromptKind;
import com.yippilo.studio.domain.content.PromptTemplate;
import com.yippilo.studio.domain.content.PromptTemplateVersion;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * A built-in prompt that changes wording must reach the users who never edited it while leaving
 * every customised template exactly as the creator wrote it (T006, REQ-VQ-11).
 */
class PromptTemplateServiceUpgradeTest {

  private static final Instant NOW = Instant.parse("2027-01-01T09:00:00Z");
  private static final UUID USER_ID = UUID.randomUUID();
  private static final UUID TEMPLATE_ID = UUID.randomUUID();

  private PromptTemplateRepository repository;
  private IdGenerator idGenerator;
  private PromptTemplateService service;

  @BeforeEach
  void setUp() {
    repository = mock(PromptTemplateRepository.class);
    idGenerator = mock(IdGenerator.class);
    when(idGenerator.nextId()).thenReturn(UUID.randomUUID());
    when(repository.listByUser(USER_ID)).thenReturn(java.util.List.of());
    TransactionRunner transactions =
        new TransactionRunner() {
          @Override
          public <T> T inTransaction(Supplier<T> work) {
            return work.get();
          }
        };
    service =
        new PromptTemplateService(
            repository,
            mock(AuditPort.class),
            transactions,
            idGenerator,
            Clock.fixed(NOW, ZoneOffset.UTC));
  }

  private PromptTemplate template(int activeVersion) {
    return new PromptTemplate(
        TEMPLATE_ID,
        USER_ID,
        BuiltinPrompts.SCRIPT_KEY,
        PromptKind.SCRIPT,
        activeVersion,
        NOW,
        NOW);
  }

  private void seededWithActiveContent(String content) {
    when(repository.findByUserAndKey(USER_ID, BuiltinPrompts.SCRIPT_KEY))
        .thenReturn(Optional.of(template(1)));
    when(repository.findVersion(TEMPLATE_ID, 1))
        .thenReturn(
            Optional.of(
                new PromptTemplateVersion(UUID.randomUUID(), TEMPLATE_ID, 1, content, null, NOW)));
  }

  @Test
  void movesAnUnmodifiedSeededTemplateToTheCurrentBuiltIn() {
    String previousBuiltin = BuiltinPrompts.previousContents(BuiltinPrompts.SCRIPT_KEY).get(0);
    seededWithActiveContent(previousBuiltin);
    when(repository.findByUserAndKeyForUpdate(USER_ID, BuiltinPrompts.SCRIPT_KEY))
        .thenReturn(Optional.of(template(1)));

    service.list(USER_ID, USER_ID);

    verify(repository).updateActiveVersion(eq(TEMPLATE_ID), eq(2), any());
    verify(repository)
        .insertVersion(
            org.mockito.ArgumentMatchers.argThat(version ->
                version.version() == 2
                    && version.content().equals(BuiltinPrompts.script().content())));
  }

  @Test
  void neverOverwritesATemplateTheCreatorEdited() {
    seededWithActiveContent("My own script prompt, please keep it exactly as written.");
    when(repository.findByUserAndKeyForUpdate(USER_ID, BuiltinPrompts.SCRIPT_KEY))
        .thenReturn(Optional.of(template(1)));

    service.list(USER_ID, USER_ID);

    verify(repository, never()).updateActiveVersion(any(), anyInt(), any());
    verify(repository, never()).insertVersion(any());
  }

  @Test
  void leavesATemplateAlreadyOnTheCurrentBuiltInAlone() {
    seededWithActiveContent(BuiltinPrompts.script().content());
    when(repository.findByUserAndKeyForUpdate(USER_ID, BuiltinPrompts.SCRIPT_KEY))
        .thenReturn(Optional.of(template(1)));

    service.list(USER_ID, USER_ID);

    verify(repository, never()).updateActiveVersion(any(), anyInt(), any());
    verify(repository, never()).insertVersion(any());
  }
}
