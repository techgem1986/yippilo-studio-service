package com.yippilo.studio.adapters.social;

import com.yippilo.studio.application.social.port.OAuthAppCredentials;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Google OAuth 2.0 adapter for YouTube (FR-SOC-001, T050). Authorization code + PKCE (S256); the
 * account identity is the authorized YouTube channel; scopes request read + upload. Tokens are
 * returned to the application layer, encrypted there and never logged here.
 *
 * <p>Developer-app credentials are resolved per call so an administrator can configure or rotate
 * the platform-wide Google app in-app without a restart (environment configuration still wins when
 * the deployment sets it).
 */
public class GoogleOAuthProvider implements SocialOAuthProvider {

  /** Endpoints, scopes and credential resolution for the Google OAuth app. */
  public record Settings(
      String authBaseUrl,
      String tokenBaseUrl,
      String apiBaseUrl,
      List<String> scopes,
      Supplier<Optional<OAuthAppCredentials>> credentials,
      Supplier<String> credentialSource) {
    public Settings {
      authBaseUrl = trim(authBaseUrl, "https://accounts.google.com");
      tokenBaseUrl = trim(tokenBaseUrl, "https://oauth2.googleapis.com");
      apiBaseUrl = trim(apiBaseUrl, "https://www.googleapis.com");
      credentials = credentials == null ? Optional::empty : credentials;
      credentialSource = credentialSource == null ? () -> "NONE" : credentialSource;
    }

    /** Credentials available right now (app settings or environment); empty when unset. */
    public Optional<OAuthAppCredentials> currentCredentials() {
      return credentials.get().filter(OAuthAppCredentials::complete);
    }

    /** True when both client id and secret are available. */
    public boolean configured() {
      return currentCredentials().isPresent();
    }
  }

  private static final List<String> DEFAULT_SCOPES =
      List.of(
          "https://www.googleapis.com/auth/youtube.upload",
          "https://www.googleapis.com/auth/youtube.readonly");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Settings settings;
  private final SocialHttpTransport transport;

  public GoogleOAuthProvider(Settings settings, SocialHttpTransport transport) {
    this.settings = settings;
    this.transport = transport;
  }

  @Override
  public String providerKey() {
    return "google";
  }

  @Override
  public List<SocialPlatform> platforms() {
    return List.of(SocialPlatform.YOUTUBE);
  }

  @Override
  public List<String> scopes(SocialPlatform platform) {
    return settings.scopes() == null || settings.scopes().isEmpty()
        ? DEFAULT_SCOPES
        : settings.scopes();
  }

  @Override
  public boolean supportsPkce(SocialPlatform platform) {
    return true;
  }

  @Override
  public boolean configured(SocialPlatform platform) {
    return settings.configured();
  }

  @Override
  public String credentialSource(SocialPlatform platform) {
    return settings.credentialSource().get();
  }

  @Override
  public String authorizationEndpoint(SocialPlatform platform) {
    return settings.authBaseUrl();
  }

  @Override
  public String authorizationUrl(
      SocialPlatform platform, String state, String codeChallenge, String redirectUri) {
    OAuthAppCredentials app = requireConfigured();
    Map<String, String> params = new LinkedHashMap<>();
    params.put("client_id", app.clientId());
    params.put("redirect_uri", redirectUri);
    params.put("response_type", "code");
    params.put("scope", String.join(" ", scopes(platform)));
    params.put("access_type", "offline");
    params.put("prompt", "consent");
    params.put("state", state);
    if (codeChallenge != null) {
      params.put("code_challenge", codeChallenge);
      params.put("code_challenge_method", "S256");
    }
    return settings.authBaseUrl() + "/o/oauth2/v2/auth?" + form(params);
  }

  @Override
  public OAuthTokenResponse exchangeCode(
      SocialPlatform platform, String code, String codeVerifier, String redirectUri) {
    OAuthAppCredentials app = requireConfigured();
    Map<String, String> form = new LinkedHashMap<>();
    form.put("code", code);
    form.put("client_id", app.clientId());
    form.put("client_secret", app.clientSecret());
    form.put("redirect_uri", redirectUri);
    form.put("grant_type", "authorization_code");
    if (codeVerifier != null) {
      form.put("code_verifier", codeVerifier);
    }
    return requestToken(form);
  }

  @Override
  public OAuthTokenResponse refresh(SocialPlatform platform, String refreshToken) {
    OAuthAppCredentials app = requireConfigured();
    Map<String, String> form = new LinkedHashMap<>();
    form.put("refresh_token", refreshToken);
    form.put("client_id", app.clientId());
    form.put("client_secret", app.clientSecret());
    form.put("grant_type", "refresh_token");
    return requestToken(form);
  }

