package com.sprintboard;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Durable, idempotent receipt reaction; unrelated to admin approval or task completion. */
@Service
public class SlackReceiptService {
 private static final String WARNING="Slack alındı tiki eklenemedi. Botun kanal üyeliğini, bağlantıyı ve reactions:write iznini kontrol edin; izin ekledikten sonra Reinstall to Workspace yapın. Onay kaydı korunuyor; yeniden denenecek.";
 private final JdbcTemplate db;private final SlackConfigStore configs;private final SlackTransport transport;private final TeamService teams;
 private final ScheduledExecutorService worker=Executors.newSingleThreadScheduledExecutor(r->{var t=new Thread(r,"slack-receipts");t.setDaemon(true);return t;});
 /** Each team has its own bot token and workspace, so the verification/backoff state is kept per team. */
 private static final class State{int version=-1;String verifiedTeam="";long nextAttempt;}
 private final Map<Integer,State> states=new ConcurrentHashMap<>();
 public SlackReceiptService(JdbcTemplate db,SlackConfigStore configs,SlackTransport transport,boolean enabled){this(db,configs,transport,null,enabled);}
 @org.springframework.beans.factory.annotation.Autowired
 public SlackReceiptService(JdbcTemplate db,SlackConfigStore configs,SlackTransport transport,TeamService teams,
   @org.springframework.beans.factory.annotation.Value("${sprintboard.slack.worker-enabled:true}") boolean enabled){
  this.db=db;this.configs=configs;this.transport=transport;this.teams=teams;
  if(enabled)worker.scheduleWithFixedDelay(this::tickAll,5,5,TimeUnit.SECONDS);
 }
 // Called in the inbox transaction, only for newly persisted, valid messages.
 static void enqueue(JdbcTemplate db,String team,String channel,String ts){
  db.update("INSERT INTO slack_receipt_reaction(source_key,team_id,channel_id,message_ts,created_at,tenant_id) VALUES(?,?,?,?,?,?)",team+":"+channel+":"+ts,team,channel,ts,Instant.now().toString(),Tenant.id());
 }
 public Map<String,Object> status(){
  var c=configs.load("","");String filter=" WHERE tenant_id=? AND team_id=? AND channel_id IN (?,?,?) AND state='PENDING'";
  int pending=db.queryForObject("SELECT COUNT(*) FROM slack_receipt_reaction"+filter,Integer.class,Tenant.id(),c.team(),c.channel(),c.overtimeChannel(),c.backlogChannel());
  int failed=db.queryForObject("SELECT COUNT(*) FROM slack_receipt_reaction"+filter+" AND LENGTH(last_error)>0",Integer.class,Tenant.id(),c.team(),c.channel(),c.overtimeChannel(),c.backlogChannel());
  return Map.of("receiptPending",pending,"receiptError",failed>0?WARNING:"");
 }
 private State state(){return states.computeIfAbsent(Tenant.id(),k->new State());}
 void tickAll(){SlackConfigStore.eachTeam(teams,team->safeTick());}
 void safeTick(){try{tick();}catch(Exception ignored){state().nextAttempt=System.currentTimeMillis()+60000;}}
 synchronized void tick(){
  var s=state();
  var c=configs.load("","");if(!c.enabled()||c.bot().isBlank())return;
  boolean changed=c.version()!=s.version;
  if(changed){s.version=c.version();s.verifiedTeam="";s.nextAttempt=0;}
  long now=System.currentTimeMillis();if(now<s.nextAttempt)return;
  var rows=db.queryForList("SELECT * FROM slack_receipt_reaction WHERE tenant_id=? AND state='PENDING' AND team_id=? AND channel_id IN (?,?,?) AND (next_attempt<=? OR ?='Y') ORDER BY next_attempt,created_at,source_key FETCH FIRST 1 ROWS ONLY",Tenant.id(),c.team(),c.channel(),c.overtimeChannel(),c.backlogChannel(),now,changed?"Y":"N");
  if(rows.isEmpty())return;
  var row=rows.getFirst();String key=row.get("SOURCE_KEY").toString();
  try{
   String token=configs.decrypt(c.bot());
   if(!c.team().equals(s.verifiedTeam)){
    var auth=transport.call("auth.test",token,Map.of());
    if(!c.team().equals(auth.path("team_id").asText())||auth.path("bot_id").asText().isBlank())throw new IllegalStateException("Workspace mismatch");
    s.verifiedTeam=c.team();
   }
   var latest=configs.load("","");if(latest.version()!=c.version()||!latest.enabled())return;
   transport.call("reactions.add",token,Map.of("channel",row.get("CHANNEL_ID").toString(),"timestamp",row.get("MESSAGE_TS").toString(),"name","white_check_mark"));
   db.update("UPDATE slack_receipt_reaction SET state='SENT',sent_at=?,attempts=attempts+1,last_error='' WHERE source_key=? AND tenant_id=?",Instant.now().toString(),key,Tenant.id());
  }catch(Exception ignored){
   // Never echo token-bearing exception text; retries are safe even if Slack accepted a timed-out call.
   s.nextAttempt=now+60000;
   db.update("UPDATE slack_receipt_reaction SET attempts=attempts+1,next_attempt=?,last_error=? WHERE source_key=? AND tenant_id=?",now+300000,WARNING,key,Tenant.id());
  }
 }
 @jakarta.annotation.PreDestroy public void close(){worker.shutdownNow();}
}
