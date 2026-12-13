package com.sprintboard;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Pulls the defects assigned to the team's Jira user into an approval queue, the Jira counterpart
 * of the Slack defect channel. A defect enters the queue once: whatever the decision, the queue row
 * stays and blocks a second import, and a defect whose key already sits in a backlog title (typed
 * in by hand before this existed) is not offered again either.
 */
@Service
public class JiraDefectIntakeService {
 static final int PAGE=50, MAX_PER_RUN=200;
 private static final Set<String> SUBTYPES=Set.of("TEST_DEFECT","PROD_DEFECT");
 private static final Set<String> SEVERITIES=Set.of("CRITICAL","HIGH","MEDIUM","LOW");
 private static final Set<String> ENVIRONMENTS=Set.of("DEV","SIT","SAT","UAT","PREPROD","PROD","OTHER");
 private static final Pattern ORDER_BY=Pattern.compile("(?is)\\s+order\\s+by\\s+.*$");

 private final JdbcTemplate db; private final JiraConfigStore configs; private final JiraTransport transport;
 private final ObjectMapper mapper; private final WorkspaceService workspace; private final Clock clock; private final boolean workerEnabled;
 /** Last run of each team, shown on that team's queue screen. */
 private record Run(String at,String error,int imported){}
 private final Map<Integer,Run> runs=new java.util.concurrent.ConcurrentHashMap<>();
 private TeamService teams;

 public JiraDefectIntakeService(JdbcTemplate db,JiraConfigStore configs,JiraTransport transport,ObjectMapper mapper,WorkspaceService workspace,Clock clock,@Value("${sprintboard.jira.worker-enabled:true}") boolean workerEnabled){
  this.db=db;this.configs=configs;this.transport=transport;this.mapper=mapper;this.workspace=workspace;this.clock=clock;this.workerEnabled=workerEnabled;
 }
 // Setter injection keeps the constructor used by the unit tests; without it the worker serves only the current team.
 @org.springframework.beans.factory.annotation.Autowired void setTeams(TeamService teams){this.teams=teams;}

 @Scheduled(fixedDelay=600000,initialDelay=60000) public void scheduled(){
  if(!workerEnabled)return;
  for(int team:teams==null?List.of(Tenant.id()):teams.activeIds())
   Tenant.run(team,()->{
    try{if(active(configs.load()))fetch();}
    catch(RuntimeException ignored){/* kept in the team's last error for the queue screen */}
   });
 }

 private static boolean active(JiraConfigStore.Config c){return c.enabled()&&c.patConfigured()&&c.defectImportEnabled()&&!c.baseUrl().isBlank()&&!c.defectAssignee().isBlank();}

 /** The user's query decides the project and status; the assignee and ordering are added here. */
 static String query(String jql,String assignee){
  String base=ORDER_BY.matcher(jql==null?"":jql.trim()).replaceFirst("").trim();
  String who="assignee = \""+assignee.replace("\"","")+"\"";
  return (base.isEmpty()?who:"("+base+") AND "+who)+" ORDER BY created DESC";
 }

 public synchronized Map<String,Object> fetch(){
  var c=configs.load();
  if(!active(c))throw new IllegalArgumentException("Jira defect çekme kapalı ya da Jira bağlantısı/atanan kullanıcı eksik.");
  int team=Tenant.id();
  String runAt=clock.instant().toString();
  var previous=runs.getOrDefault(team,new Run("","",0));
  runs.put(team,new Run(runAt,previous.error(),previous.imported()));
  var known=new HashSet<String>(db.queryForList("SELECT jira_key FROM jira_defect_inbox WHERE tenant_id=?",String.class,team));
  var knownIds=new HashSet<Long>(db.queryForList("SELECT jira_issue_id FROM jira_defect_inbox WHERE tenant_id=?",Long.class,team));
  int imported=0;RuntimeException failure=null;var errors=new ArrayList<String>();
  // Each query runs on its own: a project the token cannot see must not stop the other one.
  for(String[] source:new String[][]{{"TEST",c.defectJql(),"Test defect sorgusu"},{"PROD",c.prodDefectJql(),"Prod defect sorgusu"}}){
   try{imported+=fetch(c,source[0],source[1],known,knownIds);}
   catch(RuntimeException e){
    errors.add(source[2]+": "+(e.getMessage()==null?"çalıştırılamadı.":e.getMessage()));
    if(failure==null)failure=e;
   }
  }
  String lastError=String.join(" · ",errors);
  runs.put(team,new Run(runAt,lastError,imported));
  if(failure!=null)throw new IllegalStateException(lastError,failure);
  return status();
 }

