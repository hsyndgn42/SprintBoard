package com.sprintboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Keeps the owner of a Jira PBI, and one subtask per assigned person, in step with the plan.
 *
 * This cannot be done while the PBI is created. A backlog item reaches Jira the moment it enters a
 * sprint, but the people are chosen afterwards on the planning page, and they keep changing while
 * the sprint runs. So the work is reconciled: every assignment change marks the task, and each tick
 * performs at most one Jira request until Jira matches the plan.
 *
 * A person who left the task keeps their subtask. Jira subtasks carry worklogs and comments that
 * only their owner can judge, so the subtask is commented and released instead of deleted.
 */
@Service
public class JiraAssignmentService {
 private static final int MAX_ATTEMPTS=8;
 private static final long[] BACKOFF_SECONDS={60,300,900,1800,3600,7200,14400,28800};
 /** Jira rejects a summary over 255 characters, and the name takes part of the budget. */
 private static final int SUMMARY_LIMIT=250;

 private final JdbcTemplate db; private final JiraConfigStore configs; private final JiraTransport transport; private final ObjectMapper mapper; private final Clock clock;
 public JiraAssignmentService(JdbcTemplate db,JiraConfigStore configs,JiraTransport transport,ObjectMapper mapper,Clock clock){
  this.db=db;this.configs=configs;this.transport=transport;this.mapper=mapper;this.clock=clock;
 }

 /** Marks one task as needing a Jira pass. Safe to call repeatedly; the pass itself is idempotent. */
 public void request(String taskId){
  if(taskId==null||taskId.isBlank())return;
  if(!configs.load().enabled())return;
  if(db.queryForObject("SELECT COUNT(*) FROM sprint_task t JOIN sprint s ON s.id=t.sprint_id AND s.tenant_id=? WHERE t.id=?",Integer.class,Tenant.id(),taskId)==0)return;
  Sql.upsert(db,"jira_task_sync","task_id","state,attempts,last_error,next_attempt_at,updated_at",taskId,"PENDING",0,"",null,now());
 }

 /**
  * Gives up on nothing permanently. A rejection usually means a field the settings did not know
  * about, so once the settings change the failed tasks are queued again rather than needing
  * somebody to touch every assignment by hand.
  */
 public int retryFailed(){
  return db.update("UPDATE jira_task_sync SET state='PENDING',attempts=0,next_attempt_at=NULL,updated_at=? "+
    "WHERE (state='FAILED' OR (state='DONE' AND LENGTH(last_error)>0))"+
    " AND task_id IN (SELECT t.id FROM sprint_task t JOIN sprint s ON s.id=t.sprint_id WHERE s.tenant_id=?)",now(),Tenant.id());
 }

 /** A renamed or newly mapped Jira account changes the owner of everything this person is on. */
 public void memberChanged(String memberId){
  if(memberId==null||memberId.isBlank())return;
  if(!configs.load().enabled())return;
  for(String taskId:db.queryForList("""
    SELECT a.task_id FROM assignment a JOIN sprint_task t ON t.id=a.task_id JOIN sprint s ON s.id=t.sprint_id AND s.tenant_id=?
    WHERE a.member_id=? AND s.status IN ('active','planned')""",String.class,Tenant.id(),memberId))request(taskId);
 }

 /** One unit of work per call so the whole application stays inside Jira's request budget. */
 public boolean syncNext(){
  var config=configs.load();
  if(!config.enabled())return false;
  // A row whose task is gone belongs to no team; whichever team sees it first drops it in reconcile().
  var due=db.queryForList("SELECT j.task_id,j.attempts,j.assignee,j.adopted FROM jira_task_sync j LEFT JOIN sprint_task t ON t.id=j.task_id LEFT JOIN sprint s ON s.id=t.sprint_id"
    +" WHERE j.state='PENDING' AND (j.next_attempt_at IS NULL OR j.next_attempt_at<=?) AND (s.tenant_id=? OR t.id IS NULL) ORDER BY j.updated_at FETCH FIRST 1 ROWS ONLY",now(),Tenant.id());
  if(due.isEmpty())return false;
  var row=due.getFirst();
  String taskId=String.valueOf(row.get("TASK_ID"));
  int attempts=row.get("ATTEMPTS") instanceof Number n?n.intValue():0;
  try{
   return reconcile(config,taskId,Objects.toString(row.get("ASSIGNEE"),""),Boolean.TRUE.equals(row.get("ADOPTED")),attempts);
  }catch(JiraTransport.RateLimited waiting){
   defer(taskId,waiting.seconds,"Jira istek sınırı; otomatik yeniden denenecek.");return true;
  }catch(JiraTransport.Rejected rejected){
   fail(taskId,message(rejected));return true;
  }catch(RuntimeException failure){
   if(attempts+1>=MAX_ATTEMPTS)fail(taskId,message(failure));
   else defer(taskId,BACKOFF_SECONDS[Math.min(attempts,BACKOFF_SECONDS.length-1)],message(failure));
   return true;
  }
 }

