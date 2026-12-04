package com.sprintboard;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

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

class JiraDefectIntakeTest {
 @TempDir Path folder;
 JdbcTemplate db; JiraConfigStore configs; JiraTransport transport; WorkspaceService workspace; JiraDefectIntakeService intake;
 ObjectMapper mapper=new ObjectMapper();
 Clock clock=Clock.fixed(Instant.parse("2026-12-04T09:00:00Z"),ZoneOffset.UTC);

 @BeforeEach void setup(){
  var ds=new DriverManagerDataSource("jdbc:h2:mem:jira-defect-"+UUID.randomUUID()+";DB_CLOSE_DELAY=-1","sa","");
  Flyway.configure().dataSource(ds).load().migrate();
  db=new DatabaseConfiguration().jdbcTemplate(ds);
  configs=new JiraConfigStore(db,new JiraSecretVault("",folder.resolve("key").toString()));
  transport=mock(JiraTransport.class);workspace=mock(WorkspaceService.class);
  intake=new JiraDefectIntakeService(db,configs,transport,mapper,workspace,clock,false);
  configs.save(new JiraConfigStore.Config("https://jira.local","VBCRF","","",  "",true,0,false,true,"vibe.fix",""),"secret-pat");
 }

 void answer(String json)throws Exception{when(transport.get(anyString(),anyString(),eq("/rest/api/2/search"),anyMap())).thenReturn(mapper.readTree(json));}
 static String issue(String key,long id,String summary){return "{\"key\":\""+key+"\",\"id\":\""+id+"\",\"fields\":{\"summary\":\""+summary+"\",\"description\":\"Adımlar\",\"status\":{\"name\":\"Open\"},\"priority\":{\"name\":\"High\"},\"reporter\":{\"displayName\":\"Ayşe Test\"}}}";}

 @Test void theAssigneeIsAddedAndTheUsersOrderingReplaced(){
  assertEquals("(project = TDEF AND status = Open) AND assignee = \"vibe.fix\" ORDER BY created DESC",JiraDefectIntakeService.query("project = TDEF AND status = Open ORDER BY created DESC","vibe.fix"));
  assertEquals("assignee = \"u\" ORDER BY created DESC",JiraDefectIntakeService.query("","u"));
 }

 @Test void aDefectIsQueuedOnceAndNeverAgainAfterADecision()throws Exception{
  answer("{\"total\":2,\"issues\":["+issue("TDEF-1",101,"Giriş hatası")+","+issue("TDEF-2",102,"Fatura")+"]}");
  db.update("INSERT INTO backlog_item(id,title,criteria,work_kind,type,state,estimated_hours,created_at,task_category,task_subtype,priority) VALUES('b-old','TDEF-2 elle eklenmiş','x','FEATURE','DEV','POOL',0,CURRENT_TIMESTAMP,'DEFECT','TEST_DEFECT','NORMAL')");
  assertEquals(1,intake.fetch().get("lastImported"));
  var captor=ArgumentCaptor.forClass(Map.class);
  verify(transport,times(2)).get(eq("https://jira.local"),eq("secret-pat"),eq("/rest/api/2/search"),captor.capture());
  for(var call:captor.getAllValues())assertTrue(call.get("jql").toString().contains("assignee = \"vibe.fix\""));
  var waiting=list();
  assertEquals(1,waiting.size());assertEquals("TDEF-1",waiting.getFirst().get("jiraKey"));assertEquals("HIGH",waiting.getFirst().get("severity"));

  intake.decide(waiting.getFirst().get("id").toString(),Map.of("action","REJECT"),"admin");
  assertEquals(0,intake.fetch().get("lastImported"));
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM jira_defect_inbox",Integer.class));
 }

 @Test void approvingCreatesADefectWhoseTitleCarriesTheJiraKey()throws Exception{
  answer("{\"total\":1,\"issues\":["+issue("TDEF-7",107,"OTP gelmiyor")+"]}");
  intake.fetch();
  when(workspace.createBacklog(anyMap())).thenReturn(Map.of("id","backlog-9"));
  var input=new HashMap<String,Object>(Map.of("action","APPROVE","target","BACKLOG","taskSubtype","TEST_DEFECT","severity","HIGH","environment","SIT","size","SMALL","estimatedHours",4));
  var result=intake.decide(list().getFirst().get("id").toString(),input,"admin");
  assertEquals("APPROVED",result.get("status"));
  @SuppressWarnings("unchecked") ArgumentCaptor<Map<String,Object>> draft=ArgumentCaptor.forClass(Map.class);
  verify(workspace).createBacklog(draft.capture());
  assertEquals("TDEF-7 OTP gelmiyor",draft.getValue().get("title"));
  assertTrue(draft.getValue().get("criteria").toString().contains("https://jira.local/browse/TDEF-7"));
  assertEquals("backlog-9",db.queryForObject("SELECT backlog_id FROM jira_defect_inbox",String.class));
 }

 @Test void turningTheIntakeOnNeedsTheAssignee(){
  configs.save(new JiraConfigStore.Config("https://jira.local","VBCRF","","","",true,configs.load().version(),false,false,"",""),"");
  var error=assertThrows(IllegalArgumentException.class,()->intake.intake(true,"admin"));
  assertTrue(error.getMessage().contains("kullanıcı"));
  assertFalse(configs.load().defectImportEnabled());
 }

 @Test void prodQueryResultsArePreselectedAsProdDefectsAndOneFailingQueryKeepsTheOther()throws Exception{
  when(transport.get(anyString(),anyString(),eq("/rest/api/2/search"),anyMap())).thenAnswer(call->{
   String jql=((Map<?,?>)call.getArgument(3)).get("jql").toString();
   if(jql.contains("project = TDEF"))throw new IllegalStateException("Jira yanıt vermedi.");
   return mapper.readTree("{\"total\":1,\"issues\":["+issue("DEF-5",205,"Prod çöküyor")+"]}");
  });
  var error=assertThrows(IllegalStateException.class,()->intake.fetch());
  assertTrue(error.getMessage().startsWith("Test defect sorgusu"));
  var row=list().getFirst();
  assertEquals("PROD",row.get("kind"));assertEquals("PROD_DEFECT",row.get("taskSubtype"));assertEquals("PROD",row.get("environment"));
  assertEquals(List.of("TDEF-1","DEF-5"),JiraPbiService.defectKeys("TDEF-1 ve DEF-5 aynı hata, XDEF-9 değil","TDEF,DEF"));
 }

 @SuppressWarnings("unchecked") List<Map<String,Object>> list(){return (List<Map<String,Object>>)intake.list("WAITING",0).get("items");}
}
