package com.sprintboard;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Teams and the super admin's view of them. Team data itself is reached only through {@link Tenant}. */
@Service
public class TeamService {
  private final JdbcTemplate jdbc;
  private final PasswordEncoder encoder;
  private final AccountService accounts;

  public TeamService(JdbcTemplate jdbc, PasswordEncoder encoder, AccountService accounts) {
    this.jdbc = jdbc;
    this.encoder = encoder;
    this.accounts = accounts;
  }

  public boolean isActive(int id) {
    return jdbc.queryForObject("SELECT COUNT(*) FROM team WHERE id=? AND active=true", Integer.class, id) == 1;
  }

  public Integer firstActive() {
    var ids = jdbc.queryForList("SELECT id FROM team WHERE active=true ORDER BY id", Integer.class);
    return ids.isEmpty() ? null : ids.getFirst();
  }

  /** Background workers run once per active team; a passive team's integrations stay quiet. */
  public List<Integer> activeIds() {
    return jdbc.queryForList("SELECT id FROM team WHERE active=true ORDER BY id", Integer.class);
  }

  public Map<String, Object> current() {
    return jdbc.queryForObject("SELECT id,code,name,active FROM team WHERE id=?", (rs, row) -> Map.<String, Object>of(
        "id", rs.getInt("id"), "code", rs.getString("code"), "name", rs.getString("name"), "active", rs.getBoolean("active")), Tenant.id());
  }

  public List<Map<String, Object>> list() {
    return jdbc.query("SELECT t.id,t.code,t.name,t.active,t.created_at,"
        + " (SELECT COUNT(*) FROM app_user u WHERE u.tenant_id=t.id) users,"
        + " (SELECT COUNT(*) FROM member m WHERE m.tenant_id=t.id AND m.active=true) members,"
        + " (SELECT MAX(u.username) FROM app_user u WHERE u.tenant_id=t.id AND u.role='ADMIN' AND u.active=true) po"
        + " FROM team t ORDER BY t.id",
        (rs, row) -> Map.<String, Object>of("id", rs.getInt("id"), "code", rs.getString("code"), "name", rs.getString("name"),
            "active", rs.getBoolean("active"), "createdAt", rs.getTimestamp("created_at").toInstant().toString(),
            "users", rs.getInt("users"), "members", rs.getInt("members"), "po", Objects.toString(rs.getString("po"), "")));
  }

  private static String code(Object value) {
    String code = Objects.toString(value, "").trim().toUpperCase(Locale.ROOT);
    if (!code.matches("[A-Z0-9_-]{2,40}"))
      throw new IllegalArgumentException("Ekip kodu 2–40 karakter olmalı; büyük harf, rakam, tire ve alt çizgi kullanılabilir.");
    return code;
  }

  private static String name(Object value) {
    String name = Objects.toString(value, "").trim();
    if (name.isEmpty() || name.length() > 120) throw new IllegalArgumentException("Ekip adı 1–120 karakter olmalı.");
    return name;
  }

  /** A team starts with its PO account; the PO then adds members, users and integrations. */
  @Transactional
  public synchronized Map<String, Object> create(Map<String, String> input) {
    String code = code(input.get("code")), name = name(input.get("name"));
    String po = AccountService.username(Map.of("username", Objects.toString(input.get("poUsername"), "")));
    String password = PasswordPolicy.validate(input.get("poPassword"));
    if (jdbc.queryForObject("SELECT COUNT(*) FROM team WHERE code=?", Integer.class, code) != 0)
      throw new IllegalArgumentException("Bu ekip kodu zaten var.");
    if (jdbc.queryForObject("SELECT COUNT(*) FROM app_user WHERE username=?", Integer.class, po) != 0)
      throw new IllegalArgumentException("Bu kullanıcı adı zaten var.");
    int id = jdbc.queryForObject("SELECT COALESCE(MAX(id),0)+1 FROM team", Integer.class);
    jdbc.update("INSERT INTO team(id,code,name,active) VALUES (?,?,?,true)", id, code, name);
    // The PO picks a password of their own at first sign-in, since the super admin knows this one.
    jdbc.update("INSERT INTO app_user(username,password_hash,role,tenant_id,must_change_password) VALUES (?,?,'ADMIN',?,true)",
        po, encoder.encode(password), id);
    Tenant.run(id, () -> {
      jdbc.update("INSERT INTO product_setting(tenant_id,setting_key,setting_value) VALUES (?,'team_name',?)", id, name);
      jdbc.update("INSERT INTO product_setting(tenant_id,setting_key,setting_value) VALUES (?,'workspace_initialized','true')", id);
      // Settings code locks this row and team backups require it, as in the original installation.
      jdbc.update("INSERT INTO product_setting(tenant_id,setting_key,setting_value) VALUES (?,'estimation_mode','SIZE_AND_HOURS')", id);
      seedBauTemplates(id);
      accounts.audit(po, "ADMIN_CREATED");
    });
    return Map.of("id", id, "code", code, "name", name, "po", po);
  }

  /**
   * Sprint planning adds one task per active BAU template, and leave capacity hangs on the LEAVE one, so a new
   * team gets the same defaults the original team started with. Template ids are global keys, hence the suffix.
   */
  private void seedBauTemplates(int team) {
    Object[][] defaults = {
        {"leave", "On Leave", "LEAVE", "LEAVE", 0, 10}, {"meeting", "Team Meeting", "MEETING", "CORE", 2, 20},
        {"support", "Team Support", "SUPPORT", "CORE", 2, 30}, {"training", "Training", "TRAINING", "MANUAL", 0, 40},
        {"defect-support", "Defect Support", "DEFECT_SUPPORT", "MANUAL", 0, 50}};
    for (Object[] row : defaults)
      jdbc.update("INSERT INTO bau_template(id,title,work_kind,\"MODE\",days_per_member,active,sort_order,tenant_id) VALUES (?,?,?,?,?,true,?,?)",
          "bau-" + row[0] + "-t" + team, row[1], row[2], row[3], row[4], row[5], team);
  }

  @Transactional
  public void update(int id, Map<String, Object> input) {
    if (jdbc.queryForObject("SELECT COUNT(*) FROM team WHERE id=?", Integer.class, id) == 0)
      throw new IllegalArgumentException("Ekip bulunamadı.");
    if (input.containsKey("name")) {
      String name = name(input.get("name"));
      jdbc.update("UPDATE team SET name=? WHERE id=?", name, id);
      // The top bar reads the team name from the team's own settings.
      if (jdbc.update("UPDATE product_setting SET setting_value=? WHERE tenant_id=? AND setting_key='team_name'", name, id) == 0)
        jdbc.update("INSERT INTO product_setting(tenant_id,setting_key,setting_value) VALUES (?,'team_name',?)", id, name);
    }
    if (input.get("active") instanceof Boolean active) {
      if (!active && activeIds().equals(List.of(id))) throw new IllegalArgumentException("Son aktif ekip pasife alınamaz.");
      // Passive: users are signed out and cannot sign in, workers skip it, all data stays.
      jdbc.update("UPDATE team SET active=? WHERE id=?", active, id);
      Tenant.run(id, () -> accounts.audit("team:" + id, active ? "TEAM_ENABLED" : "TEAM_DISABLED"));
    }
  }
}