 private boolean reconcile(JiraConfigStore.Config config,String taskId,String lastAssignee,boolean adopted,int attempts){
  var tasks=db.queryForList("""
    SELECT t.title,t.task_category,t.status,b.priority,s.status sprint_status,l.jira_issue_key,l.state link_state
    FROM sprint_task t JOIN sprint s ON s.id=t.sprint_id AND s.tenant_id=?
    JOIN backlog_item b ON b.id=t.backlog_id
    LEFT JOIN jira_issue_link l ON l.local_kind='backlog' AND l.local_id=t.backlog_id
    WHERE t.id=?""",Tenant.id(),taskId);
  // The task was removed from the sprint between the request and this pass.
  if(tasks.isEmpty()){db.update("DELETE FROM jira_task_sync WHERE task_id=?",taskId);return false;}
  var task=tasks.getFirst();
  String linkState=Objects.toString(task.get("LINK_STATE"),""),pbiKey=Objects.toString(task.get("JIRA_ISSUE_KEY"),"");
  // Support-scoped defects and anything else that never reaches Jira have nothing to own.
  if(linkState.isBlank()){db.update("DELETE FROM jira_task_sync WHERE task_id=?",taskId);return false;}
  if(!"SENT".equals(linkState)||pbiKey.isBlank()){defer(taskId,60,"PBI henüz açılmadı; açılınca atamalar Jira'ya yazılacak.");return false;}
  // A finished sprint is a record, not a plan; its owners are whatever Jira ended up with. Only the
  // close itself is carried over: work that ended Done is walked to Done in Jira, the rest stays open.
  boolean finished="done".equals(Objects.toString(task.get("STATUS"),""));
  String sprintStatus=Objects.toString(task.get("SPRINT_STATUS"),"");
  if(!List.of("active","planned").contains(sprintStatus)){
   if(!finished){done(taskId,"");return false;}
   return track(config,taskId,pbiKey,DONE,"",attempts);
  }

  var assigned=db.queryForList("""
    SELECT a.member_id,a.estimated_hours,m.name,m.jira_username FROM assignment a JOIN member m ON m.id=a.member_id
    WHERE a.task_id=? AND a.support_only=false ORDER BY a.estimated_hours DESC,m.name""",taskId);
  var usable=new ArrayList<Map<String,Object>>();
  var unmapped=new ArrayList<String>();
  for(var person:assigned){
   if(Objects.toString(person.get("JIRA_USERNAME"),"").isBlank())unmapped.add(Objects.toString(person.get("NAME"),""));
   else usable.add(person);
  }
  String note=unmapped.isEmpty()?"":"Jira kullanıcı adı girilmemiş: "+String.join(", ",unmapped)+". Üyeler sayfasından ekleyin.";

  // The owner carries the PBI, so the person with the largest share of the work takes it.
  String owner=usable.isEmpty()?"":Objects.toString(usable.getFirst().get("JIRA_USERNAME"),"");
  if(!owner.equals(lastAssignee)){
   var fields=mapper.createObjectNode();
   if(owner.isBlank())fields.putNull("assignee");
   else fields.set("assignee",mapper.createObjectNode().put("name",owner));
   var body=mapper.createObjectNode();body.set("fields",fields);
   transport.put(config.baseUrl(),configs.token(),"/rest/api/2/issue/"+pbiKey,body);
   db.update("UPDATE jira_task_sync SET assignee=?,attempts=0,last_error=?,next_attempt_at=NULL,updated_at=? WHERE task_id=?",owner,note,now(),taskId);
   audit(taskId,"jira-assignee-set",Map.of("pbiKey",pbiKey,"assignee",owner));
   return true;
  }

  var defaults=new JiraFieldDefaults(mapper,config.fieldDefaults());
  String category=Objects.toString(task.get("TASK_CATEGORY"),"");
  // Finished work needs no plan, only a Jira that agrees it is finished.
  if(!finished){
  // Jira keeps a separate subtask type per discipline (Sub-Analyze, Sub-Design, Sub-Development),
  // so the type follows the category of the work rather than being one value for everything.
  String subtaskType=defaults.option("subtaskTypeByCategory",category,"");
  if(subtaskType.isBlank()){
   done(taskId,join(note,"Jira ayarlarında "+(category.isBlank()?"bu kategori":category)+" için alt görev tipi tanımlı değil; alt görev açılmadı."));
   return false;
  }

  // Routine work is shared by the whole team, so a subtask for every member would bury the board
  // in copies of the same chore. One person keeps the record of it.
  List<Map<String,Object>> subtaskPeople=usable;
  if("BAU".equals(category)){
   String only=defaults.text("bauSubtaskUsername","");
   if(only.isBlank()){
    done(taskId,join(note,"Jira ayarlarında bauSubtaskUsername tanımlı değil; BAU işi için alt görev açılmadı."));
    return false;
   }
   // The record belongs to this person whether or not the planning page names them, because
   // routine work is often planned onto others while one person still has to account for it.
   var keeper=db.queryForList("SELECT id,name,jira_username FROM member WHERE tenant_id=? AND LOWER(jira_username)=?",Tenant.id(),only.toLowerCase(Locale.ROOT));
   if(keeper.isEmpty()){
    done(taskId,join(note,"bauSubtaskUsername ("+only+") hiçbir üyenin Jira kullanıcı adıyla eşleşmiyor; alt görev açılmadı."));
    return false;
   }
   var mine=new HashMap<String,Object>();
   mine.put("MEMBER_ID",keeper.getFirst().get("ID"));
   mine.put("JIRA_USERNAME",keeper.getFirst().get("JIRA_USERNAME"));
   mine.put("ESTIMATED_HOURS",usable.stream().filter(p->only.equalsIgnoreCase(Objects.toString(p.get("JIRA_USERNAME"),""))).findFirst()
     .map(p->p.get("ESTIMATED_HOURS")).orElse(0));
   subtaskPeople=List.of(mine);
  }

  var known=new HashSet<>(db.queryForList("SELECT member_id FROM jira_subtask_link WHERE task_id=?",String.class,taskId));
  var missing=new ArrayList<Map<String,Object>>();
  for(var person:subtaskPeople)if(!known.contains(Objects.toString(person.get("MEMBER_ID"),"")))missing.add(person);

  // Somebody may already have a subtask opened by hand, and a second one would be noise nobody
  // asked for. Jira is asked once per task what hangs under the PBI before anything is created.
  if(!missing.isEmpty()&&!adopted){adopt(config,taskId,pbiKey,missing,note);return true;}

  for(var person:missing){
   createSubtask(config,defaults,subtaskType,taskId,pbiKey,task,person,note);
   return true;
  }

  var wanted=new HashSet<String>();
  for(var person:subtaskPeople)wanted.add(Objects.toString(person.get("MEMBER_ID"),""));
  for(var link:db.queryForList("SELECT id,member_id,jira_issue_key FROM jira_subtask_link WHERE task_id=?",taskId)){
   String memberId=Objects.toString(link.get("MEMBER_ID"),"");
   if(wanted.contains(memberId))continue;
   release(config,taskId,link,note);
   return true;
  }
  }

  // The board decides how far the work has got; Jira is walked to the same place. Routine work
  // has no Doing card on the board, but it runs for the whole of an active sprint.
  String status=Objects.toString(task.get("STATUS"),"");
  boolean runningBau="BAU".equals(category)&&"active".equals(sprintStatus);
  String target=finished?DONE:("doing".equals(status)||runningBau?IN_PROGRESS:"");
  if(target.isBlank()){done(taskId,note);return false;}
  return track(config,taskId,pbiKey,target,note,attempts);
 }

