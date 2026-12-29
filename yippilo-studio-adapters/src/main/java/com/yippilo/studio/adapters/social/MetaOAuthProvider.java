package com.yippilo.studio.adapters.social;

import com.yippilo.studio.application.social.port.OAuthAppCredentials;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Meta OAuth 2.0 adapter for Facebook Pages and Instagram professional accounts (FR-SOC-004/007,
 * T050). Facebook uses the authorization code flow (Meta does not support PKCE); Instagram accounts
 * are resolved through the linked Page's professional account id. Scopes request page publishing
 * and Instagram content publishing.
 *
 * <p>Developer-app credentials are resolved per call so an administrator can configure or rotate
 * the platform-wide Meta app in-app without a restart (environment configuration still wins when
 * the deployment sets it).
 */
public class MetaOAuthProvider implements SocialOAuthProvider {

  /** Graph API + OAuth endpoints and credential resolution for the Meta app. */
  public record Settings(
      String authBaseUrl,
      String graphBaseUrl,
      String apiVersion,
      Supplier<Optional<OAuthAppCredentials>> credentials,
      Supplier<String> credentialSource,
      boolean instagramInsights) {
    public Settings {
      authBaseUrl = trim(authBaseUrl, "https://www.facebook.com");
      graphBaseUrl = trim(graphBaseUrl, "https://graph.facebook.com");
      apiVersion = apiVersion == null || apiVersion.isBlank() ? "23.0" : apiVersion.trim();
      credentials = credentials == null ? Optional::empty : credentials;
      credentialSource = credentialSource == null ? () -> "NONE" : credentialSource;
    }

    /** Convenience for callers/tests that do not request Instagram insights. */
    public Settings(
        String authBaseUrl,
        String graphBaseUrl,
        String apiVersion,
        Supplier<Optional<OAuthAppCredentials>> credentials,
        Supplier<String> credentialSource) {
      this(authBaseUrl, graphBaseUrl, apiVersion, credentials, credentialSource, false);
    }

    /** Credentials available right now (app settings or environment); empty when unset. */
    public Optional<OAuthAppCredentials> currentCredentials() {
      return credentials.get().filter(OAuthAppCredentials::complete);
    }

    public boolean configured() {
      return currentCredentials().isPresent();
    }
  }

  private static final List<String> FACEBOOK_SCOPES =
      List.of(
          "pages_show_list",
          "pages_read_engagement",
          "pages_manage_posts",
          "pages_manage_metadata",
          "business_management");

  /**
   * Scopes requested for Instagram content publishing (Instagram API with Facebook Login). Meta
   * rejects the whole dialog with "Invalid Scopes" when a requested permission is not added to the
   * app's use case, so {@code instagram_manage_insights} is only requested when the operator opts
   * in via {@code yippilo.social.meta.instagram-insights} — engagement snapshots degrade gracefully
   * (they are simply unavailable without it).
   */
  private static final List<String> INSTAGRAM_SCOPES =
      List.of(
          "instagram_basic",
          "instagram_content_publish",
          "pages_show_list",
          "pages_read_engagement",
          "business_management");

  private static final List<String> INSTAGRAM_INSIGHTS_SCOPES =
      List.of(
          "instagram_basic",
          "instagram_content_publish",
          "instagram_manage_insights",
          "pages_show_list",
          "pages_read_engagement",
          "business_management");
  private static final JsonMapper JSON = JsonMapper.builder().build();

  private final Settings settings;
  private final SocialHttpTransport transport;

  public MetaOAuthProvider(Settings settings, SocialHttpTransport transport) {
    this.settings = settings;
    this.transport = transport;
  }

  @Override
  public String providerKey() {
    return "meta";
  }

  @Override
  public List<SocialPlatform> platforms() {
    return List.of(SocialPlatform.FACEBOOK, SocialPlatform.INSTAGRAM);
  }

  @Override
  public List<String> scopes(SocialPlatform platform) {
    return platform == SocialPlatform.INSTAGRAM
        ? (settings.instagramInsights() ? INSTAGRAM_INSIGHTS_SCOPES : INSTAGRAM_SCOPES)
        : FACEBOOK_SCOPES;
  }

