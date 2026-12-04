package com.sprintboard;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestBuilders.formLogin;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:backlogrequest;DB_CLOSE_DELAY=-1","sprintboard.auto-backup.enabled=false"})
@AutoConfigureMockMvc
class BacklogRequestTest {
  @Autowired MockMvc mvc; @Autowired JdbcTemplate db; @Autowired ObjectMapper mapper;
  static final String PASS = "backlog-request-test-123";
  MockHttpSession admin, user, other, tester;

  @BeforeEach void setup() throws Exception {
    db.update("DELETE FROM backlog_request"); db.update("DELETE FROM login_throttle"); db.update("DELETE FROM app_user");
    mvc.perform(post("/api/auth/setup").with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json(Map.of("username","admin","password",PASS)))).andExpect(status().isCreated());
    admin = login("admin");
    for (String[] account : new String[][]{{"ali","USER"},{"veli","USER"},{"tester","TEST"}})
      mvc.perform(body(post("/api/admin/users"), admin, Map.of("username",account[0],"password",PASS,"role",account[1]))).andExpect(status().isCreated());
    user = login("ali"); other = login("veli"); tester = login("tester");
  }
  String json(Object value) throws Exception { return mapper.writeValueAsString(value); }
  MockHttpSession login(String name) throws Exception {
    return (MockHttpSession) mvc.perform(formLogin().user(name).password(PASS)).andReturn().getRequest().getSession(false);
  }
  MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, MockHttpSession session, Object value) throws Exception {
    return request.session(session).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json(value));
  }
  String request(MockHttpSession session, String title) throws Exception {
    String id = UUID.randomUUID().toString();
    mvc.perform(body(post("/api/self/backlog-requests"), session, Map.of("requestId",id,"title",title,"description","Neden gerekli","taskCategory","DEV"))).andExpect(status().isOk());
    return id;
  }

  @Test void userRequestReachesBacklogOnlyAfterAdminApproval() throws Exception {
    long before = db.queryForObject("SELECT COUNT(*) FROM backlog_item", Long.class);
    String id = request(user, "Rapor ekranına filtre");
    assertEquals(before, db.queryForObject("SELECT COUNT(*) FROM backlog_item", Long.class));
    mvc.perform(get("/api/admin/approvals").session(admin)).andExpect(jsonPath("$.queues[?(@.key=='backlog-request')].count").value(1));
    // Users cannot write the backlog directly nor approve requests.
    mvc.perform(body(post("/api/backlog"), user, Map.of("title","x"))).andExpect(status().isForbidden());
    mvc.perform(body(post("/api/admin/backlog-requests/"+id+"/decision"), user, Map.of("action","APPROVE"))).andExpect(status().isForbidden());
    mvc.perform(body(post("/api/admin/backlog-requests/"+id+"/decision"), admin,
        Map.of("action","APPROVE","title","Rapor filtresi","description","Neden gerekli","taskCategory","DEV","size","SMALL","estimatedHours",4,"note","Uygun")))
        .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
    String backlog = db.queryForObject("SELECT backlog_id FROM backlog_request WHERE id=?", String.class, id);
    assertEquals("Rapor filtresi", db.queryForObject("SELECT title FROM backlog_item WHERE id=?", String.class, backlog));
    mvc.perform(body(post("/api/admin/backlog-requests/"+id+"/decision"), admin, Map.of("action","REJECT","note","tekrar"))).andExpect(status().isBadRequest());
    mvc.perform(get("/api/self/backlog-requests?filter=APPROVED").session(user))
        .andExpect(jsonPath("$.items[0].backlogId").value(backlog)).andExpect(jsonPath("$.items[0].decisionNote").value("Uygun"));
  }

  @Test void usersSeeOnlyTheirOwnRequestsAndTestAccountsCannotRequest() throws Exception {
    request(user, "Ali talebi"); request(other, "Veli talebi");
    mvc.perform(get("/api/self/backlog-requests").session(user)).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].title").value("Ali talebi"));
    mvc.perform(get("/api/self/backlog-requests").session(admin)).andExpect(jsonPath("$.total").value(2));
    mvc.perform(get("/api/self/backlog-requests").session(tester)).andExpect(status().isForbidden());
    mvc.perform(body(post("/api/self/backlog-requests"), tester, Map.of("requestId",UUID.randomUUID().toString(),"title","x","description","y","taskCategory","DEV"))).andExpect(status().isForbidden());
  }

  @Test void rejectionNeedsReasonAndInvalidRequestsAreRefused() throws Exception {
    String id = request(user, "Gereksiz iş");
    mvc.perform(body(post("/api/admin/backlog-requests/"+id+"/decision"), admin, Map.of("action","REJECT"))).andExpect(status().isBadRequest());
    mvc.perform(body(post("/api/admin/backlog-requests/"+id+"/decision"), admin, Map.of("action","REJECT","note","Kapsam dışı"))).andExpect(status().isOk());
    assertEquals("REJECTED", db.queryForObject("SELECT status FROM backlog_request WHERE id=?", String.class, id));
    mvc.perform(body(post("/api/self/backlog-requests"), user, Map.of("requestId",UUID.randomUUID().toString(),"title","x","description","y","taskCategory","DEFECT"))).andExpect(status().isBadRequest());
    mvc.perform(body(post("/api/self/backlog-requests"), user, Map.of("requestId","not-a-uuid","title","x","description","y","taskCategory","DEV"))).andExpect(status().isBadRequest());
    mvc.perform(body(post("/api/self/backlog-requests"), user, Map.of("requestId",UUID.randomUUID().toString(),"title","","description","y","taskCategory","DEV"))).andExpect(status().isBadRequest());
  }

  @Test void retriedSubmitDoesNotDuplicate() throws Exception {
    String id = UUID.randomUUID().toString(); var input = Map.of("requestId",id,"title","Tekrar","description","y","taskCategory","DEV");
    mvc.perform(body(post("/api/self/backlog-requests"), user, input)).andExpect(status().isOk());
    mvc.perform(body(post("/api/self/backlog-requests"), user, input)).andExpect(status().isOk());
    mvc.perform(body(post("/api/self/backlog-requests"), other, input)).andExpect(status().isBadRequest());
    assertEquals(1, db.queryForObject("SELECT COUNT(*) FROM backlog_request", Integer.class));
  }
}
