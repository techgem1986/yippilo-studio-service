package com.yippilo.studio.application.content.port;

import com.yippilo.studio.domain.content.PromptTemplate;
import com.yippilo.studio.domain.content.PromptTemplateVersion;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PromptTemplateRepository {

  List<PromptTemplate> listByWorkspace(UUID workspaceId);

  Optional<PromptTemplate> findByWorkspaceAndKey(UUID workspaceId, String templateKey);

  Optional<PromptTemplate> findByWorkspaceAndKeyForUpdate(UUID workspaceId, String templateKey);

  /**
   * Inserts a template together with its first version when the workspace has no template with that
   * key yet; returns false when the key already exists (no changes made).
   */
  boolean insertWithFirstVersionIfAbsent(PromptTemplate template, PromptTemplateVersion version);

  void insert(PromptTemplate template);

  void updateActiveVersion(UUID id, int activeVersion, Instant now);

  void insertVersion(PromptTemplateVersion version);

  List<PromptTemplateVersion> listVersions(UUID templateId);

  Optional<PromptTemplateVersion> findVersion(UUID templateId, int version);
}
