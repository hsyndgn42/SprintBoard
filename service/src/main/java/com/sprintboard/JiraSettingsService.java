package com.sprintboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Settings screen behind /api/admin/jira: stores configuration and proves the connection works. */
@Service
public class JiraSettingsService {
 private final JiraConfigStore configs; private final JiraTransport transport; private final JdbcTemplate db; private final ObjectMapper mapper; private final Clock clock; private final JiraAssignmentService assignments;
 public JiraSettingsService(JiraConfigStore configs,JiraTransport transport,JdbcTemplate db,ObjectMapper mapper,Clock clock,JiraAssignmentService assignments){this.configs=configs;this.transport=transport;this.db=db;this.mapper=mapper;this.clock=clock;this.assignments=assignments;}

 public Map<String,Object> status(){
  var c=configs.load();
  var status=new LinkedHashMap<String,Object>();
  status.put("baseUrl",c.baseUrl());status.put("projectKey",c.projectKey());status.put("boardId",c.boardId());
  status.put("defectJql",c.defectJql());status.put("fieldDefaults",c.fieldDefaults());
  status.put("enabled",c.enabled());status.put("version",c.version());status.put("patConfigured",c.patConfigured());
  return status;
 }

 public Map<String,Object> save(Map<String,Object> input){
  String fields=text(input,"fieldDefaults");
  if(!fields.isEmpty()){try{mapper.readTree(fields);}catch(Exception e){throw new IllegalArgumentException("Alan varsayılanları geçerli bir JSON olmalı.");}}
  var next=new JiraConfigStore.Config(text(input,"baseUrl"),text(input,"projectKey"),text(input,"boardId"),text(input,"defectJql"),fields,flag(input,"enabled"),number(input,"version"),false);
  String pat=text(input,"pat");
  int version=configs.save(next,pat);
  // A mandatory field nobody knew about fails every subtask until it is configured here, so
  // correcting the settings has to give those tasks another chance without hunting them down.
  int revived=assignments.retryFailed();
  audit("settings-saved",Map.of("enabled",next.enabled(),"projectKey",next.projectKey(),"tokenReplaced",!pat.isEmpty(),"retried",revived));
  var status=status();status.put("version",version);return status;
 }

 public Map<String,Object> forget(){
  configs.forget();
  audit("token-removed",Map.of());
  return status();
 }

 /** Two calls: identity proves the token, project access proves the key is reachable with it. */
 public Map<String,Object> test(){
  var c=configs.load();
  if(c.baseUrl().isBlank())throw new IllegalArgumentException("Önce Jira adresini girip kaydedin.");
  String token=configs.token();
  var result=new LinkedHashMap<String,Object>();
  var me=transport.get(c.baseUrl(),token,"/rest/api/2/myself",Map.of());
  result.put("connected",true);
  result.put("user",me.path("displayName").asText(me.path("name").asText()));
  result.put("account",me.path("name").asText());
  result.put("worklogTool",probeWorklogTool(c,token));
  result.put("worklogState",worklogState(c));
  if(!c.projectKey().isBlank()){
   try{
    var project=transport.get(c.baseUrl(),token,"/rest/api/2/project/"+c.projectKey(),Map.of());
    result.put("project",project.path("name").asText());
    result.put("projectReachable",true);
    // The project answer already lists its issue types, and subtaskIssueTypeId has to be
    // one of them; showing the ids here saves hunting through the Jira administration screens.
    var subtasks=new ArrayList<Map<String,Object>>();
    for(var type:project.path("issueTypes"))
     if(type.path("subtask").asBoolean())subtasks.add(Map.of("id",type.path("id").asText(),"name",type.path("name").asText()));
    result.put("subtaskTypes",subtasks);
    if(!subtasks.isEmpty()){
     var probed=probeSubtaskTypes(c,subtasks);
     result.put("subtaskRequiredFields",requiredSubtaskFields(c,token,probed,result,configuredExtras(c)));
    }
   }catch(IllegalStateException|IllegalArgumentException e){
    result.put("projectReachable",false);
    result.put("projectError",e.getMessage());
   }
  }
  audit("connection-tested",Map.of("projectReachable",result.getOrDefault("projectReachable",false)));
  return result;
 }