 private int fetch(JiraConfigStore.Config c,String kind,String userJql,Set<String> known,Set<Long> knownIds){
  if(userJql==null||userJql.isBlank())return 0;
  var defaults=new JiraFieldDefaults(mapper,c.fieldDefaults());
  String tcField=defaults.text("tcTaskFieldId","customfield_10356"),foundField=defaults.text("defectCaseFoundInFieldId","");
  String fields="summary,description,status,priority,reporter,"+tcField+(foundField.isBlank()?"":","+foundField);
  String token=configs.token(),jql=query(userJql,c.defectAssignee());
  int imported=0;
  for(int start=0;start<MAX_PER_RUN;start+=PAGE){
   var page=transport.get(c.baseUrl(),token,"/rest/api/2/search",Map.of("jql",jql,"fields",fields,"startAt",String.valueOf(start),"maxResults",String.valueOf(PAGE)));
   var issues=page.path("issues");
   for(var issue:issues){
    String key=issue.path("key").asText("");long id=issue.path("id").asLong(0);
    if(key.isBlank()||id==0||known.contains(key)||knownIds.contains(id)||inBacklog(key))continue;
    var f=issue.path("fields");
    db.update("INSERT INTO jira_defect_inbox(id,tenant_id,jira_key,jira_issue_id,summary,description,tc_task_id,case_found_in,jira_status,jira_priority,reporter_name,fetched_at,status,defect_kind) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,'PENDING',?)",
      "jira-defect-"+UUID.randomUUID(),Tenant.id(),key,id,cut(f.path("summary").asText(""),500),f.path("description").asText(""),cut(plain(f.path(tcField)),60),cut(plain(foundField.isBlank()?null:f.path(foundField)),80),
      cut(f.path("status").path("name").asText(""),60),cut(f.path("priority").path("name").asText(""),40),cut(f.path("reporter").path("displayName").asText(""),300),clock.instant().toString(),kind);
    known.add(key);knownIds.add(id);imported++;
   }
   if(issues.size()<PAGE||start+PAGE>=page.path("total").asInt(0))break;
  }
  return imported;
 }
 /** Defects were copied in by pasting the key into a backlog title before this queue existed. */
 private boolean inBacklog(String key){
  for(String title:db.queryForList("SELECT title FROM backlog_item WHERE tenant_id=? AND UPPER(title) LIKE ?",String.class,Tenant.id(),"%"+key.toUpperCase(Locale.ROOT)+"%"))
   if(JiraPbiService.defectKeys(title,key.substring(0,key.indexOf('-'))).contains(key.toUpperCase(Locale.ROOT)))return true;
  return false;
 }

 /** Custom fields arrive as text, numbers, option objects or lists of those. */
 private static String plain(JsonNode node){
  if(node==null||node.isNull()||node.isMissingNode())return "";
  if(node.isArray()){var parts=new ArrayList<String>();for(var n:node)parts.add(plain(n));return String.join(", ",parts);}
  if(node.isObject())return node.path("value").asText(node.path("name").asText(node.path("key").asText("")));
  return node.asText("");
 }
 private static String cut(String value,int max){String v=value==null?"":value.strip();return v.length()>max?v.substring(0,max):v;}

 public Map<String,Object> status(){
  var c=configs.load();var s=new LinkedHashMap<String,Object>();
  s.put("enabled",c.defectImportEnabled());s.put("ready",c.enabled()&&c.patConfigured()&&!c.defectAssignee().isBlank());
  s.put("assignee",c.defectAssignee());s.put("jql",c.defectJql());s.put("prodJql",c.prodDefectJql());
  var run=runs.getOrDefault(Tenant.id(),new Run("","",0));
  s.put("lastRunAt",run.at());s.put("lastImported",run.imported());s.put("lastError",run.error());
  return s;
 }

 public Map<String,Object> intake(boolean enabled,String actor){
  configs.defectImport(enabled);
  audit("config","defect-import-"+(enabled?"enabled":"disabled"),Map.of("actor",actor));
  return status();
 }

