package com.yippilo.studio.application.social.port;

import java.util.List;
import java.util.Optional;

/**
 * Persistence port for platform-level OAuth developer app credentials ({@code social_oauth_apps}).
 */
public interface SocialOAuthAppRepository {

  List<SocialOAuthApp> findAll();

  Optional<SocialOAuthApp> findByProvider(String provider);

  SocialOAuthApp upsert(SocialOAuthApp app);

  void deleteByProvider(String provider);
}