  private OAuthAppCredentials requireConfigured() {
    return settings
        .currentCredentials()
        .orElseThrow(() ->
            new OAuthProviderException(
                "OAUTH_PROVIDER_NOT_CONFIGURED",
                "Google OAuth is not configured. Add the Google OAuth app in"
                    + " Social accounts (or set YIPPILO_SOCIAL_GOOGLE_CLIENT_ID/SECRET)."));
  }

  private OAuthTokenResponse requestToken(Map<String, String> form) {
    SocialHttpTransport.Response response;
    try {
      response =
          transport.postForm(
              URI.create(settings.tokenBaseUrl() + "/token"),
              Map.of("Accept", "application/json"),
              form(form),
              java.time.Duration.ofSeconds(20));
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new OAuthProviderException("OAUTH_TOKEN_EXCHANGE_FAILED", exception.getMessage());
    }
    if (!response.success()) {
      throw new OAuthProviderException(
          "OAUTH_TOKEN_EXCHANGE_FAILED",
          "Google token endpoint returned HTTP " + response.status() + ".");
    }
    JsonNode root = JSON.readTree(response.text());
    String accessToken = text(root, "access_token");
    if (accessToken == null || accessToken.isBlank()) {
      throw new OAuthProviderException(
          "OAUTH_TOKEN_EXCHANGE_FAILED", "Google did not return an access token.");
    }
    String refreshToken = text(root, "refresh_token");
    Long expiresIn = number(root, "expires_in");
    Instant expiresAt = expiresIn == null ? null : Instant.now().plusSeconds(expiresIn);
    String scope = text(root, "scope");
    List<String> scopes = scope == null ? List.of() : List.of(scope.trim().split("\\s+"));
    return new OAuthTokenResponse(
        accessToken, refreshToken, expiresAt, scopes, text(root, "token_type"));
  }

  @Override
  public OAuthAccountInfo fetchAccount(SocialPlatform platform, String accessToken) {
    SocialHttpTransport.Response response;
    try {
      response =
          transport.get(
              URI.create(settings.apiBaseUrl() + "/youtube/v3/channels?part=snippet&mine=true"),
              Map.of("Authorization", "Bearer " + accessToken, "Accept", "application/json"),
              java.time.Duration.ofSeconds(20));
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new OAuthProviderException("OAUTH_ACCOUNT_FETCH_FAILED", exception.getMessage());
    }
    if (response.status() == 401 || response.status() == 403) {
      throw new OAuthProviderException(
          "OAUTH_ACCOUNT_FETCH_FAILED",
          "Google rejected the access token (HTTP " + response.status() + ").");
    }
    if (!response.success()) {
      throw new OAuthProviderException(
          "OAUTH_ACCOUNT_FETCH_FAILED",
          "YouTube channels endpoint returned HTTP " + response.status() + ".");
    }
    JsonNode root = JSON.readTree(response.text());
    JsonNode items = root.get("items");
    if (items == null || !items.isArray() || items.isEmpty()) {
      throw new OAuthProviderException(
          "OAUTH_ACCOUNT_UNRESOLVED",
          "The Google account has no YouTube channel; a channel is required to publish.");
    }
    JsonNode channel = items.get(0);
    String channelId = text(channel, "id");
    JsonNode snippet = channel.get("snippet");
    String title = snippet == null ? null : text(snippet, "title");
    return new OAuthAccountInfo(
        channelId,
        title == null || title.isBlank() ? "YouTube channel " + channelId : title,
        "CHANNEL",
        new ArrayList<>(),
        "YouTube channel resolved");
  }

  @Override
  public void revoke(SocialPlatform platform, String token) {
    try {
      transport.postForm(
          URI.create(settings.tokenBaseUrl() + "/revoke"),
          Map.of("Accept", "application/json"),
          form(Map.of("token", token)),
          java.time.Duration.ofSeconds(10));
    } catch (RuntimeException ignored) {
      // Best-effort remote revocation.
    }
  }

  private static String form(Map<String, String> params) {
    StringBuilder out = new StringBuilder();
    for (Map.Entry<String, String> entry : params.entrySet()) {
      if (out.length() > 0) {
        out.append('&');
      }
      out.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
          .append('=')
          .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
    }
    return out.toString();
  }

  private static String text(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asText();
  }

  private static Long number(JsonNode node, String field) {
    if (node == null) {
      return null;
    }
    JsonNode value = node.get(field);
    return value == null || value.isNull() ? null : value.asLong();
  }

  private static String trim(String value, String fallback) {
    String resolved = value == null || value.isBlank() ? fallback : value.trim();
    while (resolved.endsWith("/")) {
      resolved = resolved.substring(0, resolved.length() - 1);
    }
    return resolved;
  }
}
