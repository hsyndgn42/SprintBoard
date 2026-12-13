package com.sprintboard;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Makes sure the super admin exists. An existing "admin" account is promoted and keeps its password;
 * otherwise admin/admin is created and must be changed at first sign-in. Runs before any other startup work.
 */
@Component
@Order(0)
public class AdminBootstrap implements ApplicationRunner {
  private final JdbcTemplate jdbc;
  private final PasswordEncoder encoder;
  private final AccountService accounts;

  public AdminBootstrap(JdbcTemplate jdbc, PasswordEncoder encoder, AccountService accounts) {
    this.jdbc = jdbc;
    this.encoder = encoder;
    this.accounts = accounts;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    if (jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE role='SUPER_ADMIN'", Integer.class) > 0) return;
    String name = AccountService.SUPER_ADMIN_NAME;
    // A super admin belongs to no team, so a team member link would point nowhere.
    if (jdbc.update("UPDATE app_user SET role='SUPER_ADMIN',tenant_id=NULL,member_id=NULL,active=true,session_version=session_version+1 WHERE username=?", name) == 1) {
      accounts.audit(name, "SUPER_ADMIN_PROMOTED");
      return;
    }
    // A known default is acceptable only because every API stays closed until it is changed.
    jdbc.update("INSERT INTO app_user(username,password_hash,role,tenant_id,must_change_password) VALUES (?,?,'SUPER_ADMIN',NULL,true)",
        name, encoder.encode("admin"));
    accounts.audit(name, "SUPER_ADMIN_CREATED");
  }
}
