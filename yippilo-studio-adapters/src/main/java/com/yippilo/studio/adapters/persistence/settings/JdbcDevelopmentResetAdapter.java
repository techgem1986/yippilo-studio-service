package com.yippilo.studio.adapters.persistence.settings;

import com.yippilo.studio.application.media.port.ObjectStorageException;
import com.yippilo.studio.application.media.port.ObjectStoragePort;
import com.yippilo.studio.application.settings.port.DevelopmentResetPort;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Development/test workspace reset (T072): removes workspace content and operational rows (keeping
 * the workspace, its members/projects and the audit trail) and deletes the workspace object-storage
 * prefix. Only reachable through the dev-profile guarded reset endpoint.
 */
@Repository
public class JdbcDevelopmentResetAdapter implements DevelopmentResetPort {

  /**
   * Deletes workspace content child-first. Tables without a {@code workspace_id} column are reached
   * through their parent; the workspace itself, its projects, members and the audit trail stay.
   */
  private static final List<String> STATEMENTS =
      List.of(
          "DELETE FROM publishing_attempts WHERE job_id IN (SELECT id FROM publishing_jobs WHERE workspace_id = ?)",
          "DELETE FROM engagement_snapshots WHERE workspace_id = ?",
          "DELETE FROM publishing_jobs WHERE workspace_id = ?",
          "DELETE FROM social_accounts WHERE workspace_id = ?",
          "DELETE FROM oauth_states WHERE workspace_id = ?",
          "DELETE FROM media_delivery_config WHERE workspace_id = ?",
          "DELETE FROM automation_runs WHERE workspace_id = ?",
          "DELETE FROM automation_configs WHERE workspace_id = ?",
          "DELETE FROM video_renders WHERE workspace_id = ?",
          "DELETE FROM video_scenes WHERE project_id IN (SELECT id FROM video_projects WHERE workspace_id = ?)",
          "DELETE FROM video_projects WHERE workspace_id = ?",
          "DELETE FROM media_asset_versions WHERE asset_id IN (SELECT id FROM media_assets WHERE workspace_id = ?)",
          "DELETE FROM media_assets WHERE workspace_id = ?",
          "DELETE FROM script_versions WHERE script_id IN (SELECT id FROM scripts WHERE workspace_id = ?)",
          "DELETE FROM scripts WHERE workspace_id = ?",
          "DELETE FROM topics WHERE workspace_id = ?",
          "DELETE FROM prompt_versions WHERE template_id IN (SELECT id FROM prompt_templates WHERE workspace_id = ?)",
          "DELETE FROM prompt_templates WHERE workspace_id = ?",
          "DELETE FROM content_series WHERE workspace_id = ?",
          "DELETE FROM niches WHERE workspace_id = ?",
          "DELETE FROM background_jobs WHERE workspace_id = ?",
          "DELETE FROM notifications WHERE workspace_id = ?",
          "DELETE FROM generation_usage WHERE workspace_id = ?",
          "DELETE FROM spend_reservations WHERE workspace_id = ?",
          "DELETE FROM budget_limits WHERE workspace_id = ?",
          "DELETE FROM provider_balance_snapshots WHERE workspace_id = ?",
          "DELETE FROM task_model_mappings WHERE workspace_id = ?",
          "DELETE FROM provider_credentials WHERE workspace_id = ?",
          "DELETE FROM reconciliation_entries WHERE workspace_id = ?",
          "DELETE FROM credit_transactions WHERE workspace_id = ?",
          "DELETE FROM billing_accounts WHERE workspace_id = ?");

  private final JdbcClient jdbc;
  private final ObjectStoragePort objectStorage;

  public JdbcDevelopmentResetAdapter(JdbcClient jdbc, ObjectStoragePort objectStorage) {
    this.jdbc = jdbc;
    this.objectStorage = objectStorage;
  }

  @Override
  @Transactional
  public ResetSummary resetWorkspace(java.util.UUID workspaceId) {
    int deletedRows = 0;
    for (String statement : STATEMENTS) {
      deletedRows += jdbc.sql(statement).param(workspaceId).update();
    }
    int deletedObjects;
    try {
      deletedObjects = objectStorage.deletePrefix("workspaces/" + workspaceId + "/");
    } catch (ObjectStorageException exception) {
      deletedObjects = 0;
    }
    return new ResetSummary(deletedRows, deletedObjects);
  }
}
