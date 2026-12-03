package com.sprintboard;

import java.net.Authenticator;
import java.net.PasswordAuthentication;
import java.net.URI;
import java.util.Arrays;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Applies the conventional HTTPS_PROXY/HTTP_PROXY/NO_PROXY variables to the JDK. Containers on
 * proxied clusters receive these variables, but the JDK HttpClient used for Slack, Jira and
 * Confluence only honours the https.proxyHost-style system properties.
 */
final class ProxyEnvironment {
  private ProxyEnvironment() {}

  static void apply() { apply(System.getenv()); }

  static void apply(Map<String, String> env) {
    String https = first(env, "HTTPS_PROXY", "https_proxy", "HTTP_PROXY", "http_proxy");
    String http = first(env, "HTTP_PROXY", "http_proxy", "HTTPS_PROXY", "https_proxy");
    // Explicit -D settings win so an operator can still override the environment.
    if (https != null && System.getProperty("https.proxyHost") == null) set("https", https);
    if (http != null && System.getProperty("http.proxyHost") == null) set("http", http);
    String noProxy = first(env, "NO_PROXY", "no_proxy");
    if (noProxy != null && System.getProperty("http.nonProxyHosts") == null) {
      // http.nonProxyHosts is also used for https; NO_PROXY's ".domain" means every subdomain.
      System.setProperty("http.nonProxyHosts", Arrays.stream(noProxy.split(","))
        .map(String::trim).filter(s -> !s.isEmpty())
        .map(s -> s.startsWith(".") ? "*" + s : s)
        .collect(Collectors.joining("|")));
    }
  }

  private static void set(String scheme, String value) {
    URI uri = URI.create(value.contains("://") ? value : "http://" + value);
    if (uri.getHost() == null) return;
    System.setProperty(scheme + ".proxyHost", uri.getHost());
    System.setProperty(scheme + ".proxyPort", String.valueOf(uri.getPort() > 0 ? uri.getPort() : 80));
    String info = uri.getRawUserInfo();
    if (info != null && info.contains(":")) {
      String user = java.net.URLDecoder.decode(info.substring(0, info.indexOf(':')), java.nio.charset.StandardCharsets.UTF_8);
      char[] pass = java.net.URLDecoder.decode(info.substring(info.indexOf(':') + 1), java.nio.charset.StandardCharsets.UTF_8).toCharArray();
      // The JDK disables Basic for HTTPS tunnels by default; corporate proxies commonly require it.
      System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
      Authenticator.setDefault(new Authenticator() {
        @Override protected PasswordAuthentication getPasswordAuthentication() {
          return getRequestorType() == RequestorType.PROXY ? new PasswordAuthentication(user, pass) : null;
        }
      });
    }
  }

  private static String first(Map<String, String> env, String... names) {
    for (String name : names) {
      String value = env.get(name);
      if (value != null && !value.isBlank()) return value.trim();
    }
    return null;
  }
}
