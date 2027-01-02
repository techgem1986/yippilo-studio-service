package com.yippilo.studio.adapters.social;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.yippilo.studio.application.social.port.OAuthAppCredentials;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** WireMock contract tests for the Google/Meta OAuth adapters (no real provider calls). */
class SocialOAuthAdaptersWireMockTest {

  private static WireMockServer server;
  private static final SocialHttpTransport TRANSPORT = new SocialHttpTransport();

  @BeforeAll
  static void start() {
    server = new WireMockServer(options().dynamicPort());
    server.start();
  }

  @AfterAll
  static void stop() {
    server.stop();
  }

  @BeforeEach
  void reset() {
    server.resetAll();
  }

  private static String base() {
    return "http://localhost:" + server.port();
  }

  @Test
  void googleOAuthBuildsPkceUrlExchangesCodeAndResolvesChannel() {
    server.stubFor(
        post(urlPathEqualTo("/google/token"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"access_token\":\"ya29.access\",\"refresh_token\":\"1//refresh\","
                            + "\"expires_in\":3600,\"scope\":\"https://www.googleapis.com/auth/youtube.upload\","
                            + "\"token_type\":\"Bearer\"}")));
    server.stubFor(
        get(urlPathEqualTo("/google-api/youtube/v3/channels"))
            .withQueryParam("mine", containing("true"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"items\":[{\"id\":\"UC123\",\"snippet\":{\"title\":\"Creator Channel\"}}]}")));

    GoogleOAuthProvider provider =
        new GoogleOAuthProvider(
            new GoogleOAuthProvider.Settings(
                base() + "/google-auth",
                base() + "/google",
                base() + "/google-api",
                List.of(),
                () -> Optional.of(new OAuthAppCredentials("client-1", "secret-1")),
                () -> "APP_SETTINGS"),
            TRANSPORT);
    String url =
        provider.authorizationUrl(
            SocialPlatform.YOUTUBE, "state-1", "challenge-1", "http://localhost:8080/cb");
    assertThat(url)
        .contains("/google-auth/o/oauth2/v2/auth?")
        .contains("state=state-1")
        .contains("code_challenge=challenge-1")
        .contains("code_challenge_method=S256")
        .contains("access_type=offline");

    SocialOAuthProvider.OAuthTokenResponse tokens =
        provider.exchangeCode(
            SocialPlatform.YOUTUBE, "code-1", "verifier-1", "http://localhost:8080/cb");
    assertThat(tokens.accessToken()).isEqualTo("ya29.access");
    assertThat(tokens.refreshToken()).isEqualTo("1//refresh");
    assertThat(tokens.expiresAt()).isAfter(Instant.now());

    SocialOAuthProvider.OAuthAccountInfo account =
        provider.fetchAccount(SocialPlatform.YOUTUBE, "ya29.access");
    assertThat(account.externalAccountId()).isEqualTo("UC123");
    assertThat(account.accountName()).isEqualTo("Creator Channel");
    assertThat(account.accountType()).isEqualTo("CHANNEL");
  }

  @Test
  void providerReadinessReflectsConfiguredCredentials() {
    GoogleOAuthProvider googleConfigured =
        new GoogleOAuthProvider(
            new GoogleOAuthProvider.Settings(
                base() + "/google-auth",
                base() + "/google",
                base() + "/google-api",
                List.of(),
                () -> Optional.of(new OAuthAppCredentials("client-1", "secret-1")),
                () -> "APP_SETTINGS"),
            TRANSPORT);
    GoogleOAuthProvider googleUnconfigured =
        new GoogleOAuthProvider(
            new GoogleOAuthProvider.Settings(
                base() + "/google-auth",
                base() + "/google",
                base() + "/google-api",
                List.of(),
                Optional::empty,
                () -> "NONE"),
            TRANSPORT);
    assertThat(googleConfigured.configured(SocialPlatform.YOUTUBE)).isTrue();
    assertThat(googleConfigured.credentialSource(SocialPlatform.YOUTUBE)).isEqualTo("APP_SETTINGS");
    assertThat(googleUnconfigured.configured(SocialPlatform.YOUTUBE)).isFalse();
    assertThat(googleUnconfigured.credentialSource(SocialPlatform.YOUTUBE)).isEqualTo("NONE");

    MetaOAuthProvider metaConfigured =
        new MetaOAuthProvider(
            new MetaOAuthProvider.Settings(
                base() + "/meta-auth",
                base() + "/meta",
                "v23.0",
                () -> Optional.of(new OAuthAppCredentials("client-2", "secret-2")),
                () -> "APP_SETTINGS"),
            TRANSPORT);
    MetaOAuthProvider metaUnconfigured =
        new MetaOAuthProvider(
            new MetaOAuthProvider.Settings(
                base() + "/meta-auth", base() + "/meta", "v23.0", Optional::empty, () -> "NONE"),
            TRANSPORT);
    assertThat(metaConfigured.configured(SocialPlatform.FACEBOOK)).isTrue();
    assertThat(metaConfigured.configured(SocialPlatform.INSTAGRAM)).isTrue();
    assertThat(metaUnconfigured.configured(SocialPlatform.FACEBOOK)).isFalse();
  }