 /**
  * Jira's own worklog endpoint always writes the token owner as author, so logging work in
  * somebody else's name needs a time-tracking add-on. This only reports what the server has; it
  * writes nothing, and a missing add-on is an answer rather than a failure.
  */
 private String probeWorklogTool(JiraConfigStore.Config c,String token){
  var notes=new ArrayList<String>();
  for(String path:List.of("/rest/tempo-timesheets/4/worklogs","/rest/tempo-timesheets/3/worklogs","/rest/tempo-core/1/global-configuration")){
   try{
    transport.get(c.baseUrl(),token,path,Map.of("dateFrom",LocalDate.now().toString(),"dateTo",LocalDate.now().toString()));
    return "Tempo Timesheets bulundu ("+path+")";
   }catch(JiraTransport.Rejected refused){
    String why=String.valueOf(refused.getMessage());
    // The transport words a 404 as "bulunamadı"; a 401/403 means the endpoint exists but this token may not read it.
    if(why.contains("bulunamadı")){notes.add(path+": yok");continue;}
    return "Tempo uç noktası var ("+path+") ama bu yetkiyle okunamadı: "+why;
   }catch(RuntimeException other){
    notes.add(path+": "+other.getMessage());
   }
  }
  return "Tempo bulunamadı ("+String.join("; ",notes)+")";
 }
 /** What has been written to Tempo so far and the latest refusal, so a silent failure is visible. */
 private String worklogState(JiraConfigStore.Config c){
  String from=new JiraFieldDefaults(mapper,c.fieldDefaults()).text("worklogFromSprint","").trim();
  if(!from.matches("[0-9]{1,6}"))return "Kapalı: worklogFromSprint ayarında ilk sprint numarası yazılı değil.";
  int written=db.queryForObject("SELECT COUNT(*) FROM jira_worklog_entry",Integer.class);
  var failures=db.queryForList("SELECT last_error FROM jira_worklog_retry ORDER BY next_attempt_at DESC LIMIT 1",String.class);
  return "Sprint "+from+" ve sonrası için açık; "+written+" kayıt yazıldı."+(failures.isEmpty()?"":" Son hata: "+failures.getFirst());
 }

 /** Never record the token itself; only what changed and whether it succeeded. */
 /**
  * Fields the subtask screen demands beyond the ones SprintBoard always sends. A project can make
  * its own field mandatory, and the only sign of it is a rejected create, so the ids and the
  * allowed option ids are surfaced here to be copied into subtaskExtraFields.
  */
 private static final Set<String> SENT_BY_SPRINTBOARD=Set.of("project","parent","issuetype","summary","assignee","description","priority","timetracking","reporter");

 /**
  * Asking every subtask type would be two dozen calls, so the configured mapping decides what to
  * probe. Before the mapping is filled in there is nothing to configure yet, and a short prefix of
  * the project's own list is enough to reveal the project-wide mandatory fields.
  */
 private List<Map<String,Object>> probeSubtaskTypes(JiraConfigStore.Config c,List<Map<String,Object>> subtaskTypes){
  var defaults=new JiraFieldDefaults(mapper,c.fieldDefaults());
  var mapped=defaults.block("subtaskTypeByCategory");
  var wanted=new LinkedHashSet<String>();
  if(mapped!=null)mapped.fieldNames().forEachRemaining(key->{
   String id=mapped.path(key).asText("");
   if(!id.isBlank())wanted.add(id);
  });
  var out=new ArrayList<Map<String,Object>>();
  for(var type:subtaskTypes)if(wanted.contains(String.valueOf(type.get("id"))))out.add(type);
  if(!out.isEmpty())return out;
  return subtaskTypes.subList(0,Math.min(PROBE_WITHOUT_MAPPING,subtaskTypes.size()));
 }
 private static final int PROBE_WITHOUT_MAPPING=3;

 /**
  * Fields already named in subtaskExtraFields are shown whatever Jira says about them. A field
  * made mandatory by a screen behaviour is reported as optional by createmeta, so the option ids
  * needed to answer it would otherwise stay out of reach.
  */
 private Set<String> configuredExtras(JiraConfigStore.Config c){
  var extras=new LinkedHashSet<String>();
  var block=new JiraFieldDefaults(mapper,c.fieldDefaults()).block("subtaskExtraFields");
  if(block!=null)block.fieldNames().forEachRemaining(extras::add);
  return extras;
 }

