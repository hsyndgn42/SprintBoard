package com.sprintboard;

import org.junit.jupiter.api.extension.BeforeAllCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

/** Single-team tests act in the original team without wiring; isolation tests switch teams explicitly. */
public class TenantTestDefault implements BeforeAllCallback {
  @Override
  public void beforeAll(ExtensionContext context) { Tenant.fallbackForTests(Tenant.DEFAULT); }
}