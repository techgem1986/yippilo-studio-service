package com.yippilo.studio.adapters.social;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.assertj.core.api.Assertions.assertThat;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.yippilo.studio.application.social.port.SocialOAuthProvider;
import com.yippilo.studio.domain.social.SocialPlatform;
import java.time.Instant;
import java.util.List;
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
                "client-1",
                "secret-1",
                List.of()),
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
            .withQueryParam("fields", containing("access_token"))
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
                base() + "/meta-auth", base() + "/meta", "v23.0", "meta-client", "meta-secret"),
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
