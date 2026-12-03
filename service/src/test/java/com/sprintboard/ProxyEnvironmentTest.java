package com.sprintboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ProxyEnvironmentTest {
  private static final String[] KEYS = {"https.proxyHost", "https.proxyPort", "http.proxyHost", "http.proxyPort", "http.nonProxyHosts"};

  @AfterEach void clear() { for (String key : KEYS) System.clearProperty(key); }

  @Test void mapsProxyVariablesToJdkProperties() {
    ProxyEnvironment.apply(Map.of("HTTPS_PROXY", "http://proxy.corp:8080/", "NO_PROXY", ".vodafone.local, localhost,10.0.0.0/8"));
    assertEquals("proxy.corp", System.getProperty("https.proxyHost"));
    assertEquals("8080", System.getProperty("https.proxyPort"));
    assertEquals("proxy.corp", System.getProperty("http.proxyHost"));
    assertEquals("*.vodafone.local|localhost|10.0.0.0/8", System.getProperty("http.nonProxyHosts"));
  }

  @Test void leavesJdkUntouchedWithoutProxy() {
    ProxyEnvironment.apply(Map.of());
    assertNull(System.getProperty("https.proxyHost"));
  }
}
