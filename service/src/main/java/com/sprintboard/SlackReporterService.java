package com.sprintboard;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/** Resolves only known defect senders, outside the Socket Mode ACK and approval transactions. */
@Service
public class SlackReporterService {
 private final JdbcTemplate db;private final SlackConfigStore configs;private final SlackTransport transport;private final TransactionTemplate transaction;private final TeamService teams;
 private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(r->{var t=new Thread(r,"slack-reporter");t.setDaemon(true);return t;});
 /** Each team resolves names with its own bot token, so the backoff and error state is kept per team. */
 private static final class State{final Map<String,Long> unavailable=new HashMap<>();volatile String error="";volatile long nextAttempt;int version=-1;String verifiedTeam="";}
 private final Map<Integer,State> states=new ConcurrentHashMap<>();
 public SlackReporterService(JdbcTemplate db,SlackConfigStore configs,SlackTransport transport,PlatformTransactionManager manager,boolean enabled){this(db,configs,transport,manager,null,enabled);}
 @org.springframework.beans.factory.annotation.Autowired
 public SlackReporterService(JdbcTemplate db,SlackConfigStore configs,SlackTransport transport,PlatformTransactionManager manager,TeamService teams,@org.springframework.beans.factory.annotation.Value("${sprintboard.slack.resolve-names:true}") boolean enabled){
  this.db=db;this.configs=configs;this.transport=transport;this.transaction=new TransactionTemplate(manager);this.teams=teams;
  if(enabled)worker.scheduleWithFixedDelay(this::tickAll,20,10,TimeUnit.SECONDS);
 }
 private State state(){return states.computeIfAbsent(Tenant.id(),k->new State());}
 public Map<String,Object> status(){return Map.of("reporterError",state().error);}
 public void retry(){int team=Tenant.id();worker.execute(()->Tenant.run(team,()->{var s=state();s.unavailable.clear();s.nextAttempt=0;safeTick();}));}
 void tickAll(){SlackConfigStore.eachTeam(teams,team->safeTick());}
 void safeTick(){try{tick();}catch(Exception ignored){var s=state();s.error="Slack kişi adları alınamadı. Bağlantı ve users:read iznini kontrol edin.";s.nextAttempt=System.currentTimeMillis()+300000;}}
 void tick(){
  var s=state();int tenant=Tenant.id();
  var c=configs.load("","");if(c.bot().isBlank()||!c.enabled())return;
  if(c.version()!=s.version){s.version=c.version();s.verifiedTeam="";s.nextAttempt=0;s.unavailable.clear();s.error="";}
  if(System.currentTimeMillis()<s.nextAttempt)return;
  // defect_detail has no team column; it belongs to the team of its backlog item.
  var users=db.queryForList("SELECT user_id FROM slack_inbox WHERE tenant_id=? AND team_id=? AND reporter_name IS NULL UNION SELECT d.reporter_id FROM defect_detail d JOIN backlog_item b ON b.id=d.backlog_id WHERE b.tenant_id=? AND d.reporter_team_id=? AND d.reporter_name IS NULL AND d.reporter_id IS NOT NULL UNION SELECT user_id FROM slack_overtime_inbox WHERE tenant_id=? AND team_id=? AND reporter_name IS NULL UNION SELECT user_id FROM slack_backlog_inbox WHERE tenant_id=? AND team_id=? AND reporter_name IS NULL ORDER BY 1 FETCH FIRST 1000 ROWS ONLY",String.class,tenant,c.team(),tenant,c.team(),tenant,c.team(),tenant,c.team());
  if(users.isEmpty()){s.error="";return;}var candidates=users.stream().filter(u->s.unavailable.getOrDefault(u,0L)<=System.currentTimeMillis()).toList();if(candidates.isEmpty())return;String user=candidates.getFirst();
  var cached=db.queryForList("SELECT reporter_name FROM slack_inbox WHERE tenant_id=? AND team_id=? AND user_id=? AND reporter_name IS NOT NULL UNION SELECT d.reporter_name FROM defect_detail d JOIN backlog_item b ON b.id=d.backlog_id WHERE b.tenant_id=? AND d.reporter_team_id=? AND d.reporter_id=? AND d.reporter_name IS NOT NULL UNION SELECT reporter_name FROM slack_overtime_inbox WHERE tenant_id=? AND team_id=? AND user_id=? AND reporter_name IS NOT NULL UNION SELECT reporter_name FROM slack_backlog_inbox WHERE tenant_id=? AND team_id=? AND user_id=? AND reporter_name IS NOT NULL FETCH FIRST 1 ROWS ONLY",String.class,tenant,c.team(),user,tenant,c.team(),user,tenant,c.team(),user,tenant,c.team(),user);
  String name;
  if(!cached.isEmpty())name=cached.getFirst();
  else {
   String token=configs.decrypt(c.bot());
   if(!c.team().equals(s.verifiedTeam)){
    if(!c.team().equals(transport.call("auth.test",token,Map.of()).path("team_id").asText()))throw new IllegalStateException("Workspace mismatch");
    s.verifiedTeam=c.team();
   }
   var result=transport.call("users.info",token,Map.of("user",user));var person=result.path("user");
   if(!user.equals(person.path("id").asText()))throw new IllegalStateException("User mismatch");
   name=fullName(person);
   if(name.isBlank()){s.error="Slack profilinde ad soyad bulunamadı; profilin tam ad alanını doldurun.";s.unavailable.put(user,System.currentTimeMillis()+300000);return;}
  }
  var latest=configs.load("","");if(latest.version()!=c.version()||!latest.enabled())return;
  String resolved=name;
  transaction.executeWithoutResult(t->{
   db.update("UPDATE slack_inbox SET reporter_name=? WHERE tenant_id=? AND team_id=? AND user_id=? AND reporter_name IS NULL",resolved,tenant,c.team(),user);
   db.update("UPDATE slack_overtime_inbox SET reporter_name=? WHERE tenant_id=? AND team_id=? AND user_id=? AND reporter_name IS NULL",resolved,tenant,c.team(),user);
   db.update("UPDATE slack_backlog_inbox SET reporter_name=? WHERE tenant_id=? AND team_id=? AND user_id=? AND reporter_name IS NULL",resolved,tenant,c.team(),user);
   db.update("UPDATE defect_detail SET reporter_name=? WHERE reporter_team_id=? AND reporter_id=? AND reporter_name IS NULL AND backlog_id IN (SELECT id FROM backlog_item WHERE tenant_id=?)",resolved,c.team(),user,tenant);
  });s.error="";
 }
 static String fullName(JsonNode user){
  String name=user.path("profile").path("real_name").asText("").strip();
  if(name.isBlank())name=user.path("real_name").asText("").strip();
  if(name.isBlank())name=(user.path("profile").path("first_name").asText("")+" "+user.path("profile").path("last_name").asText("")).strip();
  name=name.replaceAll("[\\p{Cntrl}\\p{Cf}]","").strip();return name.length()>300?name.substring(0,300):name;
 }
 @jakarta.annotation.PreDestroy public void close(){worker.shutdownNow();}
}
