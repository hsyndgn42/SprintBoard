package com.sprintboard;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Path;
import java.time.*;
import java.util.*;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** A task taken out of a sprint leaves the Jira sprint for the Jira backlog as well. */
class JiraSprintRemovalTest {
 @TempDir Path folder;
 JdbcTemplate db; JiraConfigStore configs; JiraTransport transport; JiraSprintService service;
 ObjectMapper mapper=new ObjectMapper();
 Clock clock=Clock.fixed(Instant.parse("2026-12-08T09:00:00Z"),ZoneOffset.UTC);

 @BeforeEach void setup()throws Exception{
  var ds=new DriverManagerDataSource("jdbc:h2:mem:jira-sprint-removal-"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
  Flyway.configure().dataSource(ds).load().migrate();
  db=new DatabaseConfiguration().jdbcTemplate(ds);
  configs=new JiraConfigStore(db,new JiraSecretVault("",folder.resolve("key").toString()));
  transport=mock(JiraTransport.class);
  service=new JiraSprintService(db,configs,transport,mapper,clock);
  var settings=new JiraSettingsService(configs,transport,db,mapper,clock,new JiraAssignmentService(db,configs,transport,mapper,clock));
  var input=new LinkedHashMap<String,Object>();
  input.put("baseUrl","https://jira.local");input.put("projectKey","VBCRF");input.put("boardId","7");
  input.put("defectJql","");input.put("fieldDefaults","{}");input.put("enabled",true);input.put("version",0);input.put("pat","secret-pat");
  settings.save(input);
  when(transport.post(anyString(),anyString(),anyString(),any())).thenReturn(mapper.readTree("{}"));
  sprint("sprint-19",19,"active",55);
  db.update("INSERT INTO backlog_item(id,roadmap_id,title,criteria,work_kind,type,state,estimated_hours,created_at,size_code,task_category,priority) "
    +"VALUES('backlog-1',NULL,'Fatura ekranı','x','FEATURE','DEV','Ready',16,CURRENT_TIMESTAMP,'MEDIUM','DEV','HIGH')");
  db.update("INSERT INTO jira_issue_link(id,local_kind,local_id,jira_issue_id,jira_issue_key,state,created_at,updated_at) "
    +"VALUES('link-1','backlog','backlog-1',9001,'VBCRF-1001','SENT','t','t')");
  placed("sprint-19");
 }

 void sprint(String id,int number,String status,long jiraSprintId){
  db.update("INSERT INTO sprint(id,number,name,goal,start_date,end_date,status,story_points_available,jira_sprint_id,jira_sprint_name,jira_sprint_state) "
    +"VALUES(?,?,?,'','2026-12-08','2026-12-19',?,false,?,?,'SENT')",id,number,"Sprint "+number,status,jiraSprintId,"Sprint "+number);
 }
 void placed(String sprintId){
  db.update("INSERT INTO jira_sprint_issue(sprint_id,backlog_id,jira_issue_key,placed_at) VALUES(?,'backlog-1','VBCRF-1001','t')",sprintId);
 }
 void inSprint(String sprintId){
  db.update("INSERT INTO sprint_task(id,sprint_id,backlog_id,title,criteria,type,work_kind,status,estimated_hours,remaining_hours,external_id,size_code,task_category) "
    +"VALUES(?,?,'backlog-1','Fatura ekranı','x','DEV','FEATURE','todo',16,16,'','MEDIUM','DEV')","task-"+sprintId,sprintId);
 }
 int rows(){return db.queryForObject("SELECT COUNT(*) FROM jira_sprint_issue WHERE sprint_id='sprint-19'",Integer.class);}

 @Test void aRemovedTaskSendsItsPbiBackToTheJiraBacklog(){
  service.removed("sprint-19","backlog-1");
  service.syncNext();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).post(anyString(),anyString(),eq("/rest/agile/1.0/backlog/issue"),body.capture());
  assertEquals("VBCRF-1001",body.getValue().path("issues").path(0).asText());
  assertEquals(0,rows(),"once moved, a later re-plan has to place it again");
 }

 @Test void aTaskPutBackBeforeTheMoveRanStaysInTheSprint(){
  service.removed("sprint-19","backlog-1");
  inSprint("sprint-19");
  service.syncNext();

  verify(transport,never()).post(anyString(),anyString(),eq("/rest/agile/1.0/backlog/issue"),any());
  assertEquals(1,rows());
  assertNull(db.queryForObject("SELECT removed_at FROM jira_sprint_issue WHERE sprint_id='sprint-19'",String.class));
 }

 @Test void aPbiAlreadyPlacedInAnotherOpenSprintIsNotPulledOut(){
  sprint("sprint-20",20,"planned",56);
  placed("sprint-20");
  inSprint("sprint-20");
  service.removed("sprint-19","backlog-1");
  service.syncNext();

  verify(transport,never()).post(anyString(),anyString(),eq("/rest/agile/1.0/backlog/issue"),any());
  assertEquals(0,rows());
 }
}
