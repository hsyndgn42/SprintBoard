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

/** Covers the owner and the per-person subtasks a PBI gets after the people are chosen. */
class JiraAssignmentTest {
 @TempDir Path folder;
 JdbcTemplate db; JiraConfigStore configs; JiraTransport transport; JiraAssignmentService service; JiraSettingsService settings;
 ObjectMapper mapper=new ObjectMapper();
 Clock clock=Clock.fixed(Instant.parse("2026-11-13T09:00:00Z"),ZoneOffset.UTC);

 @BeforeEach void setup()throws Exception{
  var ds=new DriverManagerDataSource("jdbc:h2:mem:jira-assign-"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
  Flyway.configure().dataSource(ds).load().migrate();
  db=new DatabaseConfiguration().jdbcTemplate(ds);
  configs=new JiraConfigStore(db,new JiraSecretVault("",folder.resolve("key").toString()));
  transport=mock(JiraTransport.class);
  service=new JiraAssignmentService(db,configs,transport,mapper,clock);
  settings=new JiraSettingsService(configs,transport,db,mapper,clock,service);
  when(transport.post(anyString(),anyString(),anyString(),any())).thenReturn(mapper.readTree("{\"key\":\"VBCRF-2001\",\"id\":9101}"));
  // Nothing hangs under the PBI unless a test says so, so the adoption pass finds an empty board.
  when(transport.get(anyString(),anyString(),anyString(),any())).thenReturn(mapper.readTree("{\"issues\":[]}"));
 }

 void enableIntegration(String subtaskTypeId){enableIntegration(subtaskTypeId,"");}
 void enableIntegration(String subtaskTypeId,String bauUsername){
  var fields=new LinkedHashMap<String,Object>();
  fields.put("subtaskTypeByCategory",Map.of("DEV",subtaskTypeId,"BAU",subtaskTypeId));
  fields.put("bauSubtaskUsername",bauUsername);
  save(fields);
 }
 void save(Map<String,Object> fields){
  String json;
  try{json=mapper.writeValueAsString(fields);}catch(Exception e){throw new IllegalStateException(e);}
  var input=new LinkedHashMap<String,Object>();
  input.put("baseUrl","https://jira.local");input.put("projectKey","VBCRF");input.put("boardId","");
  input.put("defectJql","");input.put("fieldDefaults",json);input.put("enabled",true);input.put("version",0);input.put("pat","secret-pat");
  settings.save(input);
 }

 /** A task already in Jira, so only the people are left to reconcile. */
 void taskWithPbi(String sprintStatus){
  db.update("INSERT INTO sprint(id,number,name,goal,start_date,end_date,status,story_points_available) VALUES('sprint-1',1,'Sprint 1','','2026-11-10','2026-11-21',?,false)",sprintStatus);
  db.update("INSERT INTO backlog_item(id,roadmap_id,title,criteria,work_kind,type,state,estimated_hours,created_at,size_code,task_category,priority) "
    +"VALUES('backlog-1',NULL,'Fatura ekranı','x','FEATURE','DEV','IN_SPRINT',16,CURRENT_TIMESTAMP,'MEDIUM','DEV','HIGH')");
  db.update("INSERT INTO sprint_task(id,sprint_id,backlog_id,title,criteria,type,work_kind,status,estimated_hours,remaining_hours,external_id,size_code,task_category) "
    +"VALUES('task-1','sprint-1','backlog-1','Fatura ekranı','x','DEV','FEATURE','todo',16,16,'','MEDIUM','DEV')");
  db.update("INSERT INTO jira_issue_link(id,local_kind,local_id,jira_issue_id,jira_issue_key,state,created_at,updated_at) "
    +"VALUES('link-1','backlog','backlog-1',9001,'VBCRF-1001','SENT','t','t')");
 }
 void member(String id,String name,String jiraUsername){
  db.update("INSERT INTO member(id,name,title,role,team_role,engagement,active,jira_username) VALUES(?,?,'','DEV','DEVELOPER','CORE',true,?)",id,name,jiraUsername);
 }
 void assign(String memberId,double hours){
  db.update("INSERT INTO assignment(id,task_id,member_id,estimated_hours,support_only) VALUES(?, 'task-1',?,?,false)","assign-"+memberId,memberId,hours);
 }
 String note(){return db.queryForObject("SELECT last_error FROM jira_task_sync WHERE task_id='task-1'",String.class);}
 /** Drains the queue the way the worker does, so each test sees the settled result. */
 void drain(){for(int i=0;i<12&&service.syncNext();i++);}

 @Test void theLargestShareOfTheWorkBecomesThePbiOwner(){
  enableIntegration("");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  member("m-can","Can","can.demir");
  assign("m-ali",4);
  assign("m-can",12);

  service.request("task-1");
  drain();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).put(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),body.capture());
  assertEquals("can.demir",body.getValue().path("fields").path("assignee").path("name").asText());
  assertEquals("DONE",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
 }