 private static final String DONE="done",IN_PROGRESS="indeterminate";

 /**
  * Walks the PBI and every subtask under it to the status category the board is in. Jira refuses
  * to finish a parent while a child is open, and the children here are all of them, not only the
  * ones SprintBoard opened: somebody else's subtask blocks the close just as surely.
  */
 private boolean track(JiraConfigStore.Config config,String taskId,String pbiKey,String target,String note,int attempts){
  if(attempts>=MAX_ATTEMPTS){
   done(taskId,join(note,"Jira durumu ilerletilemedi; "+pbiKey+" kaydını elle güncelleyin."));
   return false;
  }
  var issue=transport.get(config.baseUrl(),configs.token(),"/rest/api/2/issue/"+pbiKey,Map.of("fields","subtasks,status"));
  for(var sub:issue.path("fields").path("subtasks")){
   if(reached(sub.path("fields").path("status"),target))continue;
   return step(config,taskId,sub.path("key").asText(),target,note,"Alt görev");
  }
  if(!reached(issue.path("fields").path("status"),target))return step(config,taskId,pbiKey,target,note,"PBI");
  done(taskId,note);
  return false;
 }

 private boolean step(JiraConfigStore.Config config,String taskId,String key,String target,String note,String what){
  String failure=advance(config,key,target);
  if(failure!=null){
   done(taskId,join(note,what+" "+key+" ilerletilemedi: "+failure+" Jira'dan elle yapın."));
   return false;
  }
  // Another pass follows: a workflow that goes through In Progress needs more than one move.
  db.update("UPDATE jira_task_sync SET attempts=attempts+1,last_error=?,next_attempt_at=NULL,updated_at=? WHERE task_id=?",note,now(),taskId);
  audit(taskId,"jira-status-advanced",Map.of("issueKey",key,"target",target));
  return true;
 }