 private Map<String,Object> row(java.sql.ResultSet r,String baseUrl)throws java.sql.SQLException{
  var p=new LinkedHashMap<String,Object>();
  for(String[] col:new String[][]{{"id","id"},{"jiraKey","jira_key"},{"summary","summary"},{"description","description"},{"tcTaskId","tc_task_id"},{"caseFoundIn","case_found_in"},{"jiraStatus","jira_status"},{"jiraPriority","jira_priority"},{"reporterName","reporter_name"},{"fetchedAt","fetched_at"},{"status","status"},{"decidedAt","decided_at"},{"decidedBy","decided_by"},{"decisionNote","decision_note"},{"backlogId","backlog_id"},{"taskId","task_id"},{"sprintId","sprint_id"},{"kind","defect_kind"}})
   p.put(col[0],Objects.toString(r.getString(col[1]),"").strip());
  if(p.get("kind").toString().isBlank())p.put("kind","TEST");
  p.put("taskSubtype",p.get("kind").equals("PROD")?"PROD_DEFECT":"TEST_DEFECT");
  p.put("url",baseUrl+"/browse/"+p.get("jiraKey"));
  p.put("severity",severity(p.get("jiraPriority").toString()));
  String found=p.get("caseFoundIn").toString().toUpperCase(Locale.ROOT).replace("-","");
  p.put("environment",ENVIRONMENTS.contains(found)?found:p.get("kind").equals("PROD")?"PROD":"OTHER");
  return p;
 }

 /** A starting point for the admin, who confirms or changes it before approving. */
 static String severity(String priority){
  String p=priority.toLowerCase(Locale.ROOT);
  if(p.contains("block")||p.contains("critical")||p.contains("highest")||p.contains("kritik"))return "CRITICAL";
  if(p.contains("high")||p.contains("major")||p.contains("yüksek"))return "HIGH";
  if(p.contains("low")||p.contains("minor")||p.contains("trivial")||p.contains("düşük"))return "LOW";
  return "MEDIUM";
 }

 public Map<String,Object> list(String filter,int page){
  if(!Set.of("WAITING","APPROVED","REJECTED","ALL").contains(filter)||page<0||page>100000)throw new IllegalArgumentException("Geçersiz kuyruk filtresi.");
  int team=Tenant.id();
  String where=" WHERE tenant_id=?"+(switch(filter){case "WAITING"->" AND status='PENDING'";case "ALL"->"";default->" AND status='"+filter+"'";});
  String base=configs.load().baseUrl();
  var out=new LinkedHashMap<String,Object>();
  out.put("items",db.query("SELECT * FROM jira_defect_inbox"+where+" ORDER BY fetched_at DESC,id OFFSET ? ROWS FETCH NEXT 20 ROWS ONLY",(r,n)->row(r,base),team,page*20));
  out.put("total",db.queryForObject("SELECT COUNT(*) FROM jira_defect_inbox"+where,Integer.class,team));
  out.put("pending",db.queryForObject("SELECT COUNT(*) FROM jira_defect_inbox WHERE tenant_id=? AND status='PENDING'",Integer.class,team));
  out.put("intake",status());
  return out;
 }

