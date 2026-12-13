package com.sprintboard;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

/** Test accounts that used to come from the removed first-run setup screen. */
final class TestAccounts {
  private TestAccounts() {}

  /**
   * Makes "admin" the PO of the default team. "admin" is reserved for the super admin in production,
   * but existing tests already speak as "admin" the team PO, so the bootstrap row is turned into one.
   */
  static void teamAdmin(JdbcTemplate jdbc, String password) {
    jdbc.update("DELETE FROM app_user WHERE username='admin'");
    jdbc.update("INSERT INTO app_user(username,password_hash,role,tenant_id) VALUES ('admin',?,'ADMIN',?)",
        new BCryptPasswordEncoder().encode(password), Tenant.DEFAULT);
  }
}