 private static boolean reached(com.fasterxml.jackson.databind.JsonNode status,String target){
  String category=status.path("statusCategory").path("key").asText();
  return DONE.equals(target)?DONE.equals(category):!"new".equals(category);
 }

 /**
  * Returns null when a move was made, otherwise why none was. Workflows usually insist on passing
  * through In Progress before anything can be finished, so a missing direct route is not a
  * failure: the intermediate step is taken and the next pass carries on from there.
  */
 private String advance(JiraConfigStore.Config config,String key,String target){
  if(key.isBlank())return "anahtar yok";
  var moves=transport.get(config.baseUrl(),configs.token(),"/rest/api/2/issue/"+key+"/transitions",Map.of());
  String id=pick(moves,target),name="";
  if(id.isBlank()&&DONE.equals(target))id=pick(moves,IN_PROGRESS);
  if(id.isBlank())return "uygun geçiş yok (iş akışı izin vermiyor)";
  for(var move:moves.path("transitions"))if(id.equals(move.path("id").asText()))name=move.path("name").asText();
  var body=mapper.createObjectNode();
  body.set("transition",mapper.createObjectNode().put("id",id));
  try{transport.post(config.baseUrl(),configs.token(),"/rest/api/2/issue/"+key+"/transitions",body);}
  catch(JiraTransport.Rejected refused){return name+" reddedildi: "+message(refused);}
  return null;
 }
 private static String pick(com.fasterxml.jackson.databind.JsonNode moves,String category){
  for(var move:moves.path("transitions"))
   if(category.equals(move.path("to").path("statusCategory").path("key").asText()))return move.path("id").asText();
  return "";
 }

 /**
  * Claims subtasks that already exist under the PBI. The match is the assignee alone, not the
  * type: a subtask opened by hand may be a Sub-Code Review while the category says development,
  * and opening a second one for the same person helps nobody. Types are left as they are.
  */
 private void adopt(JiraConfigStore.Config config,String taskId,String pbiKey,List<Map<String,Object>> missing,String note){
  var byUsername=new HashMap<String,Map<String,Object>>();
  for(var person:missing)byUsername.put(Objects.toString(person.get("JIRA_USERNAME"),"").toLowerCase(Locale.ROOT),person);
  int claimed=0;
  try{
   var found=transport.get(config.baseUrl(),configs.token(),"/rest/api/2/search",
     Map.of("jql","parent="+pbiKey,"fields","assignee,status","maxResults","100"));
   var taken=new HashSet<String>();
   for(var issue:found.path("issues")){
    // Finished subtasks from an earlier sprint stay as the record of that work; the new sprint
    // gets its own, otherwise the carried-over work would start out already closed.
    if("done".equals(issue.path("fields").path("status").path("statusCategory").path("key").asText("")))continue;
    String username=issue.path("fields").path("assignee").path("name").asText("").toLowerCase(Locale.ROOT);
    var person=byUsername.get(username);
    if(username.isBlank()||person==null||!taken.add(username))continue;
    db.update("INSERT INTO jira_subtask_link(id,task_id,member_id,jira_issue_id,jira_issue_key,created_at) VALUES(?,?,?,?,?,?)",
      "jirasub-"+UUID.randomUUID(),taskId,person.get("MEMBER_ID"),issue.path("id").asLong(),issue.path("key").asText(),now());
    audit(taskId,"jira-subtask-adopted",Map.of("pbiKey",pbiKey,"subtaskKey",issue.path("key").asText(),"assignee",username));
    claimed++;
   }
  }catch(JiraTransport.Rejected unsearchable){
   // A board without search permission must not stop the rest; worst case a duplicate appears.
  }
  db.update("UPDATE jira_task_sync SET adopted=true,attempts=0,last_error=?,next_attempt_at=NULL,updated_at=? WHERE task_id=?",
    claimed==0?note:join(note,claimed+" mevcut alt görev devralındı."),now(),taskId);
 }