  @Override
  public boolean supportsPkce(SocialPlatform platform) {
    return false;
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
    params.put("scope", String.join(",", scopes(platform)));
    params.put("state", state);
    return settings.authBaseUrl() + "/" + settings.apiVersion() + "/dialog/oauth?" + form(params);
  }

  @Override
  public OAuthTokenResponse exchangeCode(
      SocialPlatform platform, String code, String codeVerifier, String redirectUri) {
    OAuthAppCredentials app = requireConfigured();
    return token(
        Map.of(
            "client_id",
            app.clientId(),
            "client_secret",
            app.clientSecret(),
            "redirect_uri",
            redirectUri,
            "code",
            code));
  }

  @Override
  public OAuthTokenResponse refresh(SocialPlatform platform, String refreshToken) {
    OAuthAppCredentials app = requireConfigured();
    // Meta long-lived user tokens are refreshed by exchanging a valid long-lived token.
    return token(
        Map.of(
            "grant_type",
            "fb_exchange_token",
            "client_id",
            app.clientId(),
            "client_secret",
            app.clientSecret(),
            "fb_exchange_token",
            refreshToken));
  }

  private OAuthAppCredentials requireConfigured() {
    return settings
        .currentCredentials()
        .orElseThrow(() ->
            new OAuthProviderException(
                "OAUTH_PROVIDER_NOT_CONFIGURED",
                "Meta OAuth is not configured. Add the Meta OAuth app in Social accounts"
                    + " (or set YIPPILO_SOCIAL_META_CLIENT_ID/SECRET)."));
  }

  private OAuthTokenResponse token(Map<String, String> params) {
    Map<String, String> form = new LinkedHashMap<>(params);
    form.put("grant_type", form.getOrDefault("grant_type", "authorization_code"));
    SocialHttpTransport.Response response;
    try {
      response =
          transport.postForm(
              URI.create(
                  settings.graphBaseUrl() + "/" + settings.apiVersion() + "/oauth/access_token"),
              Map.of("Accept", "application/json"),
              form(form),
              java.time.Duration.ofSeconds(20));
    } catch (SocialHttpTransport.SocialHttpException exception) {
      throw new OAuthProviderException("OAUTH_TOKEN_EXCHANGE_FAILED", exception.getMessage());
    }
    if (!response.success()) {
      throw new OAuthProviderException(
          "OAUTH_TOKEN_EXCHANGE_FAILED",
          "Meta token endpoint returned HTTP " + response.status() + ".");
    }
    JsonNode root = JSON.readTree(response.text());
    String accessToken = text(root, "access_token");
    if (accessToken == null || accessToken.isBlank()) {
      throw new OAuthProviderException(
          "OAUTH_TOKEN_EXCHANGE_FAILED", "Meta did not return a token.");
    }
    Long expiresIn = number(root, "expires_in");
    Instant expiresAt = expiresIn == null ? null : Instant.now().plusSeconds(expiresIn);
    return new OAuthTokenResponse(
        accessToken, accessToken, expiresAt, List.of(), text(root, "token_type"));
  }

  @Override
  public OAuthAccountInfo fetchAccount(SocialPlatform platform, String accessToken) {
    return platform == SocialPlatform.INSTAGRAM
        ? fetchInstagramAccount(accessToken)
        : fetchFacebookPage(accessToken);
  }

  private OAuthAccountInfo fetchFacebookPage(String accessToken) {
    try {
      // Only the two fields needed to identify the Page: `access_token` and `category` are not
      // required by the publisher and requesting them only adds failure modes.
      SocialHttpTransport.Response pages = graphGet("/me/accounts?fields=id,name", accessToken);
      JsonNode data = JSON.readTree(pages.text()).get("data");
      if (data == null || !data.isArray() || data.isEmpty()) {
        throw new OAuthProviderException(
            "OAUTH_ACCOUNT_UNRESOLVED",
            "No Facebook Page is available for this account; Page access is required to publish. "
                + "Sign in with a Facebook account that manages a Page and approve the Page"
                + " permissions on the consent screen.");
      }
      JsonNode page = data.get(0);
      String pageId = text(page, "id");
      String name = text(page, "name");
      return new OAuthAccountInfo(
          pageId,
          name == null ? "Facebook Page " + pageId : name,
          "PAGE",
          scopes(SocialPlatform.FACEBOOK),
          "Facebook Page resolved");
    } catch (OAuthProviderException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new OAuthProviderException("OAUTH_ACCOUNT_FETCH_FAILED", exception.getMessage());
    }
  }

