package com.sprintboard;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class SlackConfigStore {
 private final JdbcTemplate db;private final SlackSecretVault vault;
 public SlackConfigStore(JdbcTemplate db,SlackSecretVault vault){this.db=db;this.vault=vault;}
 public record Config(String team,String channel,String template,String bot,String app,boolean enabled,int version,String overtimeChannel,String backlogChannel,String backlogTemplate){
  public Config(String team,String channel,String template,String bot,String app,boolean enabled,int version){this(team,channel,template,bot,app,enabled,version,"");}
  public Config(String team,String channel,String template,String bot,String app,boolean enabled,int version,String overtimeChannel){this(team,channel,template,bot,app,enabled,version,overtimeChannel,"",SlackBacklogParser.DEFAULT_TEMPLATE);}
 }
 /** The current team's settings; a team that never saved Slack settings gets the defaults. */
 public Config load(String team,String channel){var rows=db.query("SELECT * FROM slack_config WHERE id=?",(r,n)->new Config(r.getString("team_id"),r.getString("channel_id"),r.getString("template"),r.getString("bot_secret"),r.getString("app_secret"),r.getBoolean("enabled"),r.getInt("version"),r.getString("overtime_channel_id"),r.getString("backlog_channel_id"),r.getString("backlog_template").isBlank()?SlackBacklogParser.DEFAULT_TEMPLATE:r.getString("backlog_template")),Tenant.id());return rows.isEmpty()?new Config(team,channel,SlackDefectParser.DEFAULT_TEMPLATE,"","",false,0):rows.getFirst();}
 public String decrypt(String value){return vault.decrypt(value);}
 @Transactional public int save(Config c,String bot,String app){
  String b=vault.encrypt(bot),a=vault.encrypt(app);
  unshared(c);
  if(c.version()==0){try{db.update("INSERT INTO slack_config(id,team_id,channel_id,template,bot_secret,app_secret,enabled,version,overtime_channel_id,backlog_channel_id,backlog_template) VALUES(?,?,?,?,?,?,?,1,?,?,?)",Tenant.id(),c.team(),c.channel(),c.template(),b,a,c.enabled(),c.overtimeChannel(),c.backlogChannel(),c.backlogTemplate());}catch(org.springframework.dao.DuplicateKeyException e){throw new IllegalArgumentException("Slack ayarları değişti; sayfayı yenileyin.");}return 1;}
  if(db.update("UPDATE slack_config SET team_id=?,channel_id=?,template=?,bot_secret=?,app_secret=?,enabled=?,overtime_channel_id=?,backlog_channel_id=?,backlog_template=?,version=version+1 WHERE id=? AND version=?",c.team(),c.channel(),c.template(),b,a,c.enabled(),c.overtimeChannel(),c.backlogChannel(),c.backlogTemplate(),Tenant.id(),c.version())!=1)throw new IllegalArgumentException("Slack ayarları değişti; sayfayı yenileyin.");return c.version()+1;
 }
 /**
  * A Slack channel feeds exactly one team. Message keys, receipt reactions and history checkpoints are unique
  * per Slack workspace/channel (not per team), so two teams listening to one channel would silently split or
  * lose messages. This deliberately reads other teams' settings, but only to answer yes/no.
  */
 private void unshared(Config c){
  var channels=java.util.stream.Stream.of(c.channel(),c.overtimeChannel(),c.backlogChannel()).filter(s->s!=null&&!s.isBlank()).distinct().toList();
  if(c.team()==null||c.team().isBlank()||channels.isEmpty())return;
  String marks=String.join(",",Collections.nCopies(channels.size(),"?"));
  var args=new ArrayList<Object>(List.of(Tenant.id(),c.team()));for(int i=0;i<3;i++)args.addAll(channels);
  if(db.queryForObject("SELECT COUNT(*) FROM slack_config WHERE id<>? AND team_id=? AND (channel_id IN ("+marks+") OR overtime_channel_id IN ("+marks+") OR backlog_channel_id IN ("+marks+"))",Integer.class,args.toArray())>0)
   throw new IllegalArgumentException("Bu Slack kanalı başka bir ekipte kullanılıyor; bir kanal yalnız bir ekibe bağlanabilir.");
 }
 public void enabled(boolean enabled){db.update("UPDATE slack_config SET enabled=? WHERE id=?",enabled,Tenant.id());}
 /** A passive defect channel keeps its configuration but its messages are not taken in. */
 public boolean defectEnabled(){var rows=db.queryForList("SELECT defect_enabled FROM slack_config WHERE id=?",Boolean.class,Tenant.id());return rows.isEmpty()||!Boolean.FALSE.equals(rows.getFirst());}
 public void restartHistory(String scope,String ts){checkpoint(scope,ts);}
 /**
  * scope_key is still the table's primary key on its own. A row held by another team can only be left over from a
  * team that used this channel before (see {@link #unshared}), so the current owner takes it over.
  */
 void checkpoint(String scope,String ts){
  int team=Tenant.id();
  if(db.update("UPDATE slack_history_checkpoint SET completed_until=? WHERE tenant_id=? AND scope_key=?",ts,team,scope)>0)return;
  try{db.update("INSERT INTO slack_history_checkpoint(tenant_id,scope_key,completed_until) VALUES(?,?,?)",team,scope,ts);}
  catch(org.springframework.dao.DuplicateKeyException e){db.update("UPDATE slack_history_checkpoint SET tenant_id=?,completed_until=? WHERE scope_key=?",team,ts,scope);}
 }
 public void defectEnabled(boolean enabled){if(db.update("UPDATE slack_config SET defect_enabled=? WHERE id=?",enabled,Tenant.id())!=1)throw new IllegalArgumentException("Önce Slack ayarlarını kaydedin.");}
 public void forget(){db.update("UPDATE slack_config SET bot_secret='',app_secret='',enabled=false,version=version+1 WHERE id=?",Tenant.id());}

 /** Teams the Slack workers serve. Tests build the services without TeamService; they act for the test's team. */
 static List<Integer> activeTeams(TeamService teams){return teams!=null?teams.activeIds():Tenant.present()?List.of(Tenant.id()):List.of();}
 /** Runs background work once per active team inside that team's context; one team's failure never stops the others. */
 static void eachTeam(TeamService teams,java.util.function.IntConsumer work){
  for(int team:activeTeams(teams)){
   try{Tenant.run(team,()->work.accept(team));}
   catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(SlackConfigStore.class).warn("Slack background work failed for team {}",team,e);}
  }
 }
}
