package com.yippilo.studio.application.content;

import com.yippilo.studio.application.content.port.PromptTemplateRepository;
import com.yippilo.studio.application.shared.ApplicationException;
import com.yippilo.studio.application.shared.port.AuditEntry;
import com.yippilo.studio.application.shared.port.AuditPort;
import com.yippilo.studio.application.shared.port.IdGenerator;
import com.yippilo.studio.application.shared.port.TransactionRunner;
import com.yippilo.studio.application.workspace.WorkspaceService;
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
 * per workspace and every change appends an immutable version; generation use cases always resolve
 * the active version so prompt evolution is auditable.
 */
public final class PromptTemplateService {

  /** Template with its active content and full version history. */
  public record View(
      PromptTemplate template, String content, List<PromptTemplateVersion> versions) {}

  private final PromptTemplateRepository templateRepository;
  private final WorkspaceService workspaceService;
  private final AuditPort auditPort;
  private final TransactionRunner transactions;
  private final IdGenerator idGenerator;
  private final Clock clock;

  public PromptTemplateService(
      PromptTemplateRepository templateRepository,
      WorkspaceService workspaceService,
      AuditPort auditPort,
      TransactionRunner transactions,
      IdGenerator idGenerator,
      Clock clock) {
    this.templateRepository = templateRepository;
    this.workspaceService = workspaceService;
    this.auditPort = auditPort;
    this.transactions = transactions;
    this.idGenerator = idGenerator;
    this.clock = clock;
  }

  public List<View> list(UUID actorUserId, UUID workspaceId) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
    ensureDefaults(workspaceId);
    return templateRepository.listByWorkspace(workspaceId).stream().map(this::toView).toList();
  }

  /** Creates a template or appends a new active version when the key already exists. */
  public View createOrVersion(
      UUID actorUserId, UUID workspaceId, String templateKey, String kindValue, String content) {
    ContentAccess.requireMember(workspaceService, workspaceId, actorUserId);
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
        () -> persistVersion(actorUserId, workspaceId, templateKey, kind, content, now));
  }

  private View persistVersion(
      UUID actorUserId,
      UUID workspaceId,
      String templateKey,
      PromptKind kind,
      String content,
      Instant now) {
    Optional<PromptTemplate> existing =
        templateRepository.findByWorkspaceAndKeyForUpdate(workspaceId, templateKey);
    if (existing.isEmpty()) {
      PromptTemplate created;
      try {
        created =
            new PromptTemplate(idGenerator.nextId(), workspaceId, templateKey, kind, 1, now, now);
      } catch (IllegalArgumentException exception) {
        throw ContentErrors.invalid("INVALID_PROMPT_TEMPLATE", exception);
      }
      PromptTemplateVersion first =
          new PromptTemplateVersion(
              idGenerator.nextId(), created.id(), 1, content, actorUserId, now);
      templateRepository.insert(created);
      templateRepository.insertVersion(first);
      audit(
          workspaceId,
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
        workspaceId,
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
  public String resolveContent(UUID workspaceId, String builtinKey) {
    BuiltinPrompts.Builtin builtin =
        BuiltinPrompts.byKey(builtinKey)
            .orElseThrow(() ->
                ApplicationException.serviceUnavailable(
                    "PROMPT_TEMPLATE_UNKNOWN", "Unknown built-in prompt template: " + builtinKey));
    ensureDefault(workspaceId, builtin);
    PromptTemplate template =
        templateRepository
            .findByWorkspaceAndKey(workspaceId, builtinKey)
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

  private void ensureDefaults(UUID workspaceId) {
    for (BuiltinPrompts.Builtin builtin : BuiltinPrompts.all()) {
      ensureDefault(workspaceId, builtin);
    }
  }

  private void ensureDefault(UUID workspaceId, BuiltinPrompts.Builtin builtin) {
    Instant now = clock.instant();
    transactions.inTransaction(() -> {
      PromptTemplate template =
          new PromptTemplate(
              idGenerator.nextId(),
              workspaceId,
              builtin.templateKey(),
              builtin.kind(),
              1,
              now,
              now);
      PromptTemplateVersion version =
          new PromptTemplateVersion(
              idGenerator.nextId(), template.id(), 1, builtin.content(), null, now);
      return templateRepository.insertWithFirstVersionIfAbsent(template, version);
    });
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
      UUID workspaceId,
      UUID actorUserId,
      String action,
      UUID templateId,
      Map<String, Object> detail) {
    auditPort.record(
        new AuditEntry(
            workspaceId, actorUserId, action, "prompt_template", templateId.toString(), detail));
  }
}