 private void createSubtask(JiraConfigStore.Config config,JiraFieldDefaults defaults,String subtaskType,String taskId,String pbiKey,Map<String,Object> task,Map<String,Object> person,String note){
  String username=Objects.toString(person.get("JIRA_USERNAME"),"");
  double hours=person.get("ESTIMATED_HOURS") instanceof Number n?n.doubleValue():0;
  var fields=mapper.createObjectNode();
  fields.set("project",mapper.createObjectNode().put("key",config.projectKey()));
  fields.set("parent",mapper.createObjectNode().put("key",pbiKey));
  fields.set("issuetype",mapper.createObjectNode().put("id",subtaskType));
  fields.put("summary",summary(Objects.toString(task.get("TITLE"),"")));
  fields.set("assignee",mapper.createObjectNode().put("name",username));
  // Jira marks description and priority as required on the subtask screen.
  fields.put("description","SprintBoard planı: "+trim(hours)+" saat. Ana kayıt: "+pbiKey);
  fields.set("priority",mapper.createObjectNode().put("id",defaults.option("priorityByRoadmapPriority",Objects.toString(task.get("PRIORITY"),""),"3")));
  // The planned hours belong in the estimate Jira reports on, not only in the text.
  String estimate=estimate(hours);
  if(!estimate.isBlank()){
   var time=mapper.createObjectNode();
   time.put("originalEstimate",estimate);
   time.put("remainingEstimate",estimate);
   fields.set("timetracking",time);
  }
  // Projects make their own fields mandatory through behaviours createmeta never reports,
  // so anything else the subtask screen demands is added from the settings without a release.
  var extra=defaults.block("subtaskExtraFields");
  if(extra!=null)extra.fields().forEachRemaining(entry->fields.set(entry.getKey(),entry.getValue()));
  var body=mapper.createObjectNode();body.set("fields",fields);
  var created=send(config,body,fields);
  String key=created.path("key").asText();
  if(key.isBlank())throw new IllegalStateException("Alt görev anahtarı dönmedi.");
  db.update("INSERT INTO jira_subtask_link(id,task_id,member_id,jira_issue_id,jira_issue_key,created_at) VALUES(?,?,?,?,?,?)",
    "jirasub-"+UUID.randomUUID(),taskId,person.get("MEMBER_ID"),created.path("id").asLong(),key,now());
  db.update("UPDATE jira_task_sync SET attempts=0,last_error=?,next_attempt_at=NULL,updated_at=? WHERE task_id=?",note,now(),taskId);
  audit(taskId,"jira-subtask-created",Map.of("pbiKey",pbiKey,"subtaskKey",key,"assignee",username));
 }

 /**
  * The extra fields are one list for every subtask type, but Jira puts different fields on
  * different screens, and it rejects anything that is not on the one it is about to use. Rather
  * than keeping a list per type in the settings, the fields Jira names as unwanted are dropped and
  * the create is tried once more.
  */
 private com.fasterxml.jackson.databind.JsonNode send(JiraConfigStore.Config config,com.fasterxml.jackson.databind.node.ObjectNode body,com.fasterxml.jackson.databind.node.ObjectNode fields){
  try{return transport.post(config.baseUrl(),configs.token(),"/rest/api/2/issue",body);}
  catch(JiraTransport.Rejected refused){
   var unwanted=notOnTheScreen(refused.getMessage());
   if(unwanted.isEmpty())throw refused;
   unwanted.forEach(fields::remove);
   return transport.post(config.baseUrl(),configs.token(),"/rest/api/2/issue",body);
  }
 }
 private static final java.util.regex.Pattern FIELD_ID=java.util.regex.Pattern.compile("customfield_\\d+");
 private static Set<String> notOnTheScreen(String message){
  if(message==null||!message.contains("cannot be set"))return Set.of();
  var found=new LinkedHashSet<String>();
  var matcher=FIELD_ID.matcher(message);
  while(matcher.find())found.add(matcher.group());
  return found;
 }

