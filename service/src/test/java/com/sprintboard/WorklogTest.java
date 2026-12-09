package com.sprintboard;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:worklog;DB_CLOSE_DELAY=-1","sprintboard.jira.worker-enabled=false","sprintboard.slack.worker-enabled=false",
    "sprintboard.auto-backup.enabled=false","sprintboard.jira.encryption-key=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA="})
@AutoConfigureMockMvc
class WorklogTest {
  static final String PASS = "worklog-test-only-123", BASE = "https://jira.test";
  @Autowired MockMvc mvc; @Autowired JdbcTemplate db; @Autowired ObjectMapper mapper; @Autowired WorklogService worklog;
  @MockitoBean JiraTransport transport;
  MockHttpSession user;

  @BeforeEach void setup() throws Exception {
    for (String table : List.of("worklog_entry","user_jira_token","jira_subtask_link","assignment","non_working_day","login_throttle","app_user")) db.update("DELETE FROM " + table);
    db.update("DELETE FROM leave_record WHERE member_id='wl-member'");
    db.update("DELETE FROM sprint_task WHERE sprint_id='wl-sprint'");
    db.update("DELETE FROM jira_issue_link WHERE local_id LIKE 'wl-%'");
    db.update("DELETE FROM backlog_item WHERE id LIKE 'wl-%'");
    db.update("MERGE INTO jira_config(id,base_url,project_key,defect_jql,field_defaults) KEY(id) VALUES(1,?,'VB','','{}')", BASE);
    db.update("MERGE INTO member(id,name,title,role,team_role,engagement,active,jira_username) KEY(id) VALUES('wl-member','Ali Worklog','Developer','DEV','MEMBER','CORE',TRUE,'ali.j')");
    db.update("MERGE INTO sprint(id,number,name,goal,start_date,end_date,status,story_points_available) KEY(id) VALUES('wl-sprint',9901,'WL Sprint','',DATE '2026-11-02',DATE '2026-11-13','active',FALSE)");
    task("bau", "Toplantılar", "BAU", "MEETING", "todo", 10, "VB-10");
    task("a", "A işi", "DEV", null, "done", 20, "VB-11");
    task("b", "B işi", "DEV", null, "todo", 50, "VB-12");
    task("c", "C işi", "DEV", null, "todo", 4, null);
    db.update("INSERT INTO non_working_day(id,day_date,title,member_id) VALUES('wl-holiday',DATE '2026-11-05','Tatil',NULL)");
    db.update("INSERT INTO leave_record(id,member_id,sprint_id,days,precision_label,status,start_on,end_on) VALUES('wl-leave','wl-member','wl-sprint',1,'EXACT','APPROVED',DATE '2026-11-12',DATE '2026-11-12')");
    mvc.perform(post("/api/auth/setup").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json(Map.of("username","admin","password",PASS)))).andExpect(status().isCreated());
    var admin = login("admin");
    mvc.perform(body(post("/api/admin/users"), admin, Map.of("username","ali","password",PASS))).andExpect(status().isCreated());
    mvc.perform(body(put("/api/admin/users/ali/member"), admin, Map.of("memberId","wl-member"))).andExpect(status().isOk());
    user = login("ali");
    var me = mapper.createObjectNode().put("name","ali.j").put("key","JIRAUSER7").put("displayName","Ali");
    when(transport.get(eq(BASE), eq("tok-ali"), eq("/rest/api/2/myself"), any())).thenReturn(me);
    when(transport.get(eq(BASE), eq("tok-x"), eq("/rest/api/2/myself"), any())).thenReturn(mapper.createObjectNode().put("name","veli.j"));
    // VB-12 plays a PBI: the sender has to find the person's subtask under it.
    when(transport.get(eq(BASE), any(), startsWith("/rest/api/2/issue/"), any())).thenAnswer(call -> {
      String key = call.getArgument(2, String.class).replaceAll(".*/", "");
      var issue = mapper.createObjectNode().put("id", "5" + key.replaceAll(".*-", ""));
      issue.putObject("fields").putObject("issuetype").put("subtask", !List.of("VB-12","VB-13").contains(key));
      return issue;
    });
    when(transport.post(eq(BASE), any(), eq(WorklogService.TEMPO + "/search"), any())).thenReturn(mapper.createArrayNode());
    var search = mapper.createObjectNode();
    search.putArray("issues").addObject().put("id", "5120").put("key", "VB-120");
    when(transport.get(eq(BASE), any(), eq("/rest/api/2/search"), argThat(q -> q != null && "parent = VB-12 AND assignee = currentUser() ORDER BY created ASC".equals(q.get("jql"))))).thenReturn(search);
  }

  void task(String id, String title, String category, String subtype, String status, double hours, String key) {
    db.update("INSERT INTO backlog_item(id,title,criteria,work_kind,type,state,created_at,task_category,task_subtype) VALUES(?,?,'','DEV','DEV','IN_SPRINT',CURRENT_TIMESTAMP,?,?)", "wl-" + id, title, category, subtype);
    db.update("INSERT INTO sprint_task(id,sprint_id,backlog_id,title,criteria,type,work_kind,status,task_category,task_subtype) VALUES(?,'wl-sprint',?,?,'','DEV','DEV',?,?,?)", "wl-" + id, "wl-" + id, title, status, category, subtype);
    db.update("INSERT INTO assignment(id,task_id,member_id,estimated_hours) VALUES(?,?,'wl-member',?)", "wl-a-" + id, "wl-" + id, hours);
    if (key != null) db.update("INSERT INTO jira_subtask_link(id,task_id,member_id,jira_issue_key,created_at) VALUES(?,?,'wl-member',?,'now')", "wl-l-" + id, "wl-" + id, key);
  }
  String json(Object value) throws Exception { return mapper.writeValueAsString(value); }
  MockHttpSession login(String name) throws Exception { return (MockHttpSession) mvc.perform(formLogin().user(name).password(PASS)).andReturn().getRequest().getSession(false); }
  MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, MockHttpSession session, Object value) throws Exception {
    return request.session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json(value));
  }
  JsonNode plan() throws Exception {
    return mapper.readTree(mvc.perform(get("/api/self/worklog/plan").param("sprintId","wl-sprint").session(user)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
  }

  @Test void tokenMustBelongToTheLinkedMember() throws Exception {
    mvc.perform(get("/api/self/jira-token").session(user)).andExpect(jsonPath("$.configured").value(false));
    mvc.perform(body(put("/api/self/jira-token"), user, Map.of("token","tok-x"))).andExpect(status().isBadRequest());
    mvc.perform(body(put("/api/self/jira-token"), user, Map.of("token","tok-ali"))).andExpect(status().isOk()).andExpect(jsonPath("$.jiraName").value("ali.j"));
    assertNotEquals("tok-ali", db.queryForObject("SELECT token_secret FROM user_jira_token WHERE username='ali'", String.class));
    mvc.perform(get("/api/self/jira-token").session(user)).andExpect(jsonPath("$.configured").value(true)).andExpect(jsonPath("$.token").doesNotExist());
    mvc.perform(delete("/api/self/jira-token").session(user).with(csrf())).andExpect(status().isNoContent());
    mvc.perform(get("/api/self/jira-token").session(user)).andExpect(jsonPath("$.configured").value(false));
  }

  @Test void planFillsWorkingDaysWithRoutineWorkSpreadAndTasksInOrder() throws Exception {
    var plan = plan();
    // 10 weekdays minus one holiday and one leave day, 8 hours each.
    assertEquals(8, plan.path("days").size());
    assertFalse(plan.path("days").toString().contains("2026-11-05")); assertFalse(plan.path("days").toString().contains("2026-11-12"));
    assertEquals(64.0, plan.path("plannedHours").asDouble()); assertEquals(16.0, plan.path("unplacedHours").asDouble());
    assertEquals("C işi", plan.path("skipped").get(0).path("title").asText());
    var rows = plan.path("rows");
    assertEquals("VB-10", rows.get(0).path("issueKey").asText());
    assertEquals(1.25, rows.get(0).path("cells").path("2026-11-02").asDouble());
    assertEquals(6.75, rows.get(1).path("cells").path("2026-11-02").asDouble());
    assertEquals(6.5, rows.get(1).path("cells").path("2026-11-04").asDouble());
    assertEquals(0.25, rows.get(2).path("cells").path("2026-11-04").asDouble());
  }

  @Test void submitQueuesOnceAndWorkerSendsEachDayWithThePersonsToken() throws Exception {
    mvc.perform(body(post("/api/self/worklog/submit"), user, Map.of("sprintId","wl-sprint"))).andExpect(status().isBadRequest());
    mvc.perform(body(put("/api/self/jira-token"), user, Map.of("token","tok-ali"))).andExpect(status().isOk());
    int queued = mapper.readTree(mvc.perform(body(post("/api/self/worklog/submit"), user, Map.of("sprintId","wl-sprint"))).andExpect(status().isOk())
        .andReturn().getResponse().getContentAsString()).path("queued").asInt();
    assertTrue(queued > 0);
    mvc.perform(body(post("/api/self/worklog/submit"), user, Map.of("sprintId","wl-sprint"))).andExpect(status().isBadRequest());
    assertEquals(0.0, plan().path("plannedHours").asDouble());

    when(transport.post(eq(BASE), eq("tok-ali"), anyString(), any())).thenReturn(mapper.createArrayNode().add(mapper.createObjectNode().put("tempoWorklogId",901)));
    while (worklog.sendNext()) { }
    var sent = ArgumentCaptor.forClass(JsonNode.class);
    verify(transport, times(queued)).post(eq(BASE), eq("tok-ali"), eq(WorklogService.TEMPO), sent.capture());
    assertTrue(sent.getAllValues().stream().allMatch(b -> b.path("worker").asText().equals("JIRAUSER7")));
    assertTrue(sent.getAllValues().stream().anyMatch(b -> b.path("originTaskId").asLong() == 511 && b.path("started").asText().equals("2026-11-02")));
    assertTrue(sent.getAllValues().stream().anyMatch(b -> b.path("originTaskId").asLong() == 5120));
    assertFalse(sent.getAllValues().stream().anyMatch(b -> b.path("originTaskId").asLong() == 512), "a PBI never receives the time");
    assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM worklog_entry WHERE issue_key='VB-12'", Integer.class));
    assertEquals(queued, db.queryForObject("SELECT COUNT(*) FROM worklog_entry WHERE status='SENT' AND jira_worklog_id='901'", Integer.class));
  }

  @Test void rejectedTokenFailsTheRestAndCanBeRetriedOrCancelled() throws Exception {
    mvc.perform(body(put("/api/self/jira-token"), user, Map.of("token","tok-ali"))).andExpect(status().isOk());
    mvc.perform(body(post("/api/self/worklog/submit"), user, Map.of("sprintId","wl-sprint"))).andExpect(status().isOk());
    when(transport.post(any(), any(), anyString(), any())).thenThrow(new JiraTransport.Rejected("Jira tokenı geçersiz veya yetkisiz. Ayarlardan yeni bir token girin."));
    assertTrue(worklog.sendNext());
    assertFalse(worklog.sendNext());
    verify(transport, times(1)).post(any(), any(), eq(WorklogService.TEMPO), any());
    assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM worklog_entry WHERE status<>'FAILED'", Integer.class));
    mvc.perform(body(post("/api/self/worklog/retry"), user, Map.of("sprintId","wl-sprint"))).andExpect(status().isOk());
    assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM worklog_entry WHERE status<>'PENDING'", Integer.class));
    mvc.perform(body(post("/api/self/worklog/cancel"), user, Map.of("sprintId","wl-sprint"))).andExpect(status().isOk());
    assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM worklog_entry", Integer.class));
  }

  /** BAU keeps one subtask for its nominated person; everybody else's hours go onto it rather than failing. */
  @Test void routineHoursWithoutAnOwnSubtaskGoOntoTheBauKeepersSubtask() throws Exception {
    db.update("MERGE INTO member(id,name,title,role,team_role,engagement,active,jira_username) KEY(id) VALUES('wl-keeper','Bau Sorumlusu','Developer','DEV','MEMBER','CORE',TRUE,'bau.j')");
    db.update("DELETE FROM jira_subtask_link WHERE task_id='wl-bau'");
    db.update("INSERT INTO jira_subtask_link(id,task_id,member_id,jira_issue_id,jira_issue_key,created_at) VALUES('wl-l-keeper','wl-bau','wl-keeper',777,'VB-99','now')");
    db.update("INSERT INTO jira_issue_link(id,local_kind,local_id,jira_issue_id,jira_issue_key,state,created_at,updated_at) VALUES('wl-il-bau','backlog','wl-bau',513,'VB-13','SENT','t','t')");
    when(transport.get(eq(BASE), any(), eq("/rest/api/2/search"), argThat(q -> q != null && String.valueOf(q.get("jql")).startsWith("parent = VB-13"))))
        .thenReturn(mapper.createObjectNode().set("issues", mapper.createArrayNode()));
    mvc.perform(body(put("/api/self/jira-token"), user, Map.of("token","tok-ali"))).andExpect(status().isOk());
    mvc.perform(body(post("/api/self/worklog/submit"), user, Map.of("sprintId","wl-sprint"))).andExpect(status().isOk());
    when(transport.post(eq(BASE), eq("tok-ali"), anyString(), any())).thenReturn(mapper.createArrayNode().add(mapper.createObjectNode().put("tempoWorklogId",902)));
    while (worklog.sendNext()) { }

    assertEquals(0, db.queryForObject("SELECT COUNT(*) FROM worklog_entry WHERE status<>'SENT'", Integer.class));
    assertTrue(db.queryForObject("SELECT COUNT(*) FROM worklog_entry WHERE task_id='wl-bau' AND issue_key='VB-99'", Integer.class) > 0);
    var sent = ArgumentCaptor.forClass(JsonNode.class);
    verify(transport, atLeastOnce()).post(eq(BASE), eq("tok-ali"), anyString(), sent.capture());
    assertTrue(sent.getAllValues().stream().anyMatch(b -> b.path("originTaskId").asLong() == 777));
    assertFalse(sent.getAllValues().stream().anyMatch(b -> b.path("originTaskId").asLong() == 513), "a PBI never receives the time");
  }

  /** Time typed into Tempo by hand fills the day, so the plan never pushes a day past its length. */
  @Test void hoursAlreadyInTempoFillTheDayButOurOwnSentRowsAreNotCountedTwice() throws Exception {
    mvc.perform(body(put("/api/self/jira-token"), user, Map.of("token","tok-ali"))).andExpect(status().isOk());
    db.update("INSERT INTO worklog_entry(id,sprint_id,task_id,member_id,username,task_title,issue_key,work_day,hours,status,created_at,jira_worklog_id) VALUES('wl-own','wl-sprint','wl-b','wl-member','ali','B işi','VB-120',DATE '2026-11-03',4,'SENT','t','901')");
    var tempo = mapper.createArrayNode();
    tempo.addObject().put("tempoWorklogId", 5000).put("started", "2026-11-02 00:00:00.000").put("timeSpentSeconds", 6 * 3600);
    tempo.addObject().put("tempoWorklogId", 901).put("started", "2026-11-03 00:00:00.000").put("timeSpentSeconds", 4 * 3600);
    when(transport.post(eq(BASE), eq("tok-ali"), eq(WorklogService.TEMPO + "/search"), any())).thenReturn(tempo);

    var plan = plan();
    assertEquals("", plan.path("tempoWarning").asText());
    assertEquals(6.0, plan.path("loggedElsewhere").path("2026-11-02").asDouble());
    assertTrue(plan.path("loggedElsewhere").path("2026-11-03").isMissingNode());
    double nov2 = 0, nov3 = 0;
    for (var row : plan.path("rows")) { nov2 += row.path("cells").path("2026-11-02").asDouble(); nov3 += row.path("cells").path("2026-11-03").asDouble(); }
    assertEquals(2.0, nov2);
    assertEquals(4.0, nov3);

    when(transport.post(eq(BASE), eq("tok-ali"), eq(WorklogService.TEMPO + "/search"), any())).thenThrow(new JiraTransport.Rejected("Jira bu işleme yetki vermedi (403)."));
    assertFalse(plan().path("tempoWarning").asText().isBlank());
    mvc.perform(body(post("/api/self/worklog/submit"), user, Map.of("sprintId","wl-sprint"))).andExpect(status().isBadRequest());
    assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM worklog_entry", Integer.class));
  }
}