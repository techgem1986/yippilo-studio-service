package com.yippilo.studio.adapters.social;

import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Meta OAuth 2.0 adapter for Facebook Pages and Instagram professional accounts (FR-SOC-004/007,
 * T050). Facebook uses the authorization code flow (Meta does not support PKCE); Instagram accounts
 * are resolved through the linked Page's professional account id. Scopes request page publishing
 * and Instagram content publishing.
 */
public class MetaOAuthProvider implements SocialOAuthProvider {

  /** Graph API + OAuth endpoints and app credentials (operator-configured). */
  public record Settings(
      String authBaseUrl,
      String graphBaseUrl,
      String apiVersion,
      String clientId,
      String clientSecret) {
    public Settings {
      authBaseUrl = trim(authBaseUrl, "https://www.facebook.com");
      graphBaseUrl = trim(graphBaseUrl, "https://graph.facebook.com");
      apiVersion = apiVersion == null || apiVersion.isBlank() ? "23.0" : apiVersion.trim();
      clientId = clientId == null ? "" : clientId.trim();
      clientSecret = clientSecret == null ? "" : clientSecret.trim();
    }

    public boolean configured() {
      return !clientId.isBlank() && !clientSecret.isBlank();
    }
  }

  private static final List<String> FACEBOOK_SCOPES =
      List.of(
          "pages_show_list",
          "pages_read_engagement",
          "pages_manage_posts",
          "pages_manage_metadata",
          "business_management");
  private static final List<String> INSTAGRAM_SCOPES =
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
    return platform == SocialPlatform.INSTAGRAM ? INSTAGRAM_SCOPES : FACEBOOK_SCOPES;
  }

  @Override
  public boolean supportsPkce(SocialPlatform platform) {
    return false;
  }

  @Override
  public String authorizationUrl(
      SocialPlatform platform, String state, String codeChallenge, String redirectUri) {
    requireConfigured();
    Map<String, String> params = new LinkedHashMap<>();
    params.put("client_id", settings.clientId());
    params.put("redirect_uri", redirectUri);
    params.put("response_type", "code");
    params.put("scope", String.join(",", scopes(platform)));
    params.put("state", state);
    return settings.authBaseUrl() + "/" + settings.apiVersion() + "/dialog/oauth?" + form(params);
  }

  @Override
  public OAuthTokenResponse exchangeCode(
      SocialPlatform platform, String code, String codeVerifier, String redirectUri) {
    return token(
        Map.of(
            "client_id",
            settings.clientId(),
            "client_secret",
            settings.clientSecret(),
            "redirect_uri",
            redirectUri,
            "code",
            code));
  }

  @Override
  public OAuthTokenResponse refresh(SocialPlatform platform, String refreshToken) {
    // Meta long-lived user tokens are refreshed by exchanging a valid long-lived token.
    return token(
        Map.of(
            "grant_type",
            "fb_exchange_token",
            "client_id",
            settings.clientId(),
            "client_secret",
            settings.clientSecret(),
            "fb_exchange_token",
            refreshToken));
  }

  private void requireConfigured() {
    if (!settings.configured()) {
      throw new OAuthProviderException(
          "OAUTH_PROVIDER_NOT_CONFIGURED",
          "Meta OAuth is not configured (set YIPPILO_SOCIAL_META_CLIENT_ID/SECRET).");
    }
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
      SocialHttpTransport.Response pages =
          graphGet("/me/accounts?fields=id,name,access_token,category", accessToken);
      JsonNode data = JSON.readTree(pages.text()).get("data");
      if (data == null || !data.isArray() || data.isEmpty()) {
        throw new OAuthProviderException(
            "OAUTH_ACCOUNT_UNRESOLVED",
            "No Facebook Page is available for this account; Page access is required to publish.");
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
              "/me/accounts?fields=id,name,instagram_business_account%7Bid,username,account_type%7D",
              accessToken);
      JsonNode data = JSON.readTree(pages.text()).get("data");
      if (data != null && data.isArray()) {
        for (int i = 0; i < data.size(); i++) {
          JsonNode page = data.get(i);
          JsonNode ig = page.get("instagram_business_account");
          if (ig != null && !ig.isNull()) {
            String igId = text(ig, "id");
            String username = text(ig, "username");
            String accountType = text(ig, "account_type");
            String type =
                accountType == null || accountType.isBlank()
                    ? "BUSINESS"
                    : accountType.toUpperCase(java.util.Locale.ROOT);
            return new OAuthAccountInfo(
                igId,
                username == null ? "Instagram " + igId : "@" + username,
                type,
                scopes(SocialPlatform.INSTAGRAM),
                "Instagram professional account resolved");
          }
        }
      }
      throw new OAuthProviderException(
          "OAUTH_ACCOUNT_UNRESOLVED",
          "No Instagram professional account is linked to a Facebook Page for this account.");
    } catch (OAuthProviderException exception) {
      throw exception;
    } catch (RuntimeException exception) {
      throw new OAuthProviderException("OAUTH_ACCOUNT_FETCH_FAILED", exception.getMessage());
    }
  }

  private SocialHttpTransport.Response graphGet(String path, String accessToken) {
    SocialHttpTransport.Response response =
        transport.get(
            URI.create(settings.graphBaseUrl() + "/" + settings.apiVersion() + path),
            Map.of("Authorization", "Bearer " + accessToken, "Accept", "application/json"),
            java.time.Duration.ofSeconds(20));
    if (response.status() == 401 || response.status() == 403) {
      throw new OAuthProviderException(
          "OAUTH_ACCOUNT_FETCH_FAILED",
          "Meta rejected the access token (HTTP " + response.status() + ").");
    }
    if (!response.success()) {
      throw new OAuthProviderException(
          "OAUTH_ACCOUNT_FETCH_FAILED", "Meta returned HTTP " + response.status() + ".");
    }
    return response;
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