 /**
  * The person is off the task here, but their subtask may already hold logged work, so Jira is
  * told what happened and a human decides. The local link goes either way: if they come back, a
  * fresh subtask is opened rather than silently reviving one somebody may have closed.
  */
 private void release(JiraConfigStore.Config config,String taskId,Map<String,Object> link,String note){
  String key=Objects.toString(link.get("JIRA_ISSUE_KEY"),"");
  if(!key.isBlank()){
   var body=mapper.createObjectNode();
   body.put("body","SprintBoard: bu iş artık bu kişiye atanmıyor. Alt görev otomatik kapatılmaz; gerekiyorsa Jira'dan kapatın.");
   try{transport.post(config.baseUrl(),configs.token(),"/rest/api/2/issue/"+key+"/comment",body);}
   catch(JiraTransport.Rejected gone){/* a deleted or moved subtask must not block the rest */}
  }
  db.update("DELETE FROM jira_subtask_link WHERE id=?",link.get("ID"));
  db.update("UPDATE jira_task_sync SET attempts=0,last_error=?,next_attempt_at=NULL,updated_at=? WHERE task_id=?",note,now(),taskId);
  audit(taskId,"jira-subtask-released",Map.of("subtaskKey",key,"memberId",Objects.toString(link.get("MEMBER_ID"),"")));
 }

 static String summary(String title){
  return title.length()>SUMMARY_LIMIT?title.substring(0,SUMMARY_LIMIT):title;
 }
 /** Jira reads an estimate as "3w 4d 12h"; a half hour of planning must not round away to nothing. */
 static String estimate(double hours){
  long minutes=Math.round(hours*60);
  if(minutes<=0)return "";
  long whole=minutes/60,rest=minutes%60;
  return (whole>0?whole+"h":"")+(rest>0?(whole>0?" ":"")+rest+"m":"");
 }
 private static String trim(double hours){return hours==Math.rint(hours)?String.valueOf((long)hours):String.valueOf(hours);}
 private static String join(String first,String second){return first.isBlank()?second:first+" "+second;}

 private void done(String taskId,String note){
  db.update("UPDATE jira_task_sync SET state='DONE',attempts=0,last_error=?,next_attempt_at=NULL,updated_at=? WHERE task_id=?",cut(note),now(),taskId);
 }
 private void fail(String taskId,String reason){
  db.update("UPDATE jira_task_sync SET state='FAILED',attempts=attempts+1,last_error=?,next_attempt_at=NULL,updated_at=? WHERE task_id=?",cut(reason),now(),taskId);
  audit(taskId,"jira-assignment-failed",Map.of("error",cut(reason)));
 }
 private void defer(String taskId,long seconds,String reason){
  db.update("UPDATE jira_task_sync SET attempts=attempts+1,last_error=?,next_attempt_at=?,updated_at=? WHERE task_id=?",
    cut(reason),clock.instant().plusSeconds(seconds).toString(),now(),taskId);
 }
 private void audit(String taskId,String action,Map<String,Object> detail){
  try{
   var details=new LinkedHashMap<String,Object>(detail);details.put("actor","system");
   db.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json,tenant_id) VALUES(?,?,?,?,?,?)",Timestamp.from(clock.instant()),"jira",taskId,action,mapper.writeValueAsString(details),Tenant.present()?Tenant.id():null);
  }catch(Exception ignored){/* an audit gap must not undo a successful send */}
 }
 private static String cut(String text){return text==null?"":text.length()>900?text.substring(0,900):text;}
 private static String message(RuntimeException failure){
  String text=failure.getMessage();
  return text==null||text.isBlank()?"Bilinmeyen hata":cut(text);
 }
 private String now(){return clock.instant().toString();}
}
