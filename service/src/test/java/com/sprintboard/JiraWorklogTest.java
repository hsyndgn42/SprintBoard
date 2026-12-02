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

/** Effort of finished work is written to Tempo per person, a working day at a time. */
class JiraWorklogTest {
 static final String TEMPO="/rest/tempo-timesheets/3/worklogs";
 @TempDir Path folder;
 JdbcTemplate db; JiraConfigStore configs; JiraTransport transport; JiraWorklogService service; JiraSettingsService settings;
 ObjectMapper mapper=new ObjectMapper();
 // A Friday: the sprint below began on the Tuesday, so four working days are behind us.
 Clock clock=Clock.fixed(Instant.parse("2026-11-13T09:00:00Z"),ZoneOffset.UTC);

 @BeforeEach void setup()throws Exception{
  var ds=new DriverManagerDataSource("jdbc:h2:mem:jira-worklog-"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
  Flyway.configure().dataSource(ds).load().migrate();
  db=new DatabaseConfiguration().jdbcTemplate(ds);
  configs=new JiraConfigStore(db,new JiraSecretVault("",folder.resolve("key").toString()));
  transport=mock(JiraTransport.class);
  service=new JiraWorklogService(db,configs,transport,mapper,clock);
  settings=new JiraSettingsService(configs,transport,db,mapper,clock,new JiraAssignmentService(db,configs,transport,mapper,clock));
  when(transport.post(anyString(),anyString(),anyString(),any())).thenReturn(mapper.readTree("[]"));
  when(transport.get(anyString(),anyString(),anyString(),any())).thenAnswer(call->{Map<String,String> query=call.getArgument(3);return mapper.readTree("{\"key\":\"KEY-"+query.get("username")+"\"}");});
  db.update("INSERT INTO sprint(id,number,name,goal,start_date,end_date,status,story_points_available) VALUES('sprint-1',1,'Sprint 1','','2026-11-10','2026-11-21','active',false)");
  member("m-ali","Ali","ali.yilmaz");
  member("m-can","Can","can.demir");
 }

 int version=0;
 void enable(String fromSprint){
  var input=new LinkedHashMap<String,Object>();
  input.put("baseUrl","https://jira.local");input.put("projectKey","VBCRF");input.put("boardId","");input.put("defectJql","");
  input.put("fieldDefaults","{\"worklogFromSprint\":\""+fromSprint+"\"}");input.put("enabled",true);input.put("version",version++);input.put("pat","secret-pat");
  settings.save(input);
 }
 void member(String id,String name,String jira){
  db.update("INSERT INTO member(id,name,title,role,team_role,engagement,active,jira_username) VALUES(?,?,'','DEV','DEVELOPER','CORE',true,?)",id,name,jira);
 }
 void task(String id,String status,String category,double ali,double can){
  String subtype=category.equals("BAU")?"OTHER_BAU":null;
  db.update("INSERT INTO backlog_item(id,roadmap_id,title,criteria,work_kind,type,state,estimated_hours,created_at,size_code,task_category,priority,task_subtype) "
    +"VALUES(?,NULL,?,'x','FEATURE','DEV','IN_SPRINT',16,CURRENT_TIMESTAMP,'MEDIUM',?,'HIGH',?)","b-"+id,"İş "+id,category,subtype);
  db.update("INSERT INTO sprint_task(id,sprint_id,backlog_id,title,criteria,type,work_kind,status,estimated_hours,remaining_hours,external_id,size_code,task_category,task_subtype) "
    +"VALUES(?,'sprint-1',?,?,'x','DEV','FEATURE',?,16,0,'','MEDIUM',?,?)",id,"b-"+id,"İş "+id,status,category,subtype);
  for(var p:new Object[][]{{"m-ali",ali,"ali.yilmaz"},{"m-can",can,"can.demir"}}){
   if((double)p[1]<=0)continue;
   db.update("INSERT INTO assignment(id,task_id,member_id,estimated_hours,support_only) VALUES(?,?,?,?,false)","as-"+id+p[0],id,p[0],p[1]);
   db.update("INSERT INTO jira_subtask_link(id,task_id,member_id,jira_issue_id,jira_issue_key,created_at) VALUES(?,?,?,1,?,'t')","sl-"+id+p[0],id,p[0],"VBCRF-"+id.hashCode()%1000+"-"+p[0]);
  }
 }
 void drain(){for(int i=0;i<30&&service.logNext();i++);}
 List<JsonNode> sent()throws Exception{
  var body=ArgumentCaptor.forClass(JsonNode.class);
  verify(transport,atLeast(0)).post(anyString(),anyString(),eq(TEMPO),body.capture());
  return body.getAllValues();
 }

 @Test void sixteenHoursBecomeTwoFullDaysForEachPerson()throws Exception{
  enable("1");
  task("t1","done","DEV",16,16);

  drain();

  var bodies=sent();
  assertEquals(4,bodies.size());
  var days=new TreeMap<String,List<String>>();
  for(var b:bodies){
   assertEquals(28800,b.path("timeSpentSeconds").asInt());
   days.computeIfAbsent(b.path("worker").asText()+"|"+b.path("started").asText(),k->new ArrayList<>()).add(b.path("originTaskId").asText());
  }
  assertEquals(4,days.size());
  assertTrue(bodies.stream().anyMatch(b->"2026-11-10".equals(b.path("started").asText())));
  assertTrue(bodies.stream().anyMatch(b->"2026-11-11".equals(b.path("started").asText())));
  assertFalse(bodies.stream().anyMatch(b->"2026-11-12".equals(b.path("started").asText())),"16 hours fill two days and no more");
 }

 @Test void aPersonsNextTaskContinuesOnTheFollowingDay()throws Exception{
  enable("1");
  task("t1","done","DEV",16,0);
  task("t2","done","DEV",8,0);

  drain();

  var started=new ArrayList<String>();
  for(var b:sent())started.add(b.path("started").asText());
  assertEquals(List.of("2026-11-10","2026-11-11","2026-11-12"),started);
 }

 @Test void unfinishedWorkIsNotLoggedButUndoneWorkIs()throws Exception{
  enable("1");
  task("t1","doing","DEV",8,0);
  task("t2","undone","DEV",8,0);

  drain();

  assertEquals(1,sent().size());
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM jira_worklog_entry WHERE task_id='t2'",Integer.class));
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM jira_worklog_entry WHERE task_id='t1'",Integer.class));
 }

 @Test void nothingIsWrittenUntilTheFirstSprintIsNamedAndEarlierSprintsStayUntouched()throws Exception{
  enable("");
  task("t1","done","DEV",8,0);
  drain();
  assertEquals(0,sent().size());

  enable("2");
  drain();
  assertEquals(0,sent().size(),"sprint 1 is older than the first sprint to cover");
 }

 @Test void routineWorkAndSupportOnlyAssignmentsAreSkipped()throws Exception{
  enable("1");
  task("bau","done","BAU",8,0);
  task("t1","done","DEV",8,0);
  db.update("UPDATE assignment SET support_only=TRUE WHERE task_id='t1'");

  drain();

  assertEquals(0,sent().size());
 }

 @Test void doneTwiceNeverWritesTwiceAndALaterIncreaseOnlyAddsTheDifference()throws Exception{
  enable("1");
  task("t1","done","DEV",8,0);
  drain();
  drain();
  assertEquals(1,sent().size());

  db.update("UPDATE assignment SET estimated_hours=12 WHERE task_id='t1'");
  drain();

  var bodies=sent();
  assertEquals(2,bodies.size());
  assertEquals(14400,bodies.get(1).path("timeSpentSeconds").asInt());
 }

 @Test void aRefusedWriteIsRememberedAndNotRepeatedAtOnce()throws Exception{
  enable("1");
  task("t1","done","DEV",8,0);
  when(transport.post(anyString(),anyString(),eq(TEMPO),any())).thenThrow(new JiraTransport.Rejected("Tempo reddetti"));

  drain();

  verify(transport,times(1)).post(anyString(),anyString(),eq(TEMPO),any());
  assertEquals(1,db.queryForObject("SELECT attempts FROM jira_worklog_retry WHERE task_id='t1'",Integer.class));
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM jira_worklog_entry",Integer.class));
 }
}
