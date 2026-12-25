package com.yippilo.studio.boot.config;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Identity, local-admin bootstrap and token policy configuration. */
@ConfigurationProperties(prefix = "yippilo.identity")
public class IdentityProperties {

  private boolean allowRegistration = false;
  private int maxFailedLogins = 5;
  private Duration lockDuration = Duration.ofMinutes(15);
  private Duration verificationTokenTtl = Duration.ofHours(24);
  private Duration passwordResetTokenTtl = Duration.ofMinutes(30);
  private final Bootstrap bootstrap = new Bootstrap();

  public boolean isAllowRegistration() {
    return allowRegistration;
  }

  public void setAllowRegistration(boolean allowRegistration) {
    this.allowRegistration = allowRegistration;
  }

  public int getMaxFailedLogins() {
    return maxFailedLogins;
  }

  public void setMaxFailedLogins(int maxFailedLogins) {
    this.maxFailedLogins = maxFailedLogins;
  }

  public Duration getLockDuration() {
    return lockDuration;
  }

  public void setLockDuration(Duration lockDuration) {
    this.lockDuration = lockDuration;
  }

  public Duration getVerificationTokenTtl() {
    return verificationTokenTtl;
  }

  public void setVerificationTokenTtl(Duration verificationTokenTtl) {
    this.verificationTokenTtl = verificationTokenTtl;
  }

  public Duration getPasswordResetTokenTtl() {
    return passwordResetTokenTtl;
  }

  public void setPasswordResetTokenTtl(Duration passwordResetTokenTtl) {
    this.passwordResetTokenTtl = passwordResetTokenTtl;
  }

  public Bootstrap getBootstrap() {
    return bootstrap;
  }

  public static class Bootstrap {

    private boolean enabled = true;
    private String adminEmail = "";
    private String adminPassword = "";
    private String adminDisplayName = "Local Administrator";
    private String workspaceName = "Local Workspace";
    private String timezone = "UTC";
    private String currency = "USD";

    public boolean isEnabled() {
      return enabled;
    }

    public void setEnabled(boolean enabled) {
      this.enabled = enabled;
    }

    public String getAdminEmail() {
      return adminEmail;
    }

    public void setAdminEmail(String adminEmail) {
      this.adminEmail = adminEmail;
    }

    public String getAdminPassword() {
      return adminPassword;
    }

    public void setAdminPassword(String adminPassword) {
      this.adminPassword = adminPassword;
    }

    public String getAdminDisplayName() {
      return adminDisplayName;
    }

    public void setAdminDisplayName(String adminDisplayName) {
      this.adminDisplayName = adminDisplayName;
    }

    public String getWorkspaceName() {
      return workspaceName;
    }

    public void setWorkspaceName(String workspaceName) {
      this.workspaceName = workspaceName;
    }

    public String getTimezone() {
      return timezone;
    }

    public void setTimezone(String timezone) {
      this.timezone = timezone;
    }

    public String getCurrency() {
      return currency;
    }

    public void setCurrency(String currency) {
      this.currency = currency;
    }
  }
}
