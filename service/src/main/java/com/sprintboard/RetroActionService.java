package com.sprintboard;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The team's retro board: shared notes plus follow-up actions, independent of any sprint.
 * Actions created before the board became global keep the sprint they came from as history.
 */
@Service
public class RetroActionService {
 private final JdbcTemplate jdbc;
 private final WorkspaceService workspace;
 public RetroActionService(JdbcTemplate jdbc,WorkspaceService workspace){this.jdbc=jdbc;this.workspace=workspace;}

 /** Until the board is first saved, the old per-sprint notes are shown merged, newest sprint first, so nothing is lost. */
 public Map<String,Object> notes(){
   var saved=jdbc.query("SELECT worked_well,improve,actions,updated_at FROM retro_board WHERE id=?",(rs,i)->{
     Map<String,Object> row=new LinkedHashMap<>();
     row.put("workedWell",Objects.toString(rs.getString("worked_well"),""));row.put("improve",Objects.toString(rs.getString("improve"),""));
     row.put("actions",Objects.toString(rs.getString("actions"),""));row.put("updatedAt",rs.getString("updated_at"));row.put("merged",false);return row;
   },Tenant.id());
   if(!saved.isEmpty())return saved.getFirst();
   var parts=new LinkedHashMap<String,StringBuilder>();for(String field:List.of("workedWell","improve","actions"))parts.put(field,new StringBuilder());
   jdbc.query("SELECT s.name,r.worked_well,r.improve,r.actions FROM sprint_retro r JOIN sprint s ON s.id=r.sprint_id WHERE s.tenant_id=? ORDER BY s.\"NUMBER\" DESC,s.id",rs->{
     String name=rs.getString("name");
     append(parts.get("workedWell"),name,rs.getString("worked_well"));append(parts.get("improve"),name,rs.getString("improve"));append(parts.get("actions"),name,rs.getString("actions"));
   },Tenant.id());
   Map<String,Object> row=new LinkedHashMap<>();
   parts.forEach((field,text)->row.put(field,text.toString()));row.put("updatedAt",null);
   row.put("merged",parts.values().stream().anyMatch(text->!text.isEmpty()));return row;
 }
 private static void append(StringBuilder target,String sprint,String text){
   if(text==null||text.isBlank())return;
   if(!target.isEmpty())target.append("\n\n");
   target.append("— ").append(sprint).append(" —\n").append(text.strip());
 }
 @Transactional public Map<String,Object> saveNotes(Map<String,Object> input){
   String well=text(input,"workedWell"),improve=text(input,"improve"),actions=text(input,"actions");
   for(String value:List.of(well,improve,actions))if(value.length()>100_000)throw new IllegalArgumentException("Retro notu en fazla 100.000 karakter olabilir.");
   Sql.upsert(jdbc,"retro_board","id","worked_well,improve,actions,updated_at",Tenant.id(),well,improve,actions,Timestamp.from(Instant.now()));
   jdbc.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json,tenant_id) VALUES(CURRENT_TIMESTAMP,'retro','board','retro-saved','{}',?)",Tenant.id());
   return notes();
 }

 public List<Map<String,Object>> list(){
   return jdbc.query("""
     SELECT a.*,s.name sprint_name,m.name owner_name,m.active owner_active,b.title backlog_title,b.state backlog_state,t.sprint_id linked_sprint_id,t.status linked_task_status
     FROM retro_action a LEFT JOIN sprint s ON s.id=a.sprint_id LEFT JOIN member m ON m.id=a.owner_id LEFT JOIN backlog_item b ON b.id=a.backlog_id
     LEFT JOIN sprint_task t ON t.backlog_id=b.id
     WHERE a.tenant_id=?
     ORDER BY CASE WHEN a.status IN ('DONE','CANCELLED') THEN 1 ELSE 0 END,a.due_date NULLS LAST,a.created_at DESC,a.id
     """,(rs,i)->{
       Map<String,Object> row=new LinkedHashMap<>();
       row.put("id",rs.getString("id"));row.put("sprintId",rs.getString("sprint_id"));row.put("sprintName",rs.getString("sprint_name"));
       row.put("title",rs.getString("title"));row.put("description",Objects.toString(rs.getString("description"),""));
       row.put("ownerId",rs.getString("owner_id"));row.put("ownerName",rs.getString("owner_name"));row.put("ownerActive",rs.getBoolean("owner_active"));
       var due=rs.getDate("due_date");row.put("dueDate",due==null?null:due.toLocalDate().toString());row.put("status",rs.getString("status"));row.put("backlogId",rs.getString("backlog_id"));
       row.put("backlogTitle",rs.getString("backlog_title"));row.put("backlogState",rs.getString("backlog_state"));
       row.put("linkedSprintId",rs.getString("linked_sprint_id"));row.put("linkedTaskStatus",rs.getString("linked_task_status"));
       row.put("version",rs.getInt("version"));row.put("createdAt",rs.getString("created_at"));row.put("updatedAt",rs.getString("updated_at"));return row;
     },Tenant.id());
 }
 private String text(Map<String,Object> input,String key){return Objects.toString(input.get(key),"").trim();}
 private Map<String,Object> find(String id){return list().stream().filter(a->id.equals(a.get("id"))).findFirst().orElseThrow();}
 private Map<String,Object> lock(String id){
   var rows=jdbc.queryForList("SELECT * FROM retro_action WHERE id=? AND tenant_id=? FOR UPDATE",id,Tenant.id());return rows.isEmpty()?null:rows.getFirst();
 }
 private void version(Map<String,Object> input,Map<String,Object> row){
   if(!(input.get("version") instanceof Number n)||n.doubleValue()!=((Number)row.get("VERSION")).intValue())
     throw new IllegalArgumentException("Aksiyon başka bir işlemde değişti. Listeyi yenileyip tekrar düzenleyin.");
 }
 private void validate(Map<String,Object> input,Map<String,Object> previous){
   String title=text(input,"title"),description=text(input,"description"),owner=text(input,"ownerId"),backlog=text(input,"backlogId");
   if(title.isBlank()||title.length()>300)throw new IllegalArgumentException("Aksiyon başlığı 1–300 karakter olmalı.");
   if(description.length()>10000)throw new IllegalArgumentException("Aksiyon açıklaması en fazla 10.000 karakter olabilir.");
   if(!Set.of("OPEN","IN_PROGRESS","DONE","CANCELLED").contains(text(input,"status")))throw new IllegalArgumentException("Geçersiz aksiyon durumu.");
   if(!owner.isBlank()){
     var members=jdbc.queryForList("SELECT active FROM member WHERE id=? AND tenant_id=?",owner,Tenant.id());
     if(members.isEmpty())throw new IllegalArgumentException("Sorumlu kişi bulunamadı.");
     if(!Boolean.TRUE.equals(members.getFirst().get("ACTIVE"))&&(previous==null||!owner.equals(previous.get("OWNER_ID"))))
       throw new IllegalArgumentException("Yeni sorumlu olarak etkin bir ekip üyesi seçin.");
   }
   if(!backlog.isBlank()&&jdbc.queryForObject("SELECT COUNT(*) FROM backlog_item WHERE id=? AND tenant_id=?",Integer.class,backlog,Tenant.id())==0)throw new IllegalArgumentException("Bağlanacak backlog işi bulunamadı.");
   String date=text(input,"dueDate");
   if(!date.isBlank())try{LocalDate parsed=LocalDate.parse(date);if(parsed.getYear()<1900||parsed.getYear()>9999)throw new IllegalArgumentException();}catch(Exception e){throw new IllegalArgumentException("Geçerli hedef tarih girin.");}
 }
 /** Bound as a DATE: Oracle refuses a yyyy-MM-dd string under its session date format. */
 private java.sql.Date dueDate(Map<String,Object> input){String value=text(input,"dueDate");return value.isBlank()?null:java.sql.Date.valueOf(LocalDate.parse(value));}
 private Object nullable(Map<String,Object> input,String key){String value=text(input,key);return value.isBlank()?null:value;}
 @Transactional public Map<String,Object> create(Map<String,Object> input){
   validate(input,null);String id="retro-"+UUID.randomUUID();
   jdbc.update("INSERT INTO retro_action(id,sprint_id,title,description,owner_id,due_date,status,backlog_id,created_at,updated_at,tenant_id) VALUES(?,NULL,?,?,?,?,?,?,CURRENT_TIMESTAMP,CURRENT_TIMESTAMP,?)",
     id,text(input,"title"),text(input,"description"),nullable(input,"ownerId"),dueDate(input),text(input,"status"),nullable(input,"backlogId"),Tenant.id());
   audit(id,"retro-action-created");return find(id);
 }
 @Transactional public Map<String,Object> update(String id,Map<String,Object> input){
   var row=lock(id);if(row==null)return null;version(input,row);validate(input,row);
   jdbc.update("UPDATE retro_action SET title=?,description=?,owner_id=?,due_date=?,status=?,backlog_id=?,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",
     text(input,"title"),text(input,"description"),nullable(input,"ownerId"),dueDate(input),text(input,"status"),nullable(input,"backlogId"),id);
   audit(id,"retro-action-updated");return find(id);
 }
 @Transactional public Map<String,Object> createBacklog(String id,Map<String,Object> input){
   var row=lock(id);if(row==null)return null;
   // A double click/retry cannot create two backlog items.
   if(row.get("BACKLOG_ID")!=null)return find(id);
   version(input,row);
   if(Set.of("DONE","CANCELLED").contains(row.get("STATUS")))throw new IllegalArgumentException("Backlog işi oluşturmak için aksiyon açık olmalı.");
   Map<String,Object> task=new HashMap<>(input);task.put("title",row.get("TITLE"));task.put("criteria",Objects.toString(row.get("DESCRIPTION"),""));
   String owner=Objects.toString(row.get("OWNER_ID"),"");
   task.put("ownerId",!owner.isBlank()&&jdbc.queryForObject("SELECT COUNT(*) FROM member WHERE id=? AND active=true AND tenant_id=?",Integer.class,owner,Tenant.id())>0?owner:"");
   Object raw=input.getOrDefault("estimatedHours",0);
   if(!(raw instanceof Number n)||!Double.isFinite(n.doubleValue())||n.doubleValue()<0)throw new IllegalArgumentException("Geçerli, negatif olmayan efor girin.");
   String backlog=workspace.createBacklog(task).get("id").toString();
   jdbc.update("UPDATE retro_action SET backlog_id=?,version=version+1,updated_at=CURRENT_TIMESTAMP WHERE id=?",backlog,id);
   audit(id,"retro-backlog-created");return find(id);
 }
 @Transactional public boolean delete(String id){
   // A backlog item created from the action is real work by now, so it stays.
   if(jdbc.update("DELETE FROM retro_action WHERE id=? AND tenant_id=?",id,Tenant.id())==0)return false;
   audit(id,"retro-action-deleted");return true;
 }
 private void audit(String id,String action){jdbc.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json,tenant_id) VALUES(CURRENT_TIMESTAMP,'retro-action',?,?,'{}',?)",id,action,Tenant.id());}
}