  private OAuthAccountInfo fetchInstagramAccount(String accessToken) {
    try {
      SocialHttpTransport.Response pages =
          graphGet(
              "/me/accounts?fields=id,name,instagram_business_account%7Bid,username%7D",
              accessToken);
      JsonNode data = JSON.readTree(pages.text()).get("data");
      if (data != null && data.isArray()) {
        for (int i = 0; i < data.size(); i++) {
          JsonNode page = data.get(i);
          JsonNode ig = page.get("instagram_business_account");
          if (ig != null && !ig.isNull()) {
            String igId = text(ig, "id");
            String username = text(ig, "username");
            return new OAuthAccountInfo(
                igId,
                username == null ? "Instagram " + igId : "@" + username,
                instagramAccountType(igId, accessToken),
                scopes(SocialPlatform.INSTAGRAM),
                "Instagram professional account resolved");
          }
        }
      }
      throw new OAuthProviderException(
          "OAUTH_ACCOUNT_UNRESOLVED",
          "No Instagram professional account is linked to a Facebook Page for this account. Link a"
              + " Business/Creator Instagram account to a Page you manage, then reconnect.");
    } catch (OAuthProviderException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new OAuthProviderException("OAUTH_ACCOUNT_FETCH_FAILED", exception.getMessage());
    }
  }

  /** Best-effort professional account type (BUSINESS / MEDIA_CREATOR); defaults to BUSINESS. */
  private String instagramAccountType(String igId, String accessToken) {
    try {
      SocialHttpTransport.Response response =
          graphGet("/" + igId + "?fields=account_type", accessToken);
      String type = text(JSON.readTree(response.text()), "account_type");
      return type == null || type.isBlank() ? "BUSINESS" : type.toUpperCase(java.util.Locale.ROOT);
    } catch (RuntimeException ignored) {
      return "BUSINESS";
    }
  }

  private SocialHttpTransport.Response graphGet(String path, String accessToken) {
    SocialHttpTransport.Response response =
        transport.get(
            URI.create(settings.graphBaseUrl() + "/" + settings.apiVersion() + path),
            Map.of("Authorization", "Bearer " + accessToken, "Accept", "application/json"),
            java.time.Duration.ofSeconds(20));
    if (response.success()) {
      return response;
    }
    throw graphFailure(response);
  }

  /**
   * Turns a Graph API error body into an actionable failure: missing Page permissions (error 200 /
   * 10 / 283) and rejected tokens (190) get their own codes so the UI can explain what to do.
   */
  private OAuthProviderException graphFailure(SocialHttpTransport.Response response) {
    JsonNode error = null;
    try {
      JsonNode parsed = JSON.readTree(response.text()).get("error");
      if (parsed != null && !parsed.isNull()) {
        error = parsed;
      }
    } catch (RuntimeException ignored) {
      // Non-JSON error body: fall through to the generic message.
    }
    int code = error == null ? -1 : error.path("code").asInt(-1);
    String message = error == null ? "" : error.path("message").asText("");
    String detail = message.length() > 240 ? message.substring(0, 240) + "…" : message;
    if (code == 200 || code == 10 || code == 283) {
      return new OAuthProviderException(
          "OAUTH_PERMISSION_DENIED",
          "Meta denied the Page permissions (pages_show_list / pages_read_engagement): "
              + detail
              + " Add them to your Meta app and approve the Page access on the consent screen.");
    }
    if (code == 190) {
      return new OAuthProviderException(
          "OAUTH_TOKEN_REJECTED", "Meta rejected the access token: " + detail);
    }
    String codePart = code > 0 ? " (code " + code + ")" : "";
    return new OAuthProviderException(
        "OAUTH_ACCOUNT_FETCH_FAILED",
        "Meta returned HTTP "
            + response.status()
            + codePart
            + (detail.isBlank() ? "." : ": " + detail));
  }

  @Override
  public void revoke(SocialPlatform platform, String token) {
    try {
      transport.delete(
          URI.create(
              settings.graphBaseUrl()
                  + "/"
                  + settings.apiVersion()
                  + "/me/permissions?access_token="
                  + URLEncoder.encode(token, StandardCharsets.UTF_8)),
          Map.of("Accept", "application/json"),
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
