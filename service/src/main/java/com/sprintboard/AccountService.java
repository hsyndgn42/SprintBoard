package com.sprintboard;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AccountService implements UserDetailsService {
  private final JdbcTemplate jdbc;
  private final PasswordEncoder encoder;
  private final ObjectMapper mapper;

  public AccountService(JdbcTemplate jdbc, PasswordEncoder encoder, ObjectMapper mapper) {
    this.jdbc = jdbc;
    this.encoder = encoder;
    this.mapper = mapper;
  }

  /** The super admin's login; no team account may take it. */
  static final String SUPER_ADMIN_NAME = "admin";

  static String username(Map<String, String> input) {
    String value = java.util.Objects.toString(input.get("username"), "").trim().toLowerCase(Locale.ROOT);
    if (!value.matches("[a-z0-9._-]{3,80}"))
      throw new IllegalArgumentException("Kullanıcı adı 3–80 karakter olmalı; harf, rakam, nokta, tire ve alt çizgi kullanılabilir.");
    if (SUPER_ADMIN_NAME.equals(value)) throw new IllegalArgumentException("\"admin\" kullanıcı adı süper yöneticiye ayrılmıştır.");
    return value;
  }

  private String password(Map<String, String> input) {
    return PasswordPolicy.validate(input.get("password"));
  }

  @Transactional
  public void changeOwnPassword(AccountPrincipal principal, Map<String, String> input) {
    String next = password(input);
    if (!next.equals(input.get("confirmation"))) throw new IllegalArgumentException("Yeni şifreler eşleşmiyor.");
    String current = java.util.Objects.toString(input.get("currentPassword"), "");
    var rows = jdbc.query("SELECT password_hash,session_version,active FROM app_user WHERE username=? FOR UPDATE",
        (rs,row) -> new Object[]{rs.getString(1),rs.getLong(2),rs.getBoolean(3)}, principal.getUsername());
    if (rows.isEmpty() || !(boolean)rows.getFirst()[2] || (long)rows.getFirst()[1] != principal.sessionVersion())
      throw new IllegalStateException("Oturum geçersizleşti. Yeniden giriş yapın.");
    String hash = (String)rows.getFirst()[0];
    if (current.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 72 || !encoder.matches(current, hash))
      throw new IllegalArgumentException("Mevcut şifre doğrulanamadı.");
    if (encoder.matches(next, hash)) throw new IllegalArgumentException("Yeni şifre mevcut şifreden farklı olmalı.");
    jdbc.update("UPDATE app_user SET password_hash=?,must_change_password=false,session_version=session_version+1 WHERE username=?", encoder.encode(next), principal.getUsername());
    audit(principal.getUsername(), "PASSWORD_CHANGED");
  }

  /** ADMIN manages everything, USER works on their own tasks and requests, TEST only looks and never sees personal data. */
  static final List<String> ROLES = List.of("ADMIN", "USER", "TEST");

  private static String role(Object value) {
    String role = java.util.Objects.toString(value, "USER").trim().toUpperCase(Locale.ROOT);
    if (!ROLES.contains(role)) throw new IllegalArgumentException("Rol Admin, Kullanıcı veya Test olmalı.");
    return role;
  }

  @Transactional
  public Map<String, Object> createUser(Map<String, String> input) {
    String name = username(input), role = role(input.getOrDefault("role", "USER"));
    // User names are global because login happens before a team is known.
    if (jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE username=?", Integer.class, name) != 0)
      throw new IllegalArgumentException("Bu kullanıcı adı zaten var.");
    jdbc.update("INSERT INTO app_user(username,password_hash,role,tenant_id) VALUES (?,?,?,?)", name, encoder.encode(password(input)), role, Tenant.id());
    audit(name, "ADMIN".equals(role) ? "ADMIN_CREATED" : "USER_CREATED");
    return Map.of("username", name, "role", role, "active", true);
  }

  public List<Map<String, Object>> users() {
    return jdbc.query("SELECT username,role,active,created_at,member_id FROM app_user WHERE tenant_id=? ORDER BY role,username",
        (rs, row) -> Map.of("username", rs.getString("username"), "role", rs.getString("role"),
            "memberId", java.util.Objects.toString(rs.getString("member_id"),""), "active", rs.getBoolean("active"),             "createdAt", rs.getTimestamp("created_at").toInstant().toString()), Tenant.id());
  }

              /** What every request needs to know about its account, in one query. */
              record SessionState(boolean valid, boolean mustChangePassword) {}

              public SessionState sessionState(AccountPrincipal principal) {
                // A deactivated team signs its users out; the super admin has no team of its own.
                var rows = jdbc.query("SELECT u.must_change_password FROM app_user u LEFT JOIN team t ON t.id=u.tenant_id"
                    + " WHERE u.username=? AND u.active=true AND u.session_version=? AND (u.tenant_id IS NULL OR t.active=true)",
                    (rs, row) -> rs.getBoolean(1), principal.getUsername(), principal.sessionVersion());
                return rows.isEmpty() ? new SessionState(false, false) : new SessionState(true, rows.getFirst());
              }

  private static String actor() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return auth == null ? "" : auth.getName();
  }

  /**
   * Locks the target row and every active admin row, so two admins demoting or disabling each other
   * at the same moment cannot both pass the "another admin remains" check.
   */
  private String lockTarget(String name) {
    var roles = jdbc.queryForList("SELECT role FROM app_user WHERE username=? AND tenant_id=? FOR UPDATE", String.class, name, Tenant.id());
    if (roles.isEmpty()) throw new IllegalArgumentException("Kullanıcı bulunamadı.");
    jdbc.queryForList("SELECT username FROM app_user WHERE role='ADMIN' AND active=true AND tenant_id=? FOR UPDATE", String.class, Tenant.id());
    return roles.getFirst();
  }

  private void requireAnotherAdmin(String name) {
    if (jdbc.queryForObject(    "SELECT COUNT(*) FROM app_user WHERE role='ADMIN' AND active=true AND username<>? AND tenant_id=?", Integer.class, name, Tenant.id()) == 0)
          throw new IllegalArgumentException("Ekipte en az bir aktif yönetici (PO) kalmalı. Önce başka bir kullanıcıyı yönetici yapın.");
  }

  @Transactional
  public void setActive(String name, Boolean active) {
    if (active == null) throw new IllegalArgumentException("Hesap durumu zorunlu.");
    if (name.equals(actor())) throw new IllegalArgumentException("Kendi hesabınızı pasife alamazsınız.");
    String role = lockTarget(name);
    if (!active && "ADMIN".equals(role)) requireAnotherAdmin(name);
    int changed = jdbc.update("UPDATE app_user SET active=?,session_version=session_version+1 WHERE username=? AND active<>? AND tenant_id=?", active, name, active, Tenant.id());
    if (changed > 0) audit(name, active ? "USER_ENABLED" : "USER_DISABLED");
  }

  @Transactional
  public void setRole(String name, Object value) {
    String next = role(value);
    if (name.equals(actor())) throw new IllegalArgumentException("Kendi rolünüzü değiştiremezsiniz; başka bir yönetici değiştirebilir.");
    String current = lockTarget(name);
    if (current.equals(next)) return;
    if ("ADMIN".equals(current)) requireAnotherAdmin(name);
    // A new session version signs the user out, so the new permissions apply from the next login.
    // A test account never acts as a team member, so its member link goes with the role change.
    if ("TEST".equals(next)) jdbc.update("UPDATE app_user SET role=?,    member_id=NULL,session_version=session_version+1 WHERE username=? AND tenant_id=?", next, name, Tenant.id());
        else jdbc.update("UPDATE app_user SET role=?,session_version=session_version+1 WHERE username=? AND tenant_id=?", next, name, Tenant.id());
    audit(name, "ROLE_" + current + "_TO_" + next);
  }

  @Transactional
  public void resetPassword(String name, Map<String, String> input) {
    String encoded = encoder.encode(password(input));
    if (name.equals(actor())) throw new IllegalArgumentException("Kendi şifrenizi Şifre değiştir ekranından değiştirin.");
    lockTarget(name);
    jdbc.update("UPDATE app_user SET password_hash=?,session_version=session_version+1 WHERE username=? AND tenant_id=?", encoded, name, Tenant.id());
    audit(name, "PASSWORD_RESET");
  }
  void audit(String target, String action) {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    String actor = auth == null || auth.getName().equals("anonymousUser") ? "initial-setup" : auth.getName();
    try {
      // Never serialize requests or password hashes into the audit trail.
      jdbc.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json,tenant_id) VALUES(CURRENT_TIMESTAMP,'account',?,?,?,?)",
          target, action, mapper.writeValueAsString(Map.of("actor", actor)), Tenant.present() ? Tenant.id() : null);
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
      throw new IllegalStateException("Hesap işlem kaydı oluşturulamadı.");
    }
  }

  public List<Map<String, Object>> events() {
    return jdbc.query("SELECT id,occurred_at,entity_id,action,detail_json FROM audit_event WHERE entity_type='account' AND tenant_id=? ORDER BY id DESC FETCH FIRST 100 ROWS ONLY",
        (rs, row) -> {
          String actor;
          try { actor = mapper.readTree(rs.getString("detail_json")).path("actor").asText(); }
          catch (com.fasterxml.jackson.core.JsonProcessingException e) { actor = "Bilinmiyor"; }
          return Map.of("id", rs.getLong("id"), "occurredAt", rs.getTimestamp("occurred_at").toInstant().toString(),
              "username", rs.getString("entity_id"), "action", rs.getString("action"), "actor", actor);
                      }, Tenant.id());
  }

  @Override
  public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
    String normalized = username.trim().toLowerCase(Locale.ROOT);
    // Users of a deactivated team cannot sign in; their data stays.
    List<UserDetails> users = jdbc.query("SELECT u.username,u.password_hash,u.role,u.active,u.session_version,u.tenant_id,t.active team_active"
        + " FROM app_user u LEFT JOIN team t ON t.id=u.tenant_id WHERE u.username=?",
        (rs, row) -> {
          Integer team = rs.getObject("tenant_id") == null ? null : rs.getInt("tenant_id");
          boolean enabled = rs.getBoolean("active") && (team == null || rs.getBoolean("team_active"));
          return new AccountPrincipal(rs.getString("username"), rs.getString("password_hash"),
              rs.getString("role"), enabled, rs.getLong("session_version"), team);
        }, normalized);
    if (users.isEmpty()) throw new UsernameNotFoundException("Kullanıcı bulunamadı.");
    return users.getFirst();
  }
}
