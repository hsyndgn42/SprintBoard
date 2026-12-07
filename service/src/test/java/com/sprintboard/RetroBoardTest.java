package com.sprintboard;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:retroboard;DB_CLOSE_DELAY=-1","sprintboard.jira.worker-enabled=false","sprintboard.slack.worker-enabled=false",
    "sprintboard.auto-backup.enabled=false"})
@AutoConfigureMockMvc
class RetroBoardTest {
  @Autowired MockMvc mvc; @Autowired JdbcTemplate db; @Autowired RetroActionService retro;

  @BeforeEach void setup() {
    for (String table : List.of("retro_board","retro_action","sprint_retro")) db.update("DELETE FROM " + table);
    db.update("MERGE INTO sprint(id,number,name,goal,start_date,end_date,status,story_points_available) KEY(id) VALUES('rb-old',9801,'Sprint Eski','',DATE '2026-10-01',DATE '2026-10-14','completed',FALSE)");
    db.update("MERGE INTO sprint(id,number,name,goal,start_date,end_date,status,story_points_available) KEY(id) VALUES('rb-new',9802,'Sprint Yeni','',DATE '2026-10-15',DATE '2026-10-28','active',FALSE)");
  }

  @Test void boardShowsSprintNotesMergedUntilSavedThenKeepsItsOwn() {
    db.update("INSERT INTO sprint_retro(sprint_id,worked_well,improve,actions,updated_at) VALUES('rb-old','','Eski iyileştirme','',CURRENT_TIMESTAMP)");
    db.update("INSERT INTO sprint_retro(sprint_id,worked_well,improve,actions,updated_at) VALUES('rb-new','','Yeni iyileştirme','',CURRENT_TIMESTAMP)");
    var merged = retro.notes(); String improve = merged.get("improve").toString();
    assertEquals(true, merged.get("merged"));
    assertTrue(improve.indexOf("Sprint Yeni") < improve.indexOf("Sprint Eski"), "newest sprint first");
    assertTrue(improve.contains("Eski iyileştirme") && improve.contains("Yeni iyileştirme"));
    var saved = retro.saveNotes(Map.of("workedWell","Eşli çalışma","improve","Tek pano","actions",""));
    assertEquals(false, saved.get("merged")); assertEquals("Tek pano", retro.notes().get("improve"));
  }

  @Test void actionsLiveWithoutASprintAndOldOnesKeepTheirSource() {
    db.update("INSERT INTO retro_action(id,sprint_id,title,description,status,created_at,updated_at) VALUES('rb-legacy','rb-old','Eski aksiyon','','OPEN',CURRENT_TIMESTAMP,CURRENT_TIMESTAMP)");
    var created = retro.create(new HashMap<>(Map.of("title","Yeni aksiyon","status","OPEN")));
    assertNull(created.get("sprintId"));
    var updated = new HashMap<String,Object>(created); updated.put("status","DONE");
    assertEquals("DONE", retro.update(created.get("id").toString(), updated).get("status"));
    var legacy = retro.list().stream().filter(a -> "rb-legacy".equals(a.get("id"))).findFirst().orElseThrow();
    assertEquals("Sprint Eski", legacy.get("sprintName"));
    assertEquals(2, retro.list().size());
  }

  @Test void dueDateRoundTripsAndActionsCanBeDeleted() {
    var created = retro.create(new HashMap<>(Map.of("title","Tarihli","status","OPEN","dueDate","2026-12-20")));
    assertEquals("2026-12-20", created.get("dueDate"));
    var changed = new HashMap<String,Object>(created); changed.put("dueDate","2027-01-05");
    assertEquals("2027-01-05", retro.update(created.get("id").toString(), changed).get("dueDate"));
    assertTrue(retro.delete(created.get("id").toString()));
    assertFalse(retro.delete(created.get("id").toString()));
    assertTrue(retro.list().isEmpty());
  }

  @Test void everyoneReadsButOnlyAdminsWrite() throws Exception {
    mvc.perform(get("/api/retro").with(user("t").roles("TEST"))).andExpect(status().isOk());
    mvc.perform(get("/api/retro/actions").with(user("u").roles("USER"))).andExpect(status().isOk());
    mvc.perform(put("/api/retro").with(user("u").roles("USER")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error").value("Bu işlem için yönetici yetkisi gerekli."));
    mvc.perform(put("/api/retro").with(user("a").roles("ADMIN")).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden())
        .andExpect(jsonPath("$.error").value(org.hamcrest.Matchers.startsWith("Oturumun güvenlik anahtarı geçersiz")));
    mvc.perform(post("/api/retro/actions").with(user("u").roles("USER")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{}")).andExpect(status().isForbidden());
    mvc.perform(delete("/api/retro/actions/x").with(user("u").roles("USER")).with(csrf())).andExpect(status().isForbidden());
    mvc.perform(delete("/api/retro/actions/missing").with(user("a").roles("ADMIN")).with(csrf())).andExpect(status().isNotFound());
    mvc.perform(put("/api/retro").with(user("a").roles("ADMIN")).with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"workedWell\":\"x\"}"))
        .andExpect(status().isOk()).andExpect(jsonPath("$.workedWell").value("x"));
  }
}
