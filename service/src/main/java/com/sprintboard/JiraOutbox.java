package com.sprintboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Write side of flow A. Sprint work only claims a row here; the HTTP call happens later in the
 * worker, so a slow or unreachable Jira can never hold up the transaction that plans a sprint.
 *
 * Nothing is queued while the integration is off, otherwise switching it on months later would
 * flood Jira with the entire backlog history.
 */
@Component
public class JiraOutbox {
 private final JdbcTemplate db; private final JiraConfigStore configs; private final Clock clock; private final ObjectMapper mapper;
 public JiraOutbox(JdbcTemplate db,JiraConfigStore configs,Clock clock,ObjectMapper mapper){this.db=db;this.configs=configs;this.clock=clock;this.mapper=mapper;}

 /**
  * A defect answered out of the sprint's Defect Support reserve is support work: the team tracks it
  * on the TDEF record it came from, so a PBI would duplicate the same defect in two backlogs.
  */
 static boolean supportScoped(JdbcTemplate db,String backlogId){
  if(backlogId==null||backlogId.isBlank())return false;
  return db.queryForObject("""
    SELECT COUNT(*) FROM defect_reserve_link l JOIN sprint_task t ON t.id=l.task_id
    WHERE t.backlog_id=? AND t.task_category='DEFECT'""",Integer.class,backlogId)>0;
 }

 /** The TDEF records a title points at, so a support-scoped defect can be linked instead of a PBI. */
 public void enrichDefectKeys(List<Map<String,Object>> rows,String titleKey){
  String project=new JiraFieldDefaults(mapper,configs.load().fieldDefaults()).text("defectProjectKey","TDEF");
  for(var row:rows)row.put("defectKeys",JiraPbiService.defectKeys(Objects.toString(row.get(titleKey),""),project));
 }

 public void enqueueBacklog(String backlogId){
  if(backlogId==null||backlogId.isBlank())return;
  if(!configs.load().enabled())return;
  claim(backlogId);
 }

 /** Base address for links to Jira, empty while the integration is off so no dead link is shown. */
 public String browseBase(){
  var config=configs.load();
  if(!config.enabled())return "";
  String base=config.baseUrl().trim();
  while(base.endsWith("/"))base=base.substring(0,base.length()-1);
  return base;
 }

 /**
  * Catches everything that was planned into the sprint before the integration existed, and any
  * item whose queue row was dropped. Rows that already exist are skipped, so starting a sprint
  * never opens a second issue for work that already reached Jira.
  */
 public void enqueueSprint(String sprintId){
  if(sprintId==null||sprintId.isBlank())return;
  if(!configs.load().enabled())return;
  for(String backlogId:db.queryForList("SELECT t.backlog_id FROM sprint_task t JOIN sprint s ON s.id=t.sprint_id AND s.tenant_id=? WHERE t.sprint_id=? AND t.backlog_id IS NOT NULL",String.class,Tenant.id(),sprintId))claim(backlogId);
 }

 /** Returns false when a row already exists, which is how a re-add to another sprint stays silent. */
 boolean claim(String backlogId){
  if(supportScoped(db,backlogId))return false;
  String now=clock.instant().toString();
  try{
   return db.update("INSERT INTO jira_issue_link(id,local_kind,local_id,state,created_at,updated_at,next_attempt_at) VALUES(?,'backlog',?,'PENDING',?,?,?)",
     "jiralink-"+UUID.randomUUID(),backlogId,now,now,now)==1;
  }catch(org.springframework.dao.DuplicateKeyException alreadyQueued){return false;}
 }

 /**
  * The reserve link can be made or undone after the work entered the sprint, so the queue follows
  * it. A PBI Jira already created stays: other people may have commented on it and it cannot be
  * unsent, so only an attempt that has not reached Jira yet is withdrawn.
  */
 public void reserveScopeChanged(String taskId){
  var rows=db.queryForList("SELECT t.backlog_id FROM sprint_task t JOIN sprint s ON s.id=t.sprint_id AND s.tenant_id=? WHERE t.id=?",String.class,Tenant.id(),taskId);
  if(rows.isEmpty())return;
  String backlogId=rows.getFirst();
  if(backlogId==null||backlogId.isBlank())return;
  if(supportScoped(db,backlogId)){db.update("DELETE FROM jira_issue_link WHERE local_kind='backlog' AND local_id=? AND state<>'SENT'",backlogId);return;}
  enqueueBacklog(backlogId);
 }

 /** Lets an operator push a blocked or failed item again once the cause is fixed. */
 public void retry(String backlogId){
  if(db.queryForObject("SELECT COUNT(*) FROM backlog_item WHERE id=? AND tenant_id=?",Integer.class,backlogId,Tenant.id())==0)throw new IllegalArgumentException("Backlog kaydı bulunamadı.");
  if(supportScoped(db,backlogId))throw new IllegalArgumentException("Bu defect Defect Support kapsamında çözülüyor; PBI açılmaz. TDEF kaydı üzerinden takip edin.");
  var rows=db.queryForList("SELECT id,state FROM jira_issue_link WHERE local_kind='backlog' AND local_id=?",backlogId);
  if(rows.isEmpty()){
   if(!configs.load().enabled())throw new IllegalArgumentException("Jira entegrasyonu kapalı. Ayarlardan etkinleştirin.");
   claim(backlogId);
   return;
  }
  String state=String.valueOf(rows.getFirst().get("state"));
  if("SENT".equals(state))throw new IllegalArgumentException("Bu iş için zaten Jira kaydı var.");
  if("PENDING".equals(state))throw new IllegalArgumentException("Bu iş zaten gönderim sırasında.");
  String now=clock.instant().toString();
  db.update("UPDATE jira_issue_link SET state='PENDING',last_error='',next_attempt_at=?,updated_at=? WHERE id=?",now,now,rows.getFirst().get("id"));
 }

 /**
  * Dropping a local item must not delete the Jira issue: other people may already have commented
  * on it. The link row goes so nothing dangles, and the audit trail keeps the key visible.
  */
 public void forgetBacklog(String backlogId){
  db.update("DELETE FROM jira_sprint_issue WHERE backlog_id=?",backlogId);
  db.update("DELETE FROM jira_issue_link WHERE local_kind='backlog' AND local_id=?",backlogId);
 }
}
