package com.sprintboard;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:multiteam;DB_CLOSE_DELAY=-1",
    "sprintboard.auto-backup.enabled=false", "sprintboard.slack.digest.scheduler-enabled=false",
    "sprintboard.backup-directory=target/multiteam-backups"})
@AutoConfigureMockMvc
class MultiTeamTest {
  static final String SUPER = "super-admin-secret-1", PO = "team-po-secret-123", TEMP = "temporary-po-secret";
  @Autowired MockMvc mvc;
  @Autowired JdbcTemplate db;
  @Autowired ObjectMapper mapper;
  @Autowired WorkspaceService workspace;
  @Autowired BackupService backups;

  @BeforeEach void superAdminWithKnownPassword() {
    db.update("DELETE FROM login_throttle");
    db.update("UPDATE app_user SET password_hash=?,must_change_password=false WHERE username='admin'", new BCryptPasswordEncoder().encode(SUPER));
  }

  MockHttpSession login(String user, String password) throws Exception {
    return (MockHttpSession) mvc.perform(formLogin().user(user).password(password))
        .andExpect(redirectedUrl("/#/overview")).andReturn().getRequest().getSession();
  }

  String json(Object value) throws Exception { return mapper.writeValueAsString(value); }

  JsonNode read(MockHttpSession session, String path) throws Exception {
    return mapper.readTree(mvc.perform(get(path).session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  }

  /** Creates a team as the super admin and returns the PO's session after the forced password change. */
  record Team(int id, String code, MockHttpSession po) {}
  Team team(MockHttpSession admin) throws Exception {
    String code = "T" + UUID.randomUUID().toString().substring(0, 6).toUpperCase(), po = "po." + code.toLowerCase();
    var created = mapper.readTree(mvc.perform(post("/api/super/teams").session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json(Map.of("code", code, "name", "Ekip " + code, "poUsername", po, "poPassword", TEMP))))
        .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    var first = login(po, TEMP);
    mvc.perform(get("/api/auth/session").session(first)).andExpect(jsonPath("$.mustChangePassword").value(true))
        .andExpect(jsonPath("$.team.code").value(code));
    mvc.perform(get("/api/team").session(first)).andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
    mvc.perform(post("/api/auth/password").session(first).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json(Map.of("currentPassword", TEMP, "password", PO, "confirmation", PO)))).andExpect(status().isNoContent());
    return new Team(created.path("id").asInt(), code, login(po, PO));
  }

  @Test void superAdminStartsWithAdminAdminAndMustReplaceIt() throws Exception {
    db.update("UPDATE app_user SET password_hash=?,must_change_password=true WHERE username='admin'", new BCryptPasswordEncoder().encode("admin"));
    var first = login("admin", "admin");
    mvc.perform(get("/api/team").session(first)).andExpect(status().isForbidden());
    mvc.perform(post("/api/auth/password").session(first).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json(Map.of("currentPassword", "admin", "password", SUPER, "confirmation", SUPER)))).andExpect(status().isNoContent());
    var admin = login("admin", SUPER);
    mvc.perform(get("/api/auth/session").session(admin)).andExpect(jsonPath("$.superAdmin").value(true))
        .andExpect(jsonPath("$.mustChangePassword").value(false));
    mvc.perform(get("/api/team").session(admin)).andExpect(status().isOk());
    // "admin" is reserved for the super admin and can never become a team account.
    mvc.perform(post("/api/admin/users").session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json(Map.of("username", "Admin", "password", PO)))).andExpect(status().isBadRequest());
    mvc.perform(post("/api/super/teams").session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json(Map.of("code", "RESERVED", "name", "x", "poUsername", "admin", "poPassword", PO)))).andExpect(status().isBadRequest());
  }

  @Test void teamsSeeOnlyTheirOwnDataAndCannotReachSuperAdminPages() throws Exception {
    var admin = login("admin", SUPER);
    var payment = team(admin);
    String first = Tenant.call(Tenant.DEFAULT, () -> workspace.createMember(Map.of("name", "İlk ekip üyesi")).get("id").toString());
    String second = Tenant.call(payment.id(), () -> workspace.createMember(Map.of("name", "Payment üyesi")).get("id").toString());

    var members = read(payment.po(), "/api/team").toString();
    assertTrue(members.contains(second));
    assertFalse(members.contains(first));
    mvc.perform(get("/api/team/" + first + "/participation").session(payment.po())).andExpect(status().is4xxClientError());
    mvc.perform(get("/api/super/teams").session(payment.po())).andExpect(status().isForbidden());
    assertEquals(5, db.queryForObject("SELECT COUNT(*) FROM bau_template WHERE tenant_id=?", Integer.class, payment.id()));
    assertEquals(payment.id(), db.queryForObject("SELECT tenant_id FROM member WHERE id=?", Integer.class, second));

    // The super admin works inside whichever team is selected.
    assertFalse(read(admin, "/api/team").toString().contains(second));
    mvc.perform(post("/api/super/selected-team").session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json(Map.of("teamId", payment.id())))).andExpect(status().isNoContent());
    var selected = read(admin, "/api/team").toString();
    assertTrue(selected.contains(second));
    assertFalse(selected.contains(first));

    // A passive team keeps its data but its people are signed out and cannot sign in.
    mvc.perform(put("/api/super/teams/" + payment.id()).session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json(Map.of("active", false)))).andExpect(status().isNoContent());
    mvc.perform(get("/api/team").session(payment.po())).andExpect(status().isUnauthorized());
    mvc.perform(formLogin().user("po." + payment.code().toLowerCase()).password(PO)).andExpect(redirectedUrl("/#/login?error=1"));
    assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM member WHERE id=?", Integer.class, second));
    mvc.perform(post("/api/super/selected-team").session(admin).with(csrf()).contentType(MediaType.APPLICATION_JSON)
        .content(json(Map.of("teamId", payment.id())))).andExpect(status().isBadRequest());
  }

  @Test void aTeamBackupRestoresOnlyThatTeamAndOnlyIntoIt() throws Exception {
    var payment = team(login("admin", SUPER));
    String kept = Tenant.call(Tenant.DEFAULT, () -> workspace.createMember(Map.of("name", "Dokunulmayan üye")).get("id").toString());
    String original = Tenant.call(payment.id(), () -> workspace.createMember(Map.of("name", "Yedekteki üye")).get("id").toString());
    JsonNode backup = Tenant.call(payment.id(), () -> mapper.valueToTree(backups.exportData()));
    assertEquals(payment.code(), backup.path("teamCode").asText());
    String later = Tenant.call(payment.id(), () -> workspace.createMember(Map.of("name", "Sonradan eklenen")).get("id").toString());

    assertThrows(IllegalArgumentException.class, () -> Tenant.call(Tenant.DEFAULT, () -> backups.preview(backup)));
    Tenant.run(payment.id(), () -> {
      var preview = backups.preview(backup);
      ObjectNode request = mapper.createObjectNode().put("confirmation", "GERİ YÜKLE")
          .put("backupFingerprint", preview.get("backupFingerprint").toString())
          .put("currentFingerprint", preview.get("currentFingerprint").toString());
      request.set("backup", backup);
      backups.restore(request);
    });
    assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM member WHERE id=?", Integer.class, original));
    assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM member WHERE id=?", Integer.class, later));
    assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM member WHERE id=? AND tenant_id=?", Integer.class, kept, Tenant.DEFAULT));
  }
}
