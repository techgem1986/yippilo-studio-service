package com.yippilo.studio.application.content;

import com.yippilo.studio.application.content.port.PromptTemplateRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.domain.content.PromptKind;
import com.yippilo.studio.domain.content.PromptTemplate;
import com.yippilo.studio.domain.content.PromptTemplateVersion;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Versioned prompt template maintenance and resolution (FR-CONT-011). Built-in templates are seeded
 * per user and every change appends an immutable version; generation use cases always resolve the
 * active version so prompt evolution is auditable.
 */
public final class PromptTemplateService {

  /** Template with its active content and full version history. */
  public record View(
      PromptTemplate template, String content, List<PromptTemplateVersion> versions) {}

  private final PromptTemplateRepository templateRepository;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public PromptTemplateService(
      PromptTemplateRepository templateRepository,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.templateRepository = templateRepository;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<View> list(UUID actorUserId, UUID userId) {
    ContentAccess.requireOwner(userId, actorUserId);
    ensureDefaults(userId);
    return templateRepository.listByUser(userId).stream().map(this::toView).toList();
  }

  /** Creates a template or appends a new active version when the key already exists. */
  public View createOrVersion(
      UUID actorUserId, UUID userId, String templateKey, String kindValue, String content) {
    ContentAccess.requireOwner(userId, actorUserId);
    PromptKind kind;
    try {
      kind = PromptKind.parse(kindValue);
      if (content == null || content.isBlank() || content.length() > 20000) {
        throw new IllegalArgumentException("content must be 1..20000 characters");
      }
    } catch (IllegalArgumentException exception) {
      throw ContentErrors.invalid("INVALID_PROMPT_TEMPLATE", exception);
    }
    Instant now = clock.instant();
    return transactions.inTransaction(
        () -> persistVersion(actorUserId, userId, templateKey, kind, content, now));
  }

  private View persistVersion(
      UUID actorUserId,
      UUID userId,
      String templateKey,
      PromptKind kind,
      String content,
      Instant now) {
    Optional<PromptTemplate> existing =
        templateRepository.findByUserAndKeyForUpdate(userId, templateKey);
    if (existing.isEmpty()) {
      PromptTemplate created;
      try {
        created = new PromptTemplate(idGenerator.nextId(), userId, templateKey, kind, 1, now, now);
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_PROMPT_TEMPLATE", exception);
      }
      PromptTemplateVersion first =
          new PromptTemplateVersion(
              idGenerator.nextId(), created.id(), 1, content, actorUserId, now);
      templateRepository.insert(created);
      templateRepository.insertVersion(first);
      audit(
          userId,
          actorUserId,
          "PROMPT_TEMPLATE_CREATED",
          created.id(),
          Map.of("templateKey", created.templateKey(), "kind", kind.name(), "version", 1));
      return new View(created, content, List.of(first));
    }
    PromptTemplate current = existing.get();
    if (current.kind() != kind) {
      throw ApplicationException.validation(
          "PROMPT_KIND_MISMATCH",
          "Template " + templateKey + " is a " + current.kind() + " template.");
    }
    int nextVersion = current.activeVersion() + 1;
    PromptTemplateVersion next =
        new PromptTemplateVersion(
            idGenerator.nextId(), current.id(), nextVersion, content, actorUserId, now);
    templateRepository.updateActiveVersion(current.id(), nextVersion, now);
    templateRepository.insertVersion(next);
    audit(
        userId,
        actorUserId,
        "PROMPT_TEMPLATE_VERSION_CREATED",
        current.id(),
        Map.of("templateKey", current.templateKey(), "version", nextVersion));
    return new View(
        current.withActiveVersion(nextVersion, now),
        content,
        templateRepository.listVersions(current.id()));
  }

  /** Resolves the active content for a built-in template key, seeding the default if needed. */
  public String resolveContent(UUID userId, String builtinKey) {
    BuiltinPrompts.Builtin builtin =
        BuiltinPrompts.byKey(builtinKey)
            .orElseThrow(() ->
                ApplicationException.serviceUnavailable(
                    "PROMPT_TEMPLATE_UNKNOWN", "Unknown built-in prompt template: " + builtinKey));
    ensureDefault(userId, builtin);
    PromptTemplate template =
        templateRepository
            .findByUserAndKey(userId, builtinKey)
            .orElseThrow(() ->
                ApplicationException.serviceUnavailable(
                    "PROMPT_TEMPLATE_MISSING",
                    "Prompt template " + builtinKey + " is not configured."));
    return templateRepository
        .findVersion(template.id(), template.activeVersion())
        .map(PromptTemplateVersion::content)
        .orElseThrow(() ->
            ApplicationException.serviceUnavailable(
                "PROMPT_TEMPLATE_MISSING",
                "The active version of prompt template " + builtinKey + " is missing."));
  }

  private void ensureDefaults(UUID userId) {
    for (BuiltinPrompts.Builtin builtin : BuiltinPrompts.all()) {
      ensureDefault(userId, builtin);
    }
  }

  private void ensureDefault(UUID userId, BuiltinPrompts.Builtin builtin) {
    Instant now = clock.instant();
    transactions.inTransaction(() -> {
      PromptTemplate template =
          new PromptTemplate(
              idGenerator.nextId(), userId, builtin.templateKey(), builtin.kind(), 1, now, now);
      PromptTemplateVersion version =
          new PromptTemplateVersion(
              idGenerator.nextId(), template.id(), 1, builtin.content(), null, now);
      return templateRepository.insertWithFirstVersionIfAbsent(template, version);
    });
    upgradeUnmodifiedBuiltin(userId, builtin, now);
  }

  /**
   * Moves a seeded built-in template to its current wording, but only when the active version is
   * still verbatim (whitespace-normalised) one of the built-in contents that shipped before it — a
   * creator's own edit is never overwritten, and a template that already carries the current
   * wording is left alone (REQ-VQ-11, T006).
   */
  private void upgradeUnmodifiedBuiltin(UUID userId, BuiltinPrompts.Builtin builtin, Instant now) {
    List<String> previous = BuiltinPrompts.previousContents(builtin.templateKey());
    if (previous.isEmpty()) {
      return;
    }
    PromptTemplate template =
        templateRepository.findByUserAndKey(userId, builtin.templateKey()).orElse(null);
    if (template == null) {
      return;
    }
    String active =
        templateRepository
            .findVersion(template.id(), template.activeVersion())
            .map(PromptTemplateVersion::content)
            .orElse("");
    String normalisedActive = BuiltinPrompts.normalise(active);
    String normalisedCurrent = BuiltinPrompts.normalise(builtin.content());
    if (normalisedActive.equals(normalisedCurrent)) {
      return;
    }
    boolean unmodifiedSeeded =
        previous.stream().map(BuiltinPrompts::normalise).anyMatch(normalisedActive::equals);
    if (!unmodifiedSeeded) {
      return;
    }
    transactions.inTransaction(() ->
        persistVersion(
            null, userId, builtin.templateKey(), builtin.kind(), builtin.content(), now));
  }

  private View toView(PromptTemplate template) {
    String content =
        templateRepository
            .findVersion(template.id(), template.activeVersion())
            .map(PromptTemplateVersion::content)
            .orElse("");
    return new View(template, content, templateRepository.listVersions(template.id()));
  }

  private void audit(
      UUID userId, UUID actorUserId, String action, UUID templateId, Map<String, Object> detail) {
    auditPort.record(
        new AuditEntry(
            userId, actorUserId, action, "prompt_template", templateId.toString(), detail));
  }
}