 @Test void everyAssignedPersonGetsOneSubtaskUnderThePbi(){
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  member("m-can","Can","can.demir");
  assign("m-ali",4);
  assign("m-can",12);

  service.request("task-1");
  drain();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport,times(2)).post(anyString(),anyString(),eq("/rest/api/2/issue"),body.capture());
  var owners=new ArrayList<String>();
  for(var sent:body.getAllValues()){
   var fields=sent.path("fields");
   assertEquals("VBCRF-1001",fields.path("parent").path("key").asText());
   assertEquals("5",fields.path("issuetype").path("id").asText());
   owners.add(fields.path("assignee").path("name").asText());
  }
  assertEquals(List.of("can.demir","ali.yilmaz"),owners);
  assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM jira_subtask_link WHERE task_id='task-1'",Integer.class));
 }

 /**
  * A subtask opened by hand already covers the person, and a second one would be noise. Jira is
  * asked what hangs under the PBI before anything is created.
  */
 @Test void aSubtaskThatAlreadyExistsForThePersonIsAdoptedInsteadOfDuplicated()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/search"),any()))
    .thenReturn(mapper.readTree("{\"issues\":[{\"id\":7001,\"key\":\"VBCRF-1500\",\"fields\":{\"assignee\":{\"name\":\"ali.yilmaz\"}}}]}"));
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  verify(transport,never()).post(anyString(),anyString(),eq("/rest/api/2/issue"),any());
  assertEquals("VBCRF-1500",db.queryForObject("SELECT jira_issue_key FROM jira_subtask_link WHERE task_id='task-1'",String.class));
 }

 /** A finished subtask belongs to the sprint that did the work; carried-over work starts a new one. */
 @Test void aFinishedSubtaskFromAnEarlierSprintIsNotAdopted()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/search"),any()))
    .thenReturn(mapper.readTree("{\"issues\":[{\"id\":7003,\"key\":\"VBCRF-1700\",\"fields\":{\"assignee\":{\"name\":\"ali.yilmaz\"},\"status\":{\"statusCategory\":{\"key\":\"done\"}}}}]}"));
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue"),any());
 }

 /** Only the people on the task are claimed; a stranger's subtask stays out of SprintBoard. */
 @Test void anExistingSubtaskForSomebodyElseDoesNotStopTheRealOneFromBeingOpened()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/search"),any()))
    .thenReturn(mapper.readTree("{\"issues\":[{\"id\":7002,\"key\":\"VBCRF-1600\",\"fields\":{\"assignee\":{\"name\":\"baska.kisi\"}}}]}"));
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue"),any());
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM jira_subtask_link WHERE task_id='task-1'",Integer.class));
 }

 /**
  * Jira refuses to finish a parent while a child is open, so the subtasks go first. The children
  * are all of them, not only the ones SprintBoard opened.
  */
 @Test void finishingTheTaskOnTheBoardClosesTheSubtasksAndThenThePbi()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),any()))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"indeterminate\"}},"
      +"\"subtasks\":[{\"key\":\"VBCRF-2001\",\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"indeterminate\"}}}}]}}"))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"indeterminate\"}},"
      +"\"subtasks\":[{\"key\":\"VBCRF-2001\",\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"done\"}}}}]}}"))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"done\"}},"
      +"\"subtasks\":[{\"key\":\"VBCRF-2001\",\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"done\"}}}}]}}"));
  when(transport.get(anyString(),anyString(),contains("/transitions"),any()))
    .thenReturn(mapper.readTree("{\"transitions\":[{\"id\":\"31\",\"name\":\"Done\",\"to\":{\"statusCategory\":{\"key\":\"done\"}}}]}"));
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);
  service.request("task-1");
  drain();
  clearInvocations(transport);

  db.update("UPDATE sprint_task SET status='done' WHERE id='task-1'");
  service.request("task-1");
  drain();

  var paths=ArgumentCaptor.forClass(String.class);
  verify(transport,times(2)).post(anyString(),anyString(),paths.capture(),any());
  assertEquals(List.of("/rest/api/2/issue/VBCRF-2001/transitions","/rest/api/2/issue/VBCRF-1001/transitions"),paths.getAllValues(),
    "the subtask has to be finished before its parent");
  assertEquals("DONE",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
 }

 /**
  * Workflows usually insist on passing through In Progress, so a missing direct route to Done is
  * a step to take rather than a reason to give up.
  */
 @Test void aWorkflowWithoutADirectRouteGoesThroughInProgressFirst()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),any()))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"new\"}},\"subtasks\":[]}}"));
  when(transport.get(anyString(),anyString(),contains("/transitions"),any()))
    .thenReturn(mapper.readTree("{\"transitions\":[{\"id\":\"11\",\"name\":\"In Progress\",\"to\":{\"statusCategory\":{\"key\":\"indeterminate\"}}}]}"));
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);
  service.request("task-1");
  drain();
  clearInvocations(transport);

  db.update("UPDATE sprint_task SET status='done' WHERE id='task-1'");
  service.request("task-1");
  service.syncNext();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001/transitions"),body.capture());
  assertEquals("11",body.getValue().path("transition").path("id").asText(),"the intermediate step is taken first");
  assertEquals("PENDING",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
 }

 /** Moving a card to Doing says the work started, and Jira should say the same. */
 @Test void startingTheWorkOnTheBoardMovesJiraToInProgress()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),any()))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"new\"}},\"subtasks\":[]}}"));
  when(transport.get(anyString(),anyString(),contains("/transitions"),any()))
    .thenReturn(mapper.readTree("{\"transitions\":[{\"id\":\"11\",\"name\":\"In Progress\",\"to\":{\"statusCategory\":{\"key\":\"indeterminate\"}}},"
      +"{\"id\":\"31\",\"name\":\"Done\",\"to\":{\"statusCategory\":{\"key\":\"done\"}}}]}"));
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);
  service.request("task-1");
  drain();
  clearInvocations(transport);

  db.update("UPDATE sprint_task SET status='doing' WHERE id='task-1'");
  service.request("task-1");
  service.syncNext();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001/transitions"),body.capture());
  assertEquals("11",body.getValue().path("transition").path("id").asText(),"starting work must not jump to Done");
 }

 /** A workflow with no way forward is a human decision, not an endless retry. */
 @Test void aWorkflowWithoutAnyUsefulTransitionIsReportedRatherThanRetried()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),any()))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"new\"}},\"subtasks\":[]}}"));
  when(transport.get(anyString(),anyString(),contains("/transitions"),any()))
    .thenReturn(mapper.readTree("{\"transitions\":[]}"));
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);
  service.request("task-1");
  drain();
  clearInvocations(transport);

  db.update("UPDATE sprint_task SET status='done' WHERE id='task-1'");
  service.request("task-1");
  drain();

  verify(transport,never()).post(anyString(),anyString(),contains("/transitions"),any());
  assertEquals("DONE",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
  assertTrue(note().contains("VBCRF-1001"),note());
 }

 /**
  * Routine work is shared by everyone, so a subtask per member would be the same chore copied
  * across the board. One person keeps the record of it.
  */
 @Test void routineWorkGetsOneSubtaskForTheNominatedPersonOnly(){
  enableIntegration("5","ali.yilmaz");
  taskWithPbi("active");
  db.update("UPDATE sprint_task SET task_category='BAU',task_subtype='MEETING' WHERE id='task-1'");
  db.update("UPDATE backlog_item SET task_category='BAU',task_subtype='MEETING' WHERE id='backlog-1'");
  member("m-ali","Ali","ali.yilmaz");
  member("m-can","Can","can.demir");
  assign("m-ali",4);
  assign("m-can",12);

  service.request("task-1");
  drain();

  verify(transport,times(1)).post(anyString(),anyString(),eq("/rest/api/2/issue"),any());
  assertEquals("m-ali",db.queryForObject("SELECT member_id FROM jira_subtask_link WHERE task_id='task-1'",String.class));
 }

 /** The nominated person keeps the record even when planning put the work on somebody else. */
 @Test void routineWorkOpensTheSubtaskEvenWhenTheNominatedPersonIsNotAssigned(){
  enableIntegration("5","ali.yilmaz");
  taskWithPbi("active");
  db.update("UPDATE sprint_task SET task_category='BAU',task_subtype='MEETING' WHERE id='task-1'");
  db.update("UPDATE backlog_item SET task_category='BAU',task_subtype='MEETING' WHERE id='backlog-1'");
  member("m-ali","Ali","ali.yilmaz");
  member("m-can","Can","can.demir");
  assign("m-can",12);

  service.request("task-1");
  drain();

  verify(transport,times(1)).post(anyString(),anyString(),eq("/rest/api/2/issue"),any());
  assertEquals("m-ali",db.queryForObject("SELECT member_id FROM jira_subtask_link WHERE task_id='task-1'",String.class));
 }

 /**
  * Jira puts different fields on different screens and refuses anything that is not on the one it
  * is using, so the same extra-field list cannot suit every subtask type.
  */
 @Test void aFieldThatIsNotOnTheSubtaskScreenIsDroppedAndTheCreateRetried()throws Exception{
  when(transport.post(anyString(),anyString(),eq("/rest/api/2/issue"),any()))
    .thenThrow(new JiraTransport.Rejected("Jira isteği reddetti — customfield_39071: Field 'customfield_39071' cannot be set. It is not on the appropriate screen, or unknown."))
    .thenReturn(mapper.readTree("{\"key\":\"VBCRF-2001\",\"id\":9101}"));
  var fields=new LinkedHashMap<String,Object>();
  fields.put("subtaskTypeByCategory",Map.of("DEV","5"));
  fields.put("subtaskExtraFields",Map.of("customfield_39071",List.of(Map.of("key","RRCA-1"))));
  save(fields);
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport,times(2)).post(anyString(),anyString(),eq("/rest/api/2/issue"),body.capture());
  assertFalse(body.getValue().path("fields").has("customfield_39071"),"the rejected field must not be sent again");
  assertEquals("VBCRF-2001",db.queryForObject("SELECT jira_issue_key FROM jira_subtask_link WHERE task_id='task-1'",String.class));
 }

 /**
  * A task that ended with a complaint on its row is not settled, whatever its state says. This
  * version may well handle what the last one could not, so those get another go too.
  */
 @Test void anythingLeftWithAComplaintIsQueuedAgain(){
  enableIntegration("5");
  taskWithPbi("active");
  db.update("MERGE INTO jira_task_sync(task_id,state,attempts,last_error,updated_at) KEY(task_id) "
    +"VALUES('task-1','DONE',0,'PBI kapatılamadı',CURRENT_TIMESTAMP)");

  assertEquals(1,service.retryFailed());
  assertEquals("PENDING",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
  assertEquals(0,service.retryFailed(),"a settled task stays settled");
 }

 /** A second pass must cost nothing, because the worker reaches every task again and again. */
 @Test void anUnchangedPlanSendsNothingOnTheNextPass(){
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);
  service.request("task-1");
  drain();
  clearInvocations(transport);

  service.request("task-1");
  drain();

  verifyNoInteractions(transport);
 }

 @Test void aPersonWithoutAJiraAccountIsSkippedAndReported(){
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  member("m-can","Can","");
  assign("m-ali",4);
  assign("m-can",12);

  service.request("task-1");
  drain();

  // The mapped person still gets the PBI, so one missing account does not stop the rest.
  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).put(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),body.capture());
  assertEquals("ali.yilmaz",body.getValue().path("fields").path("assignee").path("name").asText());
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM jira_subtask_link WHERE task_id='task-1'",Integer.class));
  assertTrue(note().contains("Can"),note());
 }

 /** Jira subtasks carry worklogs, so one is commented and released rather than deleted. */
 @Test void aPersonTakenOffTheTaskGetsACommentInsteadOfADeletedSubtask(){
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);
  service.request("task-1");
  drain();
  clearInvocations(transport);

  db.update("DELETE FROM assignment WHERE member_id='m-ali'");
  member("m-can","Can","can.demir");
  assign("m-can",8);
  service.request("task-1");
  drain();

  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-2001/comment"),any());
  assertEquals(List.of("m-can"),db.queryForList("SELECT member_id FROM jira_subtask_link WHERE task_id='task-1'",String.class));
 }

 /** The planning page is used before the PBI exists, so the pass waits instead of failing. */
 @Test void aTaskWhosePbiIsNotSentYetIsRetriedLater(){
  enableIntegration("5");
  taskWithPbi("active");
  db.update("UPDATE jira_issue_link SET state='PENDING',jira_issue_key=NULL WHERE id='link-1'");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  verifyNoInteractions(transport);
  assertEquals("PENDING",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
  assertNotNull(db.queryForObject("SELECT next_attempt_at FROM jira_task_sync WHERE task_id='task-1'",String.class));
 }

 /** Support-scoped defects never reach Jira, so there is no issue to own. */
 @Test void aTaskWithoutAnyPbiRowIsDropped(){
  enableIntegration("5");
  taskWithPbi("active");
  db.update("DELETE FROM jira_issue_link WHERE id='link-1'");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  verifyNoInteractions(transport);
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM jira_task_sync",Integer.class));
 }

 /** A closed sprint is a record; rewriting its owners would rewrite history in Jira. */
 @Test void aCompletedSprintIsLeftAlone(){
  enableIntegration("5");
  taskWithPbi("completed");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  verifyNoInteractions(transport);
  assertEquals("DONE",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
 }

 /** Closing the sprint finishes its Done work in Jira, children first, without touching owners. */
 @Test void closingTheSprintWalksDoneWorkToDoneInJira()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),any()))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"indeterminate\"}},"
      +"\"subtasks\":[{\"key\":\"VBCRF-2001\",\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"indeterminate\"}}}}]}}"))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"indeterminate\"}},"
      +"\"subtasks\":[{\"key\":\"VBCRF-2001\",\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"done\"}}}}]}}"))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"done\"}},"
      +"\"subtasks\":[{\"key\":\"VBCRF-2001\",\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"done\"}}}}]}}"));
  when(transport.get(anyString(),anyString(),contains("/transitions"),any()))
    .thenReturn(mapper.readTree("{\"transitions\":[{\"id\":\"31\",\"name\":\"Done\",\"to\":{\"statusCategory\":{\"key\":\"done\"}}}]}"));
  enableIntegration("5","ali.yilmaz");
  taskWithPbi("completed");
  db.update("UPDATE sprint_task SET task_category='BAU',task_subtype='MEETING',status='done' WHERE id='task-1'");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  var paths=ArgumentCaptor.forClass(String.class);
  verify(transport,times(2)).post(anyString(),anyString(),paths.capture(),any());
  assertEquals(List.of("/rest/api/2/issue/VBCRF-2001/transitions","/rest/api/2/issue/VBCRF-1001/transitions"),paths.getAllValues());
  verify(transport,never()).put(anyString(),anyString(),anyString(),any());
  assertEquals("DONE",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
 }

 /** Routine work has no Doing card, yet it runs for the whole active sprint, so Jira shows it started. */
 @Test void routineWorkInAnActiveSprintMovesToInProgress()throws Exception{
  enableIntegration("5","ali.yilmaz");
  taskWithPbi("active");
  db.update("UPDATE sprint_task SET task_category='BAU',task_subtype='MEETING' WHERE id='task-1'");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);
  service.request("task-1");
  drain();
  clearInvocations(transport);
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),any()))
    .thenReturn(mapper.readTree("{\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"new\"}},"
      +"\"subtasks\":[{\"key\":\"VBCRF-2001\",\"fields\":{\"status\":{\"statusCategory\":{\"key\":\"new\"}}}}]}}"));
  when(transport.get(anyString(),anyString(),contains("/transitions"),any()))
    .thenReturn(mapper.readTree("{\"transitions\":[{\"id\":\"11\",\"name\":\"In Progress\",\"to\":{\"statusCategory\":{\"key\":\"indeterminate\"}}},"
      +"{\"id\":\"31\",\"name\":\"Done\",\"to\":{\"statusCategory\":{\"key\":\"done\"}}}]}"));

  service.request("task-1");
  service.syncNext();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-2001/transitions"),body.capture());
  assertEquals("11",body.getValue().path("transition").path("id").asText(),"routine work starts, it does not finish");
 }

 /** Without a type for this category a wrong guess would litter Jira, so only the owner is written. */
 @Test void anUnmappedCategoryOnlySetsTheOwnerAndSaysWhy(){
  enableIntegration("");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  verify(transport,never()).post(anyString(),anyString(),eq("/rest/api/2/issue"),any());
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM jira_subtask_link",Integer.class));
  assertTrue(note().contains("DEV"),note());
 }

 /** The subtask screen demands priority, description and an estimate, so all three are sent. */
 @Test void theSubtaskCarriesThePlannedHoursAsAJiraEstimate(){
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",6.5);

  service.request("task-1");
  drain();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue"),body.capture());
  var fields=body.getValue().path("fields");
  assertEquals("6h 30m",fields.path("timetracking").path("originalEstimate").asText());
  assertEquals("6h 30m",fields.path("timetracking").path("remainingEstimate").asText());
  assertEquals("10000",fields.path("priority").path("id").asText());
  assertFalse(fields.path("description").asText().isBlank());
 }

 /** A project can make its own field mandatory, and that must be fixable without a release. */
 @Test void anExtraMandatoryFieldIsCopiedIntoTheSubtask(){
  enableIntegration("5");
  db.update("UPDATE jira_config SET field_defaults='{\"subtaskTypeByCategory\":{\"DEV\":\"5\"},\"subtaskExtraFields\":{\"customfield_40001\":{\"id\":\"50002\"}}}' WHERE id=1");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue"),body.capture());
  assertEquals("50002",body.getValue().path("fields").path("customfield_40001").path("id").asText());
 }

 @Test void anHourlyEstimateIsWrittenTheWayJiraReadsIt(){
  assertEquals("8h",JiraAssignmentService.estimate(8));
  assertEquals("30m",JiraAssignmentService.estimate(0.5));
  assertEquals("1h 30m",JiraAssignmentService.estimate(1.5));
  assertEquals("",JiraAssignmentService.estimate(0));
 }

 /** Each discipline has its own subtask type, so the category of the work picks it. */
 @Test void theSubtaskTypeFollowsTheCategoryOfTheWork(){
  enableIntegration("5");
  taskWithPbi("active");
  db.update("UPDATE sprint_task SET task_category='ANALYZE' WHERE id='task-1'");
  db.update("UPDATE jira_config SET field_defaults='{\"subtaskTypeByCategory\":{\"DEV\":\"5\",\"ANALYZE\":\"7\"}}' WHERE id=1");
  member("m-ali","Ali","ali.yilmaz");
  assign("m-ali",8);

  service.request("task-1");
  drain();

  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport).post(anyString(),anyString(),eq("/rest/api/2/issue"),body.capture());
  assertEquals("7",body.getValue().path("fields").path("issuetype").path("id").asText());
 }

 @Test void mappingAJiraAccountLaterReconcilesTheOpenTasksOfThatPerson(){
  enableIntegration("");
  taskWithPbi("active");
  member("m-ali","Ali","");
  assign("m-ali",8);
  service.request("task-1");
  drain();
  verifyNoInteractions(transport);

  db.update("UPDATE member SET jira_username='ali.yilmaz' WHERE id='m-ali'");
  service.memberChanged("m-ali");
  drain();

  verify(transport).put(anyString(),anyString(),eq("/rest/api/2/issue/VBCRF-1001"),any());
 }

 /** X support assignments carry no hours and are a courtesy flag, not ownership. */
 @Test void aSupportOnlyAssignmentDoesNotOwnAnythingInJira(){
  enableIntegration("5");
  taskWithPbi("active");
  member("m-ali","Ali","ali.yilmaz");
  db.update("INSERT INTO assignment(id,task_id,member_id,estimated_hours,support_only) VALUES('a1','task-1','m-ali',0,true)");

  service.request("task-1");
  drain();

  verify(transport,never()).post(anyString(),anyString(),eq("/rest/api/2/issue"),any());
  assertEquals("DONE",db.queryForObject("SELECT state FROM jira_task_sync WHERE task_id='task-1'",String.class));
 }
}
