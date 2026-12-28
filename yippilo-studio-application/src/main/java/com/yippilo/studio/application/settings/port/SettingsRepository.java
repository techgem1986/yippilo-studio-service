package com.yippilo.studio.application.settings.port;

import java.util.Optional;

/** Persistence port for runtime settings overrides stored in {@code system_settings}. */
public interface SettingsRepository {

  Optional<String> find(String key);

  void save(String key, String jsonValue);
}
