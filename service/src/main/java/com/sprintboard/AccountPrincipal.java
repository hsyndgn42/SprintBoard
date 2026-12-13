package com.sprintboard;

import java.util.List;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

/** Immutable login-time version; changing an account revokes every earlier session. */
public final class AccountPrincipal extends User {
  private final long sessionVersion;
  private final Integer teamId;
  private final boolean superAdmin;

  public AccountPrincipal(String username, String password, String role, boolean active, long sessionVersion) {
    this(username, password, role, active, sessionVersion, Tenant.DEFAULT);
  }

  /** teamId is null only for the super admin, who works in the team chosen for the session. */
  public AccountPrincipal(String username, String password, String role, boolean active, long sessionVersion, Integer teamId) {
    super(username, password, active, true, true, true, authorities(role));
    this.sessionVersion = sessionVersion;
    this.teamId = teamId;
    this.superAdmin = "SUPER_ADMIN".equals(role);
  }

  // The super admin also holds ADMIN so every team screen and endpoint works for the selected team.
  private static List<SimpleGrantedAuthority> authorities(String role) {
    return "SUPER_ADMIN".equals(role)
        ? List.of(new SimpleGrantedAuthority("ROLE_SUPER_ADMIN"), new SimpleGrantedAuthority("ROLE_ADMIN"))
        : List.of(new SimpleGrantedAuthority("ROLE_" + role));
  }

  public long sessionVersion() { return sessionVersion; }
  public Integer teamId() { return teamId; }
  public boolean superAdmin() { return superAdmin; }
}