 @Transactional public Map<String,Object> decide(String id,Map<String,Object> input,String actor){
  String base=configs.load().baseUrl();
  var rows=db.query("SELECT * FROM jira_defect_inbox WHERE id=? AND tenant_id=? FOR UPDATE",(r,n)->row(r,base),id,Tenant.id());
  if(rows.isEmpty())throw new IllegalArgumentException("Jira defect kaydı bulunamadı.");
  var p=rows.getFirst();
  if(!"PENDING".equals(p.get("status")))throw new IllegalArgumentException("Bu defect için daha önce karar verilmiş; listeyi yenileyin.");
  String action=Objects.toString(input.get("action"),""),note=Objects.toString(input.get("note"),"").strip();
  if(note.length()>1000)throw new IllegalArgumentException("Karar notu en fazla 1.000 karakter.");
  String backlog=null,task=null,sprint=null;
  if(action.equals("APPROVE")){
   String target=Objects.toString(input.get("target"),"BACKLOG"),subtype=Objects.toString(input.get("taskSubtype"),""),severity=Objects.toString(input.get("severity"),""),environment=Objects.toString(input.get("environment"),"");
   if(!Set.of("BACKLOG","SPRINT").contains(target))throw new IllegalArgumentException("Hedef BACKLOG veya SPRINT olmalı.");
   if(!SUBTYPES.contains(subtype))throw new IllegalArgumentException("Defect türü Test Defect veya Prod Defect olmalı.");
   if(!SEVERITIES.contains(severity))throw new IllegalArgumentException("Önem CRITICAL, HIGH, MEDIUM veya LOW olmalı.");
   if(!ENVIRONMENTS.contains(environment))throw new IllegalArgumentException("Ortam DEV, SIT, SAT, UAT, PREPROD, PROD veya OTHER olmalı.");
   Object raw=input.getOrDefault("estimatedHours",0);
   if(!(raw instanceof Number hours)||!Double.isFinite(hours.doubleValue())||hours.doubleValue()<0||hours.doubleValue()>10000)throw new IllegalArgumentException("Efor 0–10.000 saat olmalı.");
   // The key stays in the title: the PBI sent to Jira is linked back to this defect through it.
   String title=cut(p.get("jiraKey")+" "+p.get("summary"),300);
   var draft=new LinkedHashMap<String,Object>();
   draft.put("title",title);draft.put("taskCategory","DEFECT");draft.put("taskSubtype",subtype);draft.put("size",input.get("size"));draft.put("storyPoints",input.get("storyPoints"));draft.put("estimatedHours",hours.doubleValue());
   draft.put("roadmapId",Objects.toString(input.get("roadmapId"),""));draft.put("criteria",criteria(p));
   draft.put("defect",Map.of("severity",severity,"environment",environment,"verification","NOT_CHECKED"));
   if(target.equals("SPRINT")){
    sprint=Objects.toString(input.get("sprintId"),"");
    var states=db.queryForList("SELECT status FROM sprint WHERE id=? AND tenant_id=? FOR UPDATE",String.class,sprint,Tenant.id());
    if(states.size()!=1||!states.getFirst().equals("active"))throw new IllegalArgumentException("Seçilen sprint artık aktif değil; güncel sprinti seçin veya backlog'a alın.");
    if(!Boolean.TRUE.equals(input.get("confirmed")))throw new IllegalArgumentException("Aktif sprint kapsamına eklemeyi onaylayın.");
    draft.put("readinessAcknowledged",true);draft.put("reason",note.isBlank()?"Jira defect'i admin onayıyla eklendi.":note);draft.put("reserveTaskId",Objects.toString(input.get("reserveTaskId"),""));
    var added=workspace.createSprintTask(sprint,draft);task=added.get("id").toString();backlog=added.get("backlogId").toString();
   }else backlog=workspace.createBacklog(draft).get("id").toString();
   db.update("UPDATE defect_detail SET source_url=?,reporter_name=? WHERE backlog_id=?",cut(p.get("url").toString(),300),p.get("reporterName"),backlog);
  }else if(!action.equals("REJECT"))throw new IllegalArgumentException("Karar APPROVE veya REJECT olmalı.");
  String state=action.equals("APPROVE")?"APPROVED":"REJECTED";
  db.update("UPDATE jira_defect_inbox SET status=?,decided_at=?,decided_by=?,decision_note=?,backlog_id=?,task_id=?,sprint_id=? WHERE id=? AND tenant_id=?",state,clock.instant().toString(),actor,note,backlog,task,sprint,id,Tenant.id());
  audit(id,state,Map.of("actor",actor,"jiraKey",p.get("jiraKey"),"backlogId",backlog==null?"":backlog,"note",note));
  return Map.of("status",state,"backlogId",backlog==null?"":backlog,"sprintId",sprint==null?"":sprint);
 }

 private static String criteria(Map<String,Object> p){
  var out=new StringBuilder();
  String description=p.get("description").toString();
  if(!description.isBlank())out.append(cut(description,9000)).append("\n\n");
  out.append("Jira defect: ").append(p.get("jiraKey")).append(" — ").append(p.get("url"));
  if(!p.get("tcTaskId").toString().isBlank())out.append("\nTC task: ").append(p.get("tcTaskId"));
  return out.toString();
 }

 private void audit(String id,String action,Map<String,Object> detail){
  try{db.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json,tenant_id) VALUES(CURRENT_TIMESTAMP,'jira-defect-inbox',?,?,?,?)",id,action,mapper.writeValueAsString(detail),Tenant.present()?Tenant.id():null);}
  catch(Exception ignored){/* Auditing must never block a decision. */}
 }
}
