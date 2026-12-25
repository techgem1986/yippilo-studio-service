package com.yippilo.studio.adapters.provider;

import com.yippilo.studio.application.provider.port.EndpointGuard;
import com.yippilo.studio.application.shared.ApplicationException;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * SSRF guard for user-supplied provider base URLs (SRS §10.2). Rejects non-HTTPS URLs, embedded
 * credentials, loopback/private/link-local/metadata targets and local-only hostnames. Loopback is
 * permitted only when explicitly enabled (development-only local-model profile or test profile).
 * Call-time validation re-resolves DNS and rejects any non-public address to defeat DNS rebinding.
 */
@Component
public class SsrfEndpointGuard implements EndpointGuard {

  private final boolean allowLoopback;

  public SsrfEndpointGuard(
      @Value("${yippilo.providers.allow-loopback-endpoints:false}") boolean allowLoopback) {
    this.allowLoopback = allowLoopback;
  }

  @Override
  public void validateRegistration(URI endpoint) {
    String host = basicChecks(endpoint);
    if (isLiteralIp(host)) {
      InetAddress address = parseLiteral(host);
      enforceAddress(address, host);
    }
  }

  @Override
  public void validateForCall(URI endpoint) {
    String host = basicChecks(endpoint);
    InetAddress[] addresses;
    try {
      addresses = InetAddress.getAllByName(host);
    } catch (UnknownHostException exception) {
      throw ApplicationException.providerUnavailable(
          "PROVIDER_HOST_UNRESOLVED", "Provider host could not be resolved: " + host);
    }
    if (addresses.length == 0) {
      throw ApplicationException.providerUnavailable(
          "PROVIDER_HOST_UNRESOLVED", "Provider host could not be resolved: " + host);
    }
    for (InetAddress address : addresses) {
      enforceAddress(address, host);
    }
  }

  private String basicChecks(URI endpoint) {
    if (endpoint == null || endpoint.getScheme() == null || endpoint.getHost() == null) {
      throw ApplicationException.validation(
          "UNSAFE_ENDPOINT", "Provider URL must be an absolute http(s) URL.");
    }
    String scheme = endpoint.getScheme().toLowerCase(Locale.ROOT);
    if (!scheme.equals("http") && !scheme.equals("https")) {
      throw ApplicationException.validation(
          "UNSAFE_ENDPOINT", "Provider URL must use http or https.");
    }
    if (endpoint.getRawUserInfo() != null) {
      throw ApplicationException.validation(
          "UNSAFE_ENDPOINT", "Provider URL must not contain embedded credentials.");
    }
    String host = endpoint.getHost().toLowerCase(Locale.ROOT);
    if (host.startsWith("[") && host.endsWith("]")) {
      host = host.substring(1, host.length() - 1);
    }
    boolean loopbackHost = isLoopbackHost(host);
    if (isLocalOnlyHost(host) && !loopbackHost) {
      throw ApplicationException.validation(
          "UNSAFE_ENDPOINT", "Local-only hostnames are not allowed for provider endpoints.");
    }
    if (loopbackHost) {
      requireLoopback(host);
      return host;
    }
    if (scheme.equals("http")) {
      throw ApplicationException.validation(
          "UNSAFE_ENDPOINT", "HTTPS is required for provider endpoints.");
    }
    return host;
  }

  private void enforceAddress(InetAddress address, String host) {
    if (isPublicAddress(address)) {
      return;
    }
    if (address.isLoopbackAddress()) {
      requireLoopback(host);
      return;
    }
    throw ApplicationException.validation(
        "UNSAFE_ENDPOINT",
        "Provider URL resolves to a private, link-local or reserved address and is not allowed.");
  }

  private void requireLoopback(String host) {
    if (!allowLoopback) {
      throw ApplicationException.validation(
          "UNSAFE_ENDPOINT",
          "Loopback provider endpoints are disabled; enable the local-model profile explicitly to allow "
              + host
              + ".");
    }
  }

  private static boolean isLoopbackHost(String host) {
    if (host.equals("localhost") || host.endsWith(".localhost")) {
      return true;
    }
    if (host.equals("::1") || host.equals("0:0:0:0:0:0:0:1")) {
      return true;
    }
    return host.matches("127\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");
  }

  private static boolean isLocalOnlyHost(String host) {
    return host.endsWith(".local")
        || host.endsWith(".internal")
        || host.endsWith(".home.arpa")
        || host.endsWith(".lan")
        || host.endsWith(".corp");
  }

  private static boolean isLiteralIp(String host) {
    return host.contains(":") || host.matches("\\d{1,3}(\\.\\d{1,3}){3}");
  }

  private static InetAddress parseLiteral(String host) {
    try {
      return InetAddress.getByName(host);
    } catch (UnknownHostException exception) {
      throw ApplicationException.validation(
          "UNSAFE_ENDPOINT", "Invalid IP address in provider URL.");
    }
  }

  private static boolean isPublicAddress(InetAddress address) {
    if (address.isAnyLocalAddress()
        || address.isLoopbackAddress()
        || address.isLinkLocalAddress()
        || address.isSiteLocalAddress()
        || address.isMulticastAddress()) {
      return false;
    }
    byte[] bytes = address.getAddress();
    if (address instanceof Inet4Address) {
      int first = bytes[0] & 0xFF;
      int second = bytes[1] & 0xFF;
      if (first == 0 || first >= 240) {
        return false;
      }
      if (first == 100 && second >= 64 && second <= 127) { // carrier-grade NAT 100.64.0.0/10
        return false;
      }
      if (first == 198 && (second == 18 || second == 19)) { // benchmarking 198.18.0.0/15
        return false;
      }
      return true;
    }
    if (address instanceof Inet6Address) {
      int first = bytes[0] & 0xFF;
      if ((first & 0xFE) == 0xFC) { // unique local fc00::/7
        return false;
      }
      if (first == 0x20 && bytes[1] == 0x01 && bytes[2] == 0x0D && bytes[3] == 0xB8) {
        return false; // documentation prefix 2001:db8::/32
      }
      return true;
    }
    return false;
  }
}
