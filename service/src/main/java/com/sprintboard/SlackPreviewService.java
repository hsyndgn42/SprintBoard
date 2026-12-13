package com.sprintboard;

import com.fasterxml.jackson.databind.*;
import jakarta.annotation.PreDestroy;
import java.net.http.WebSocket;
import java.nio.ByteBuffer;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Receives into a durable approval inbox; receipt reactions run separately, after commit. */
@Service
public class SlackPreviewService {
  private final SlackTransport transport;private final ObjectMapper mapper;
  private final SlackConfigStore configs;private final SlackInboxService inbox;private final SlackOvertimeService overtime;private final SlackBacklogService backlog;private final TeamService teams;
  // Environment fallback of single-team installs; it belongs to the original team only.
  private final String envTeam,envChannel,envBot,envApp;
  private final ScheduledExecutorService executor=Executors.newSingleThreadScheduledExecutor(r->{Thread t=new Thread(r,"slack-preview");t.setDaemon(true);return t;});
  /**
   * One Socket Mode connection per team: each team has its own Slack app, tokens and channels. All fields are
   * guarded by the service monitor; the network calls of a connection attempt run outside it.
   */
  private static final class Link {
    final int tenant;Link(int tenant){this.tenant=tenant;}
    String team,channel,template,overtimeChannel,backlogChannel,backlogTemplate;int version;boolean defectEnabled=true;
    String botToken="",appToken="",state="STOPPED",error="",lastReceived="",connectedAt="",credentialSource;
    boolean desired,connecting;long generation,nextAttempt,lastFrame,lastPing;WebSocket socket;
  }
  private final Map<Integer,Link> links=new HashMap<>();
  private boolean closed;
  @Value("${sprintboard.slack.worker-enabled:true}") private boolean workerEnabled=true;
  public SlackPreviewService(SlackTransport transport,ObjectMapper mapper,String team,String channel,String botToken,String appToken,SlackConfigStore configs,SlackInboxService inbox,SlackOvertimeService overtime,SlackBacklogService backlog){
    this(transport,mapper,team,channel,botToken,appToken,configs,inbox,overtime,backlog,null);
  }
  @org.springframework.beans.factory.annotation.Autowired
  public SlackPreviewService(SlackTransport transport,ObjectMapper mapper,
      @Value("${sprintboard.slack.team-id:}") String team,@Value("${sprintboard.slack.channel-id:}") String channel,
      @Value("${sprintboard.slack.bot-token:}") String botToken,@Value("${sprintboard.slack.app-token:}") String appToken,SlackConfigStore configs,SlackInboxService inbox,SlackOvertimeService overtime,SlackBacklogService backlog,TeamService teams){
    this.transport=transport;this.mapper=mapper;this.configs=configs;this.inbox=inbox;this.overtime=overtime;this.backlog=backlog;this.teams=teams;
    this.envTeam=team;this.envChannel=channel;this.envBot=botToken;this.envApp=appToken;
    // Tests build the service inside their team; the application loads each team on first use.
    if(Tenant.present())link();
    executor.scheduleWithFixedDelay(this::tick,2,5,TimeUnit.SECONDS);
  }
  /** The current team's connection, loaded from its stored settings on first use. */
  private synchronized Link link(){return links.computeIfAbsent(Tenant.id(),this::load);}
  private Link load(int tenant){
    var l=new Link(tenant);boolean original=tenant==Tenant.DEFAULT;String botToken=original?envBot:"",appToken=original?envApp:"";
    var stored=configs.load(original?envTeam:"",original?envChannel:"");l.team=stored.team();l.channel=stored.channel();l.template=stored.template();l.version=stored.version();l.overtimeChannel=stored.overtimeChannel();
    l.backlogChannel=stored.backlogChannel();l.backlogTemplate=stored.backlogTemplate();l.defectEnabled=configs.defectEnabled();
    l.credentialSource=l.version>0?"DATABASE":botToken.isBlank()&&appToken.isBlank()?"NONE":"ENVIRONMENT";
    // A bad stored id used to stop the application; now it only keeps this team offline until its settings are fixed.
    if((!l.team.isBlank()&&!l.team.matches("T[A-Z0-9]{5,30}"))||(!l.channel.isBlank()&&!l.channel.matches("[CG][A-Z0-9]{5,30}"))){l.error="Slack workspace/kanal kimliği geçersiz.";return l;}
    try{l.botToken=l.version>0?configs.decrypt(stored.bot()):botToken;l.appToken=l.version>0?configs.decrypt(stored.app()):appToken;l.desired=stored.enabled()&&!l.botToken.isBlank()&&!l.appToken.isBlank();}catch(IllegalStateException e){l.error=e.getMessage();}
    return l;
  }
  @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
  public void ready(){executor.execute(this::tick);}
  public synchronized Map<String,Object> status(){
    var l=link();
    // Channel configuration is shared by the team's single Socket Mode connection.
    var r=new LinkedHashMap<String,Object>();r.put("mode","ADMIN_APPROVAL");r.put("teamId",l.team);r.put("channelId",l.channel);r.put("defectEnabled",l.defectEnabled);r.put("backlogChannelId",l.backlogChannel);r.put("backlogTemplate",l.backlogTemplate);r.put("overtimeChannelId",l.overtimeChannel);r.put("overtimeTemplate",SlackOvertimeParser.EXAMPLE);r.put("template",l.template);r.put("version",l.version);r.put("state",l.state);r.put("error",l.error);r.put("botTokenConfigured",!l.botToken.isBlank());r.put("appTokenConfigured",!l.appToken.isBlank());r.put("credentialSource",l.credentialSource);r.put("connectedAt",l.connectedAt);r.put("lastReceivedAt",l.lastReceived);return r;
  }
  /** Package-visible for tests: whether the current team's connection is meant to be up. */
  synchronized boolean desired(){return link().desired;}
  public synchronized Map<String,Object> save(Map<String,Object> input){return configure(link(),input,false);}
  private Map<String,Object> configure(Link l,Map<String,Object> input,boolean enable){
    String nextTeam=Objects.toString(input.get("teamId"),l.team).trim(),nextChannel=Objects.toString(input.get("channelId"),l.channel).trim(),nextTemplate=Objects.toString(input.get("template"),l.template);
    if(!nextTeam.matches("T[A-Z0-9]{5,30}")||!nextChannel.matches("[CG][A-Z0-9]{5,30}"))throw new IllegalArgumentException("Workspace T…, kanal C… veya G… kimliği olmalı.");
    String nextOvertime=Objects.toString(input.get("overtimeChannelId"),l.overtimeChannel).trim();
    if(!nextOvertime.isBlank()&&(!nextOvertime.matches("[CG][A-Z0-9]{5,30}")||nextOvertime.equals(nextChannel)))throw new IllegalArgumentException("Mesai kanalı ayrı bir C… veya G… kimliği olmalı.");
    SlackDefectParser.template(nextTemplate);
    String nextBacklog=Objects.toString(input.get("backlogChannelId"),l.backlogChannel).trim(),nextBacklogTemplate=Objects.toString(input.get("backlogTemplate"),l.backlogTemplate);
    if(!nextBacklog.isBlank()&&(!nextBacklog.matches("[CG][A-Z0-9]{5,30}")||nextBacklog.equals(nextChannel)||nextBacklog.equals(nextOvertime)))throw new IllegalArgumentException("Backlog kanalı defect ve mesaiden ayrı bir C… veya G… kimliği olmalı.");
    SlackBacklogParser.template(nextBacklogTemplate);
    if(input.containsKey("version")&&(!(input.get("version") instanceof Number n)||n.intValue()!=l.version))throw new IllegalArgumentException("Ayarlar değişti; sayfayı yenileyin.");
    String bot=token(input,"botToken",l.botToken,"xoxb-"),app=token(input,"appToken",l.appToken,"xapp-");
    if(enable&&(bot.isBlank()||app.isBlank()))throw new IllegalArgumentException("Bot token ve App token gerekli.");
    int saved=configs.save(new SlackConfigStore.Config(nextTeam,nextChannel,nextTemplate,"","",enable,l.version,nextOvertime,nextBacklog,nextBacklogTemplate),bot,app);
    l.backlogChannel=nextBacklog;l.backlogTemplate=nextBacklogTemplate;
    stopInternal(l);l.overtimeChannel=nextOvertime;l.team=nextTeam;l.channel=nextChannel;l.template=nextTemplate;l.version=saved;l.botToken=bot;l.appToken=app;l.credentialSource="DATABASE";l.state="STOPPED";l.error="";
    return status();
  }
  /**
   * Turning the channel back on must not pull in what was posted while it was off, so the history
   * catch-up for the channel restarts from now.
   */
  public synchronized Map<String,Object> defectChannel(boolean enabled){
    var l=link();configs.defectEnabled(enabled);
    if(enabled&&!l.defectEnabled&&!l.channel.isBlank())configs.restartHistory(l.team+":"+l.channel+":DEFECT",SlackHistoryService.ts(Instant.now()));
    l.defectEnabled=enabled;return status();
  }
  public synchronized Map<String,Object> parse(String text){return SlackDefectParser.parse(text,link().template);}
  public synchronized Map<String,Object> start(Map<String,Object> input){
    if(closed)throw new IllegalStateException("Servis kapanıyor.");
    var l=link();configure(l,input,true);l.desired=true;l.nextAttempt=0;l.error="";l.state="CONNECTING";
    int tenant=l.tenant;executor.execute(()->Tenant.run(tenant,()->tick(link())));return status();
  }
  private static String token(Map<String,Object> input,String name,String old,String prefix){
    Object raw=input.get(name);if(raw==null||raw instanceof String s&&s.isBlank())return old;
    if(!(raw instanceof String value)||value.length()>1024||!value.matches(prefix+"[A-Za-z0-9_-]{10,}"))throw new IllegalArgumentException(name.equals("botToken")?"Bot token xoxb- ile başlamalı; boşluk içermemeli.":"App token xapp- ile başlamalı; boşluk içermemeli.");return value;
  }
  public synchronized Map<String,Object> stop(boolean forget){var l=link();if(forget){if(l.version==0)l.version=configs.save(new SlackConfigStore.Config(l.team,l.channel,l.template,"","",false,0,l.overtimeChannel),"","");else{configs.forget();l.version=configs.load(l.team,l.channel).version();}}else configs.enabled(false);stopInternal(l);l.state="STOPPED";l.error="";if(forget){l.botToken="";l.appToken="";l.credentialSource="NONE";}return status();}
  private void stopInternal(Link l){l.desired=false;l.connecting=false;l.generation++;l.connectedAt="";if(l.socket!=null){l.socket.abort();l.socket=null;}}
  /** Every active team gets its own connection; a team that turned passive is disconnected. */
  private void tick(){
    if(!workerEnabled)return;
    var active=SlackConfigStore.activeTeams(teams);
    synchronized(this){for(var it=links.values().iterator();it.hasNext();){var l=it.next();if(!active.contains(l.tenant)){stopInternal(l);it.remove();}}}
    SlackConfigStore.eachTeam(teams,team->tick(link()));
  }
  private void tick(Link l){
    if(!workerEnabled)return;
    long epoch;String bot,app,expectedTeam,expectedChannel,expectedOvertime,expectedBacklog;
    synchronized(this){
      if(!l.desired||closed)return;
      long now=System.currentTimeMillis();
      if(l.socket!=null){
        if(now-l.lastFrame>90000){fail(l,l.generation,"Slack bağlantısı yanıt vermiyor; yeniden bağlanılacak.");return;}
        if(now-l.lastPing>30000){l.lastPing=now;long g=l.generation;try{l.socket.sendPing(ByteBuffer.wrap(new byte[]{1})).exceptionally(e->{fail(l,g,"Slack bağlantısı kesildi; yeniden bağlanılacak.");return null;});}catch(Exception e){fail(l,g,"Slack bağlantısı kesildi; yeniden bağlanılacak.");}}
        return;
      }
      if(l.connecting||now<l.nextAttempt)return;
      l.connecting=true;l.state="CONNECTING";epoch=++l.generation;bot=l.botToken;app=l.appToken;expectedTeam=l.team;expectedChannel=l.channel;expectedOvertime=l.overtimeChannel;expectedBacklog=l.backlogChannel;
    }
    try{
      JsonNode auth=transport.call("auth.test",bot,Map.of());
      if(!expectedTeam.equals(auth.path("team_id").asText())||auth.path("bot_id").asText().isBlank())throw new IllegalStateException("Bot token beklenen Slack çalışma alanına ait değil.");
      // Verify access without importing historical messages. Do not retain the API result.
      transport.call("conversations.history",bot,Map.of("channel",expectedChannel,"limit","1"));
      if(!expectedOvertime.isBlank())transport.call("conversations.history",bot,Map.of("channel",expectedOvertime,"limit","1"));
      if(!expectedBacklog.isBlank())transport.call("conversations.history",bot,Map.of("channel",expectedBacklog,"limit","1"));
      String url=transport.call("apps.connections.open",app,Map.of()).path("url").asText();
      synchronized(this){if(epoch!=l.generation||!l.desired)return;}
      WebSocket ws=transport.open(url,new Listener(l,epoch));
      synchronized(this){if(epoch!=l.generation||!l.desired){ws.abort();return;}l.socket=ws;l.connecting=false;l.lastFrame=System.currentTimeMillis();l.lastPing=l.lastFrame;}
    }catch(Exception e){
      // The screen shows a short message; the log keeps the real cause for diagnosis.
      org.slf4j.LoggerFactory.getLogger(SlackPreviewService.class).warn("Slack connection attempt failed for team {}",l.tenant,e);
      fail(l,epoch,e instanceof IllegalStateException?e.getMessage():"Slack bağlantısı kurulamadı.");}
  }
  private synchronized void fail(Link l,long epoch,String message){
    if(epoch!=l.generation||!l.desired||closed)return;
    l.generation++;if(l.socket!=null){l.socket.abort();l.socket=null;}l.connecting=false;l.state="RETRYING";l.error=message;l.connectedAt="";l.nextAttempt=System.currentTimeMillis()+60000;
  }
  /** Package-visible for deterministic tests. Never exposed as a public webhook. */
  synchronized void receive(JsonNode envelope,long epoch){receive(link(),envelope,epoch);}
  /** Runs inside the connection's team, so the inbox rows land in that team. */
  private synchronized void receive(Link l,JsonNode envelope,long epoch){
    if(epoch!=l.generation||!l.desired)return;l.lastFrame=System.currentTimeMillis();
    String type=envelope.path("type").asText();
    if(type.equals("hello")){l.state="CONNECTED";l.error="";l.connectedAt=Instant.now().toString();return;}
    if(type.equals("disconnect")){fail(l,epoch,"Slack bağlantıyı yeniliyor; yeniden bağlanılacak.");return;}
    if(!type.equals("events_api"))return;
    JsonNode payload=envelope.path("payload"),event=payload.path("event");
    if(!l.team.equals(payload.path("team_id").asText())||(!l.channel.equals(event.path("channel").asText())&&!l.overtimeChannel.equals(event.path("channel").asText())&&!l.backlogChannel.equals(event.path("channel").asText()))||!"message".equals(event.path("type").asText()))return;
    if(event.hasNonNull("bot_id")||event.hasNonNull("subtype")||event.hasNonNull("thread_ts"))return;
    String text=event.path("text").asText(),ts=event.path("ts").asText(),user=event.path("user").asText();
    if(!ts.matches("[0-9]{10,16}\\.[0-9]{1,10}")||!user.matches("[UW][A-Z0-9]{5,30}"))return;
    if(l.channel.equals(event.path("channel").asText())){if(!l.defectEnabled||!SlackDefectParser.matches(text))return;inbox.accept(l.team,l.channel,ts,user,text,l.template,l.version);}
    else if(!l.overtimeChannel.isBlank()&&l.overtimeChannel.equals(event.path("channel").asText())&&SlackOvertimeParser.matches(text,l.overtimeChannel))overtime.accept(l.team,l.overtimeChannel,ts,user,text,l.version);
    else if(!l.backlogChannel.isBlank()&&l.backlogChannel.equals(event.path("channel").asText())&&SlackBacklogParser.matches(text,l.backlogChannel))backlog.accept(l.team,l.backlogChannel,ts,user,text,l.backlogTemplate,l.version);
    else return;
    l.lastReceived=Instant.now().toString();
  }
  private class Listener implements WebSocket.Listener {
    private final Link link;private final long epoch;private final StringBuilder buffer=new StringBuilder();Listener(Link link,long epoch){this.link=link;this.epoch=epoch;}
    @Override public void onOpen(WebSocket ws){ws.request(1);}
    @Override public CompletionStage<?> onText(WebSocket ws,CharSequence data,boolean last){
      if(buffer.length()+data.length()>131072){buffer.setLength(0);ws.abort();fail(link,epoch,"Slack mesaj boyutu sınırı aşıldı.");return null;}
      buffer.append(data);
      CompletionStage<?> acknowledgement=CompletableFuture.completedFuture(null);
      if(last){try{
        JsonNode envelope=mapper.readTree(buffer.toString());String id=envelope.path("envelope_id").asText();
        // Socket callbacks run on HTTP client threads, which carry no team.
        Tenant.run(link.tenant,()->receive(link,envelope,epoch));
        // Persist before ACK so a failed database write can be retried by Slack.
        if(!id.isBlank()&&id.length()<200)acknowledgement=ws.sendText(mapper.writeValueAsString(Map.of("envelope_id",id)),true);
      }catch(Exception e){fail(link,epoch,"Slack mesajı okunamadı; yeniden bağlanılacak.");}finally{buffer.setLength(0);}}
      // Request the next frame only after ACK completes; JDK WebSocket rejects overlapping text sends.
      return acknowledgement.whenComplete((unused,failure)->{if(failure!=null)fail(link,epoch,"Slack alındı onayı gönderilemedi.");else ws.request(1);});
    }
    @Override public CompletionStage<?> onPong(WebSocket ws,ByteBuffer message){synchronized(SlackPreviewService.this){if(epoch==link.generation)link.lastFrame=System.currentTimeMillis();}ws.request(1);return null;}
    @Override public CompletionStage<?> onClose(WebSocket ws,int code,String reason){fail(link,epoch,"Slack bağlantısı kapandı; yeniden bağlanılacak.");return null;}
    @Override public void onError(WebSocket ws,Throwable error){fail(link,epoch,"Slack bağlantısı kesildi; yeniden bağlanılacak.");}
  }
  @PreDestroy public synchronized void close(){closed=true;for(var l:links.values())stopInternal(l);executor.shutdownNow();}
}
