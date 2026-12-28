package com.yippilo.studio.adapters.persistence.settings;

import com.yippilo.studio.application.settings.port.SettingsRepository;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Runtime settings overrides stored as JSONB in {@code system_settings}. */
@Repository
public class JdbcSettingsRepository implements SettingsRepository {

  private final JdbcClient jdbc;

  public JdbcSettingsRepository(JdbcClient jdbc) {
    this.jdbc = jdbc;
  }

  @Override
  public Optional<String> find(String key) {
    return jdbc.sql("SELECT setting_value::text FROM system_settings WHERE setting_key = ?")
        .param(key)
        .query(String.class)
        .optional();
  }

  @Override
  public void save(String key, String jsonValue) {
    jdbc.sql(
            "INSERT INTO system_settings (setting_key, setting_value, updated_at)"
                + " VALUES (?, ?::jsonb, now()) ON CONFLICT (setting_key) DO UPDATE"
                + " SET setting_value = EXCLUDED.setting_value, updated_at = now()")
        .params(key, jsonValue)
        .update();
  }
}