  @Test
  void metaGraphErrorsAreClassifiedSoTheOperatorSeesWhatToFix() {
    // Missing pages_show_list: Meta answers 403 with error code 200.
    server.stubFor(
        get(urlPathEqualTo("/meta/v23.0/me/accounts"))
            .willReturn(
                aResponse()
                    .withStatus(403)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"error\":{\"message\":\"(#200) Requires pages_show_list permission to"
                            + " manage the object\",\"type\":\"OAuthException\",\"code\":200}}")));
    MetaOAuthProvider provider =
        new MetaOAuthProvider(
            new MetaOAuthProvider.Settings(
                base() + "/meta-auth",
                base() + "/meta",
                "v23.0",
                () -> Optional.of(new OAuthAppCredentials("meta-client", "meta-secret")),
                () -> "APP_SETTINGS"),
            TRANSPORT);

    assertThatThrownBy(() -> provider.fetchAccount(SocialPlatform.FACEBOOK, "EAAG.page"))
        .isInstanceOf(SocialOAuthProvider.OAuthProviderException.class)
        .satisfies(thrown -> {
          SocialOAuthProvider.OAuthProviderException failure =
              (SocialOAuthProvider.OAuthProviderException) thrown;
          assertThat(failure.failureCode()).isEqualTo("OAUTH_PERMISSION_DENIED");
          assertThat(failure.getMessage())
              .contains("pages_show_list")
              .contains("Requires pages_show_list permission");
        });

