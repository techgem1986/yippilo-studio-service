package com.yippilo.studio.api.security;

import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseToken;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Service;

/**
 * Verifies Firebase ID tokens issued by the client-side Firebase SDK: signature, expiry and
 * project. Disabled users are blocked by the application's own account status.
 */
@Service
public class FirebaseTokenService implements InitializingBean {

  private final FirebaseProperties properties;

  private FirebaseAuth firebaseAuth;
  private FirebaseApp firebaseApp;

  public FirebaseTokenService(FirebaseProperties properties) {
    this.properties = properties;
  }

  @Override
  public void afterPropertiesSet() {
    if (!properties.enabled()) {
      return;
    }
    if (properties.projectId() == null || properties.projectId().isBlank()) {
      throw new IllegalStateException("Firebase is enabled but firebase.project-id is not configured.");
    }
    try {
      // The Admin SDK insists on credentials, but ID token verification never sends them.
      FirebaseOptions options =
          FirebaseOptions.builder()
              .setProjectId(properties.projectId())
              .setCredentials(GoogleCredentials.create(new AccessToken("unused", null)))
              .build();
      this.firebaseApp = FirebaseApp.initializeApp(options, "yippilo-auth");
      this.firebaseAuth = FirebaseAuth.getInstance(firebaseApp);
    } catch (Exception ex) {
      throw new IllegalStateException("Failed to initialize Firebase Admin SDK", ex);
    }
  }

  @PreDestroy
  public void destroy() {
    if (firebaseApp != null) {
      firebaseApp.delete();
    }
  }

  /**
   * Verifies a Firebase ID token and returns the decoded token. Throws {@link
   * FirebaseTokenVerificationException} if the token is invalid, expired, or Firebase is not
   * configured.
   */
  public FirebaseToken verifyIdToken(String idToken) {
    if (firebaseAuth == null) {
      throw new FirebaseTokenVerificationException("FIREBASE_NOT_CONFIGURED", "Firebase authentication is not configured.");
    }
    if (idToken == null || idToken.isBlank()) {
      throw new FirebaseTokenVerificationException("INVALID_TOKEN", "ID token is required.");
    }
    try {
      return firebaseAuth.verifyIdToken(idToken);
    } catch (com.google.firebase.auth.FirebaseAuthException ex) {
      throw new FirebaseTokenVerificationException("INVALID_TOKEN", "Invalid or expired Firebase ID token.", ex);
    }
  }

  public boolean isEnabled() {
    return firebaseAuth != null;
  }

  /** Thrown when a Firebase ID token cannot be verified. */
  public static class FirebaseTokenVerificationException extends RuntimeException {

    private final String code;

    public FirebaseTokenVerificationException(String code, String message) {
      super(message);
      this.code = code;
    }

    public FirebaseTokenVerificationException(String code, String message, Throwable cause) {
      super(message, cause);
      this.code = code;
    }

    public String code() {
      return code;
    }
  }
}