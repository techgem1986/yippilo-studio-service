package com.yippilo.studio.boot.config;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Social OAuth, publishing and media-delivery settings (FR-SOC-001..015). */
@ConfigurationProperties(prefix = "yippilo.social")
public class SocialProperties {

  /** Public SPA base URL used for OAuth callback redirects back into the app. */
  private String frontendBaseUrl = "http://localhost:3000";

  /** Base URL the OAuth providers call back to (defaults to the API's public URL). */
  private String oauthCallbackBaseUrl = "http://localhost:8080";

  /** Optional hosted relay base URL for HOSTED_RELAY media delivery (empty = not configured). */
  private String relayBaseUrl = "";

  private Google google = new Google();
  private Meta meta = new Meta();
  private Instagram instagram = new Instagram();

  public static class Google {
    private String authBaseUrl = "https://accounts.google.com";
    private String tokenBaseUrl = "https://oauth2.googleapis.com";
    private String apiBaseUrl = "https://www.googleapis.com";
    private String clientId = "";
    private String clientSecret = "";
    private List<String> scopes = List.of();

    public String getAuthBaseUrl() {
      return authBaseUrl;
    }

    public void setAuthBaseUrl(String authBaseUrl) {
      this.authBaseUrl = authBaseUrl;
    }

    public String getTokenBaseUrl() {
      return tokenBaseUrl;
    }

    public void setTokenBaseUrl(String tokenBaseUrl) {
      this.tokenBaseUrl = tokenBaseUrl;
    }

    public String getApiBaseUrl() {
      return apiBaseUrl;
    }

    public void setApiBaseUrl(String apiBaseUrl) {
      this.apiBaseUrl = apiBaseUrl;
    }

    public String getClientId() {
      return clientId;
    }

    public void setClientId(String clientId) {
      this.clientId = clientId;
    }

    public String getClientSecret() {
      return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
      this.clientSecret = clientSecret;
    }

    public List<String> getScopes() {
      return scopes;
    }

    public void setScopes(List<String> scopes) {
      this.scopes = scopes;
    }
  }

  public static class Meta {
    private String authBaseUrl = "https://www.facebook.com";
    private String graphBaseUrl = "https://graph.facebook.com";
    private String apiVersion = "v23.0";
    private String clientId = "";
    private String clientSecret = "";

    /**
     * Request {@code instagram_manage_insights} when connecting Instagram. Off by default: Meta
     * rejects the OAuth dialog with "Invalid Scopes" unless that permission is added to the app's
     * use case, and publishing does not need it.
     */
    private boolean instagramInsights = false;

    public boolean isInstagramInsights() {
      return instagramInsights;
    }

    public void setInstagramInsights(boolean instagramInsights) {
      this.instagramInsights = instagramInsights;
    }

    public String getAuthBaseUrl() {
      return authBaseUrl;
    }

    public void setAuthBaseUrl(String authBaseUrl) {
      this.authBaseUrl = authBaseUrl;
    }

    public String getGraphBaseUrl() {
      return graphBaseUrl;
    }

    public void setGraphBaseUrl(String graphBaseUrl) {
      this.graphBaseUrl = graphBaseUrl;
    }

    public String getApiVersion() {
      return apiVersion;
    }

    public void setApiVersion(String apiVersion) {
      this.apiVersion = apiVersion;
    }

    public String getClientId() {
      return clientId;
    }

    public void setClientId(String clientId) {
      this.clientId = clientId;
    }

    public String getClientSecret() {
      return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
      this.clientSecret = clientSecret;
    }
  }

  public static class Instagram {
    private int statusPolls = 10;
    private long pollDelayMs = 2000;

    public int getStatusPolls() {
      return statusPolls;
    }

    public void setStatusPolls(int statusPolls) {
      this.statusPolls = statusPolls;
    }

    public long getPollDelayMs() {
      return pollDelayMs;
    }

    public void setPollDelayMs(long pollDelayMs) {
      this.pollDelayMs = pollDelayMs;
    }
  }

  /** Scheduler interval for publishing due jobs and engagement snapshots. */
  private long publishPollIntervalMs = 30000;

  public String getFrontendBaseUrl() {
    return frontendBaseUrl;
  }

  public void setFrontendBaseUrl(String frontendBaseUrl) {
    this.frontendBaseUrl = frontendBaseUrl;
  }

  public String getOauthCallbackBaseUrl() {
    return oauthCallbackBaseUrl;
  }

  public void setOauthCallbackBaseUrl(String oauthCallbackBaseUrl) {
    this.oauthCallbackBaseUrl = oauthCallbackBaseUrl;
  }

  public String getRelayBaseUrl() {
    return relayBaseUrl;
  }

  public void setRelayBaseUrl(String relayBaseUrl) {
    this.relayBaseUrl = relayBaseUrl;
  }

  public Google getGoogle() {
    return google;
  }

  public void setGoogle(Google google) {
    this.google = google;
  }

  public Meta getMeta() {
    return meta;
  }

  public void setMeta(Meta meta) {
    this.meta = meta;
  }

  public Instagram getInstagram() {
    return instagram;
  }

  public void setInstagram(Instagram instagram) {
    this.instagram = instagram;
  }

  public long getPublishPollIntervalMs() {
    return publishPollIntervalMs;
  }

  public void setPublishPollIntervalMs(long publishPollIntervalMs) {
    this.publishPollIntervalMs = publishPollIntervalMs;
  }
}