    // Invalid/expired token: error code 190.
    server.stubFor(
        get(urlPathEqualTo("/meta/v23.0/me/accounts"))
            .willReturn(
                aResponse()
                    .withStatus(400)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"error\":{\"message\":\"Invalid OAuth access token.\",\"type\":"
                            + "\"OAuthException\",\"code\":190}}")));

    assertThatThrownBy(() -> provider.fetchAccount(SocialPlatform.FACEBOOK, "EAAG.expired"))
        .isInstanceOf(SocialOAuthProvider.OAuthProviderException.class)
        .satisfies(thrown ->
            assertThat(((SocialOAuthProvider.OAuthProviderException) thrown).failureCode())
                .isEqualTo("OAUTH_TOKEN_REJECTED"));
  }

  @Test
  void instagramAccountTypeFallsBackToBusinessWhenTheFieldCannotBeRead() {
    // No stub for /{ig-id}?fields=account_type: the lookup 404s and the type defaults to BUSINESS
    // instead of failing the whole connection.
    server.stubFor(
        get(urlPathEqualTo("/meta/v23.0/me/accounts"))
            .withQueryParam("fields", containing("instagram_business_account"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"data\":[{\"id\":\"page-1\",\"name\":\"Studio Page\","
                            + "\"instagram_business_account\":{\"id\":\"ig-1\",\"username\":\"studio\"}}]}")));
    MetaOAuthProvider provider =
        new MetaOAuthProvider(
            new MetaOAuthProvider.Settings(
                base() + "/meta-auth",
                base() + "/meta",
                "v23.0",
                () -> Optional.of(new OAuthAppCredentials("meta-client", "meta-secret")),
                () -> "APP_SETTINGS"),
            TRANSPORT);

    SocialOAuthProvider.OAuthAccountInfo instagram =
        provider.fetchAccount(SocialPlatform.INSTAGRAM, "EAAG.page");
    assertThat(instagram.externalAccountId()).isEqualTo("ig-1");
    assertThat(instagram.accountName()).isEqualTo("@studio");
    assertThat(instagram.accountType()).isEqualTo("BUSINESS");
  }

  @Test
  void instagramInsightsScopeIsOnlyRequestedWhenEnabled() {
    MetaOAuthProvider defaultProvider =
        new MetaOAuthProvider(
            new MetaOAuthProvider.Settings(
                base() + "/meta-auth", base() + "/meta", "v23.0", Optional::empty, () -> "NONE"),
            TRANSPORT);
    // Meta rejects the OAuth dialog ("Invalid Scopes") when a permission is not added to the app's
    // use case, so insights are not requested by default — publishing does not need them.
    assertThat(defaultProvider.scopes(SocialPlatform.INSTAGRAM))
        .contains("instagram_basic", "instagram_content_publish", "pages_read_engagement")
        .doesNotContain("instagram_manage_insights");
    assertThat(defaultProvider.scopes(SocialPlatform.FACEBOOK))
        .contains("pages_manage_posts")
        .doesNotContain("instagram_basic");

    MetaOAuthProvider insightsProvider =
        new MetaOAuthProvider(
            new MetaOAuthProvider.Settings(
                base() + "/meta-auth",
                base() + "/meta",
                "v23.0",
                Optional::empty,
                () -> "NONE",
                true),
            TRANSPORT);
    assertThat(insightsProvider.scopes(SocialPlatform.INSTAGRAM))
        .contains("instagram_manage_insights");
  }

  @Test
  void providerResolvesAppCredentialsPerCallSoSettingsApplyWithoutRestart() {
    AtomicReference<Optional<OAuthAppCredentials>> current =
        new AtomicReference<>(Optional.empty());
    GoogleOAuthProvider provider =
        new GoogleOAuthProvider(
            new GoogleOAuthProvider.Settings(
                base() + "/google-auth",
                base() + "/google",
                base() + "/google-api",
                List.of(),
                current::get,
                () -> current.get().isPresent() ? "APP_SETTINGS" : "NONE"),
            TRANSPORT);
    assertThat(provider.configured(SocialPlatform.YOUTUBE)).isFalse();
    assertThat(provider.credentialSource(SocialPlatform.YOUTUBE)).isEqualTo("NONE");
    assertThatThrownBy(() ->
            provider.authorizationUrl(
                SocialPlatform.YOUTUBE, "state-1", null, "http://localhost:8080/cb"))
        .isInstanceOf(SocialOAuthProvider.OAuthProviderException.class)
        .hasMessageContaining("Admin Settings, Social OAuth Apps");

    // An administrator stores the app in-app: the very next connect uses it, no restart.
    current.set(Optional.of(new OAuthAppCredentials("client-9", "secret-9")));
    assertThat(provider.configured(SocialPlatform.YOUTUBE)).isTrue();
    assertThat(provider.credentialSource(SocialPlatform.YOUTUBE)).isEqualTo("APP_SETTINGS");
    assertThat(
            provider.authorizationUrl(
                SocialPlatform.YOUTUBE, "state-1", null, "http://localhost:8080/cb"))
        .contains("client_id=client-9");
  }

  @Test
  void metaOAuthResolvesPageAndInstagramProfessionalAccount() {
    server.stubFor(
        post(urlPathEqualTo("/meta/v23.0/oauth/access_token"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody("{\"access_token\":\"EAAG.page\",\"expires_in\":5184000}")));
    server.stubFor(
        get(urlPathEqualTo("/meta/v23.0/me/accounts"))
            .withQueryParam("fields", equalTo("id,name"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"data\":[{\"id\":\"page-1\",\"name\":\"Studio Page\","
                            + "\"access_token\":\"EAAG.page-token\"}]}")));
    server.stubFor(
        get(urlPathEqualTo("/meta/v23.0/me/accounts"))
            .withQueryParam("fields", containing("instagram_business_account"))
            .willReturn(
                aResponse()
                    .withStatus(200)
                    .withHeader("Content-Type", "application/json")
                    .withBody(
                        "{\"data\":[{\"id\":\"page-1\",\"name\":\"Studio Page\","
                            + "\"instagram_business_account\":{\"id\":\"ig-1\",\"username\":\"studio\","
                            + "\"account_type\":\"BUSINESS\"}}]}")));

    MetaOAuthProvider provider =
        new MetaOAuthProvider(
            new MetaOAuthProvider.Settings(
                base() + "/meta-auth",
                base() + "/meta",
                "v23.0",
                () -> Optional.of(new OAuthAppCredentials("meta-client", "meta-secret")),
                () -> "APP_SETTINGS"),
            TRANSPORT);
    String url =
        provider.authorizationUrl(
            SocialPlatform.FACEBOOK, "state-2", null, "http://localhost:8080/cb");
    assertThat(url).contains("/meta-auth/v23.0/dialog/oauth?").contains("state=state-2");
    assertThat(provider.supportsPkce(SocialPlatform.FACEBOOK)).isFalse();

    SocialOAuthProvider.OAuthTokenResponse tokens =
        provider.exchangeCode(SocialPlatform.FACEBOOK, "code-2", null, "http://localhost:8080/cb");
    assertThat(tokens.accessToken()).isEqualTo("EAAG.page");

    SocialOAuthProvider.OAuthAccountInfo page =
        provider.fetchAccount(SocialPlatform.FACEBOOK, "EAAG.page");
    assertThat(page.externalAccountId()).isEqualTo("page-1");
    assertThat(page.accountType()).isEqualTo("PAGE");
    SocialOAuthProvider.OAuthAccountInfo instagram =
        provider.fetchAccount(SocialPlatform.INSTAGRAM, "EAAG.page");
    assertThat(instagram.externalAccountId()).isEqualTo("ig-1");
    assertThat(instagram.accountName()).isEqualTo("@studio");
    assertThat(instagram.accountType()).isEqualTo("BUSINESS");
  }

  // ---- tests ----
}