 private List<Map<String,Object>> requiredSubtaskFields(JiraConfigStore.Config c,String token,List<Map<String,Object>> subtaskTypes,Map<String,Object> result,Set<String> extras){
  var out=new ArrayList<Map<String,Object>>();
  String failure=null;
  try{
   var meta=transport.get(c.baseUrl(),token,"/rest/api/2/issue/createmeta",
     Map.of("projectKeys",c.projectKey(),"expand","projects.issuetypes.fields"));
   var wanted=new HashSet<String>();
   for(var type:subtaskTypes)wanted.add(String.valueOf(type.get("id")));
   for(var project:meta.path("projects"))
    for(var type:project.path("issuetypes")){
     if(!wanted.contains(type.path("id").asText()))continue;
     var missing=new ArrayList<Map<String,Object>>();
     var fields=type.path("fields");
     fields.fieldNames().forEachRemaining(id->{
      var field=fields.path(id);
      if(!keep(field,id,extras))return;
      missing.add(describe(id,field.path("name").asText(id),field));
     });
     if(!missing.isEmpty())out.add(Map.of("type",type.path("name").asText(),"fields",missing));
    }
  }catch(IllegalStateException|IllegalArgumentException unavailable){
   failure=unavailable.getMessage();
  }
  // Jira 9 removed the expanded form above and answers per issue type instead; without this the
  // mandatory fields stay invisible until a create is rejected.
  if(out.isEmpty())for(var type:subtaskTypes){
   String id=String.valueOf(type.get("id"));
   try{
    var meta=transport.get(c.baseUrl(),token,"/rest/api/2/issue/createmeta/"+c.projectKey()+"/issuetypes/"+id,
      Map.of("maxResults","200"));
    var missing=new ArrayList<Map<String,Object>>();
    for(var field:meta.path("values")){
     String fieldId=field.path("fieldId").asText();
     if(!keep(field,fieldId,extras))continue;
     missing.add(describe(fieldId,field.path("name").asText(fieldId),field));
    }
    if(!missing.isEmpty())out.add(Map.of("type",String.valueOf(type.get("name")),"fields",missing));
    failure=null;
   }catch(IllegalStateException|IllegalArgumentException unavailable){
    if(failure==null)failure=unavailable.getMessage();
   }
  }
  if(out.isEmpty())result.put("subtaskFieldsNote",failure==null
    ? "Jira bu alt görev tipleri için ek zorunlu alan bildirmedi; subtaskExtraFields boş kalabilir."
    : "Zorunlu alanlar okunamadı: "+failure);
  return out;
 }
 private static boolean keep(com.fasterxml.jackson.databind.JsonNode field,String id,Set<String> extras){
  if(extras.contains(id))return true;
  return field.path("required").asBoolean()&&!SENT_BY_SPRINTBOARD.contains(id)&&!field.has("defaultValue");
 }
 private static Map<String,Object> describe(String id,String name,com.fasterxml.jackson.databind.JsonNode field){
  var options=new ArrayList<String>();
  for(var allowed:field.path("allowedValues"))
   options.add(allowed.path("value").asText(allowed.path("name").asText())+" = "+allowed.path("id").asText());
  return Map.of("id",id,"name",name,"options",options);
 }
 private void audit(String action,Map<String,Object> detail){
  try{
   var details=new LinkedHashMap<String,Object>(detail);details.put("actor",TaskActivity.actor());
   db.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json) VALUES(?,?,?,?,?)",java.sql.Timestamp.from(clock.instant()),"jira","config",action,mapper.writeValueAsString(details));
  }catch(Exception ignored){/* Auditing must never block a settings change. */}
 }

 private static String text(Map<String,Object> input,String key){return input.get(key) instanceof String s?s.trim():"";}
 private static boolean flag(Map<String,Object> input,String key){return input.get(key) instanceof Boolean b&&b;}
 private static int number(Map<String,Object> input,String key){return input.get(key) instanceof Number n?n.intValue():0;}
}
