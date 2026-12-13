package com.sprintboard;

import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class JiraConfigStore {
 /** Verified live against TDEF; kept editable because other squads may use another component. */
 public static final String DEFAULT_DEFECT_JQL="project = TDEF AND component = \"Vibe-Fix\" AND status = Open ORDER BY created DESC";
 /** Production defects are raised in DEF; same component and status rule as the test defects. */
 public static final String DEFAULT_PROD_DEFECT_JQL="project = DEF AND component = \"Vibe-Fix\" AND status = Open ORDER BY created DESC";
 /**
  * Field ids and option ids confirmed by creating VBCRF-776 on the live server.
  * sizePoints follows the team's agreed scale: X-Small 1, Small 3, Medium 5, Large 8, X-Large 13.
  * businessValueBySize carries the same option id for every size until the real Jira option ids
  * for 20/40/60/80/100 are entered from the Jira settings screen.
  */
 public static final String DEFAULT_FIELDS="""
 {"sizePoints":{"X-SMALL":1,"SMALL":3,"MEDIUM":5,"LARGE":8,"X-LARGE":13},
  "bauPoints":{"bau-meeting":8,"bau-support":8,"bau-training":8,"bau-leave":1},
  "pbiTypeByCategory":{"DEV":"30023","DESIGN":"30023","ANALYZE":"30023","TEST":"30023","DEFECT":"30025","BAU":"30024","OTHER":"30023"},
  "businessValueBySize":{"X-SMALL":"30013","SMALL":"30013","MEDIUM":"30013","LARGE":"30013","X-LARGE":"30013","UNSET":"30013"},
  "priorityByRoadmapPriority":{"CRITICAL":"2","HIGH":"10000","NORMAL":"3","LOW":"4","UNSET":"3"},
  "epicIssueTypeId":"238","epicNameFieldId":"customfield_12874",
  "epicExtraFields":{"customfield_30186":{"id":"33344"}},
  "tcTaskFieldId":"customfield_10356","defaultTcTaskId":"",
  "defectProjectKey":"TDEF,DEF","defectLinkType":"Relates",
  "subtaskTypeByCategory":{"ANALYZE":"","DESIGN":"","DEV":"","TEST":"","DEFECT":"","BAU":"","OTHER":""},
  "bauSubtaskUsername":"",
  "subtaskExtraFields":{},
  "kpiIssueKey":"RRCA-11438","checklistOptionId":"39621","fallbackEpicKey":""}""";

 private final JdbcTemplate db; private final JiraSecretVault vault;
 public JiraConfigStore(JdbcTemplate db,JiraSecretVault vault){this.db=db;this.vault=vault;}

 /** patConfigured replaces the token itself; the secret never travels back to the browser. */
 public record Config(String baseUrl,String projectKey,String boardId,String defectJql,String fieldDefaults,boolean enabled,int version,boolean patConfigured,boolean defectImportEnabled,String defectAssignee,String prodDefectJql){
  public Config(String baseUrl,String projectKey,String boardId,String defectJql,String fieldDefaults,boolean enabled,int version,boolean patConfigured){this(baseUrl,projectKey,boardId,defectJql,fieldDefaults,enabled,version,patConfigured,false,"",DEFAULT_PROD_DEFECT_JQL);}
 }

 public Config load(){return RequestMemo.get("jira:cfg:"+Tenant.id(),this::read);}
 private Config read(){
  var rows=db.query("SELECT * FROM jira_config WHERE id=?",(r,n)->new Config(trimUrl(r.getString("base_url")),r.getString("project_key"),r.getString("board_id"),r.getString("defect_jql"),r.getString("field_defaults"),r.getBoolean("enabled"),r.getInt("version"),!Objects.toString(r.getString("pat_secret"),"").isBlank(),r.getBoolean("defect_import_enabled"),Objects.toString(r.getString("defect_assignee"),""),Objects.toString(r.getString("prod_defect_jql"),"")),Tenant.id());
  return rows.isEmpty()?new Config("","","",DEFAULT_DEFECT_JQL,DEFAULT_FIELDS,false,0,false):rows.getFirst();
 }

 /** Every caller appends its own path, so a trailing slash would produce a double slash. */
 static String trimUrl(String value){
  String trimmed=value==null?"":value.trim();
  while(trimmed.endsWith("/"))trimmed=trimmed.substring(0,trimmed.length()-1);
  return trimmed;
 }

 public String token(){
  var rows=db.query("SELECT pat_secret FROM jira_config WHERE id=?",(r,n)->r.getString("pat_secret"),Tenant.id());
  if(rows.isEmpty()||rows.getFirst().isBlank())throw new IllegalArgumentException("Jira kişisel erişim tokenı girilmemiş.");
  return vault.decrypt(rows.getFirst());
 }

 @Transactional public int save(Config c,String pat){
  String baseUrl=trimUrl(c.baseUrl()),project=c.projectKey().trim().toUpperCase(Locale.ROOT),jql=c.defectJql().trim(),prodJql=c.prodDefectJql()==null?"":c.prodDefectJql().trim(),assignee=c.defectAssignee().trim();
  if(!baseUrl.isEmpty()&&!baseUrl.startsWith("https://"))throw new IllegalArgumentException("Jira adresi https:// ile başlamalı.");
  if(!project.isEmpty()&&!project.matches("[A-Z][A-Z0-9_]{1,20}"))throw new IllegalArgumentException("Jira proje anahtarı geçersiz. Örn. VBCRF");
  if(c.enabled()&&(baseUrl.isEmpty()||project.isEmpty()))throw new IllegalArgumentException("Entegrasyonu açmadan önce Jira adresi ve proje anahtarı girilmeli.");
  if(jql.isEmpty())jql=DEFAULT_DEFECT_JQL;
  if(prodJql.isEmpty())prodJql=DEFAULT_PROD_DEFECT_JQL;
  if(assignee.length()>100||assignee.contains("\""))throw new IllegalArgumentException("Jira kullanıcı adı en fazla 100 karakter olmalı ve tırnak içermemeli.");
  if(c.defectImportEnabled()&&assignee.isEmpty())throw new IllegalArgumentException("Defect çekmeyi açmadan önce defect'lerin atandığı Jira kullanıcısını girin.");
  String fields=c.fieldDefaults()==null||c.fieldDefaults().isBlank()?DEFAULT_FIELDS:c.fieldDefaults();
  if(c.version()==0){
   if(c.enabled()&&pat.isBlank())throw new IllegalArgumentException("Entegrasyonu açmadan önce bir token girilmeli.");
   try{db.update("INSERT INTO jira_config(id,base_url,project_key,board_id,pat_secret,defect_jql,field_defaults,enabled,version,defect_import_enabled,defect_assignee,prod_defect_jql) VALUES(?,?,?,?,?,?,?,?,1,?,?,?)",Tenant.id(),baseUrl,project,c.boardId().trim(),vault.encrypt(pat),jql,fields,c.enabled(),c.defectImportEnabled(),assignee,prodJql);}
   catch(org.springframework.dao.DuplicateKeyException e){throw new IllegalArgumentException("Jira ayarları değişti; sayfayı yenileyin.");}
   return 1;
  }
  // An empty token means "leave it as it is"; the form never receives the stored value back.
  int updated=pat.isBlank()
   ?db.update("UPDATE jira_config SET base_url=?,project_key=?,board_id=?,defect_jql=?,field_defaults=?,enabled=?,defect_import_enabled=?,defect_assignee=?,prod_defect_jql=?,version=version+1 WHERE id=? AND version=?",baseUrl,project,c.boardId().trim(),jql,fields,c.enabled(),c.defectImportEnabled(),assignee,prodJql,Tenant.id(),c.version())
   :db.update("UPDATE jira_config SET base_url=?,project_key=?,board_id=?,pat_secret=?,defect_jql=?,field_defaults=?,enabled=?,defect_import_enabled=?,defect_assignee=?,prod_defect_jql=?,version=version+1 WHERE id=? AND version=?",baseUrl,project,c.boardId().trim(),vault.encrypt(pat),jql,fields,c.enabled(),c.defectImportEnabled(),assignee,prodJql,Tenant.id(),c.version());
  if(updated!=1)throw new IllegalArgumentException("Jira ayarları değişti; sayfayı yenileyin.");
  if(c.enabled()&&pat.isBlank()&&!load().patConfigured())throw new IllegalArgumentException("Entegrasyonu açmadan önce bir token girilmeli.");
  return c.version()+1;
 }

 /** The on/off switch is flipped from the defect queue, so it must not need the whole settings form. */
 public void defectImport(boolean enabled){
  var c=load();
  if(enabled&&(!c.enabled()||!c.patConfigured()))throw new IllegalArgumentException("Önce Jira entegrasyonunu tokenla açın.");
  if(enabled&&c.defectAssignee().isBlank())throw new IllegalArgumentException("Önce Jira ayarlarında defect'lerin atandığı kullanıcıyı girin.");
  db.update("UPDATE jira_config SET defect_import_enabled=?,version=version+1 WHERE id=?",enabled,Tenant.id());
 }

 public void forget(){db.update("UPDATE jira_config SET pat_secret='',enabled=false,version=version+1 WHERE id=?",Tenant.id());}
}
