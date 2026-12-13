package com.sprintboard;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Decides whose personal data (leave, overtime, capacity) the signed-in account may read.
 * An admin sees everyone, a user only the team member their account is linked to, a test
 * account nobody. Read endpoints filter their rows through here instead of refusing outright,
 * so the shared pages keep working and simply show less.
 */
@Component
public class Viewer {
  private final JdbcTemplate db;
  public Viewer(JdbcTemplate db) { this.db = db; }

  static String role(Authentication auth) {
    if (auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) return "";
    var roles = auth.getAuthorities().stream().map(a -> a.getAuthority()).toList();
    return roles.contains("ROLE_ADMIN") ? "ADMIN" : roles.contains("ROLE_USER") ? "USER" : "TEST";
  }

  public String role() { return role(SecurityContextHolder.getContext().getAuthentication()); }
  public boolean admin() { return "ADMIN".equals(role()); }

  /** Shared definitions (official holidays, task subtypes) are changed only by the super admin. */
  public static boolean superAdmin() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return auth != null && auth.getAuthorities().stream().anyMatch(a -> "ROLE_SUPER_ADMIN".equals(a.getAuthority()));
  }

  /** Read caches are shared, so answers that differ per team or viewer must be kept apart by this key. */
  public static String scope(Authentication auth) {
    String role = role(auth);
    String team = Tenant.present() ? "t" + Tenant.id() + ":" : "t?:";
    return team + ("USER".equals(role) ? "user:" + auth.getName() : role.toLowerCase(Locale.ROOT));
  }

  /** Blank when the account is not linked to a team member; such a user then sees no personal rows. */
  public String memberId() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (auth == null) return "";
    String name = auth.getName();
    return RequestMemo.get("viewer:member:" + name, () -> {
      var ids = db.queryForList("SELECT member_id FROM app_user WHERE username=?", String.class, name);
      return ids.isEmpty() ? "" : Objects.toString(ids.getFirst(), "");
    });
  }

  public boolean sees(Object memberId) {
    String role = role();
    if ("ADMIN".equals(role)) return true;
    if (!"USER".equals(role) || memberId == null) return false;
    String own = memberId();
    return !own.isBlank() && own.equals(memberId.toString());
  }

  public <T extends Map<String, Object>> List<T> own(List<T> rows) {
    if (rows == null || admin()) return rows;
    return rows.stream().filter(row -> sees(row.get("memberId"))).toList();
  }
}
