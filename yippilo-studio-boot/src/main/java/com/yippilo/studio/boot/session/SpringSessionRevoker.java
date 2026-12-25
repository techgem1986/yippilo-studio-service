package com.yippilo.studio.boot.session;

import com.yippilo.studio.application.identity.port.AuthSessionRevoker;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.stereotype.Component;

/**
 * Revokes database-backed sessions by principal name (email) after credential changes. The worker
 * role has no web/session infrastructure, so the repository is resolved optionally.
 */
@Component
public class SpringSessionRevoker implements AuthSessionRevoker {

  private final ObjectProvider<FindByIndexNameSessionRepository<?>> sessions;

  public SpringSessionRevoker(ObjectProvider<FindByIndexNameSessionRepository<?>> sessions) {
    this.sessions = sessions;
  }

  @Override
  public void revokeAllForUser(String email) {
    FindByIndexNameSessionRepository<?> repository = sessions.getIfAvailable();
    if (repository != null) {
      repository.findByPrincipalName(email).keySet().forEach(repository::deleteById);
    }
  }
}
