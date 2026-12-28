package com.yippilo.studio.adapters.persistence.workspace;

import com.yippilo.studio.application.workspace.port.WorkspaceExportPort;
import java.math.BigDecimal;
import java.time.temporal.TemporalAccessor;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * Portable workspace export (FR-WS-005, T071). Every section selects explicit, non-secret columns:
 * provider credentials, OAuth tokens, encrypted ciphertext and password hashes never appear.
 */
@Repository
public class JdbcWorkspaceExportAdapter implements WorkspaceExportPort {

  private final JdbcClient jdbc;

  public JdbcWorkspaceExportAdapter(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Map<String, Object> exportDocument(UUID workspaceId) {
    Map<String, Object> document = new LinkedHashMap<>();
    document.put("exportVersion", 1);
    document.put("workspaceId", workspaceId.toString());
    document.put(
        "workspace",
        rows(
            "SELECT name, timezone, currency, created_at FROM workspaces WHERE id = ?",
            workspaceId));
    document.put(
        "projects",
        rows(
            "SELECT id, name, created_at FROM projects WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "series",
        rows(
            "SELECT id, project_id, name, niche_id, language, tone, audience, target_duration_seconds, aspect_ratio, visual_style, narration_voice, automation_enabled, approval_mode, schedule, budget, created_at FROM content_series WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "topics",
        rows(
            "SELECT id, series_id, title, angle, score, status, created_at FROM topics WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "scripts",
        rows(
            "SELECT id, series_id, topic_id, title, body, version, status, word_count, estimated_duration_seconds, created_at FROM scripts WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "mediaAssets",
        rows(
            "SELECT id, kind, label, prompt, source, licensing, attribution, content_type, size_bytes, series_id, script_id, scene_id, created_at FROM media_assets WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "videoProjects",
        rows(
            "SELECT id, series_id, script_id, title, production_status, aspect_ratio, resolution, fps, created_at FROM video_projects WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "videoScenes",
        rows(
            "SELECT s.id, s.project_id, s.scene_number, s.visual_type, s.asset_id, s.duration_seconds, s.subtitle, s.narration FROM video_scenes s JOIN video_projects p ON p.id = s.project_id WHERE p.workspace_id = ? ORDER BY s.project_id, s.scene_number",
            workspaceId));
    document.put(
        "videoRenders",
        rows(
            "SELECT id, project_id, version, status, quality, resolution, duration_seconds, output_size_bytes, created_at FROM video_renders WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "socialAccounts",
        rows(
            "SELECT id, platform, external_account_id, account_name, account_type, authorization_status, token_expires_at, created_at FROM social_accounts WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "publishingJobs",
        rows(
            "SELECT id, video_project_id, social_account_id, platform, scheduled_at, status, approval_status, external_post_id, retry_count, title, caption, privacy, published_at, created_at FROM publishing_jobs WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "automationConfigs",
        rows(
            "SELECT id, series_id, enabled, paused, frequency, time_of_day, days_of_week, timezone, destinations, auto_publish, script_approval, video_approval, publishing_approval, budget, next_run_at, last_run_at, created_at FROM automation_configs WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    document.put(
        "automationRuns",
        rows(
            "SELECT id, config_id, series_id, scheduled_for, \"trigger\", outcome, stage, produced_script_id, produced_video_id, note, started_at, finished_at FROM automation_runs WHERE workspace_id = ? ORDER BY started_at",
            workspaceId));
    document.put(
        "budgets",
        rows(
            "SELECT id, scope, target_id, period, amount, currency FROM budget_limits WHERE workspace_id = ? ORDER BY scope",
            workspaceId));
    document.put(
        "billingTransactions",
        rows(
            "SELECT id, ledger, transaction_type, amount, currency, reference_id, description, created_at FROM credit_transactions WHERE workspace_id = ? ORDER BY created_at",
            workspaceId));
    return document;
  }

  private List<Map<String, Object>> rows(String sql, UUID workspaceId) {
    List<Map<String, Object>> source = jdbc.sql(sql).param(workspaceId).query().listOfRows();
    List<Map<String, Object>> normalized = new ArrayList<>(source.size());
    for (Map<String, Object> row : source) {
      Map<String, Object> clean = new LinkedHashMap<>();
      for (Map.Entry<String, Object> entry : row.entrySet()) {
        Object value = entry.getValue();
        if (value == null) {
          clean.put(entry.getKey(), null);
        } else if (value instanceof UUID id) {
          clean.put(entry.getKey(), id.toString());
        } else if (value instanceof TemporalAccessor || value instanceof BigDecimal) {
          clean.put(entry.getKey(), value.toString());
        } else {
          clean.put(entry.getKey(), value);
        }
      }
      normalized.add(clean);
    }
    return normalized;
  }
}
