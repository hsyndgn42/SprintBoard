package com.sprintboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Writes the planned effort of finished work to Tempo, in each person's own name.
 *
 * Jira's own worklog endpoint always records the token owner as the author, so the entries go
 * through Tempo, which takes the worker as a field. A task counts as finished when the board says
 * done or the sprint closed it as undone; what is logged is the effort planned for that person.
 *
 * Effort is spread over the sprint's working days from the first one, never more than a working
 * day per person across all of their tasks. A person with 16 planned hours on one task therefore
 * gets days one and two, and the next task starts on day three.
 *
 * Nothing is written until worklogFromSprint names the first sprint to cover. A Tempo entry cannot
 * be taken back from here, so switching this on for every sprint ever closed would flood the
 * timesheets with history nobody asked to log.
 */
@Service
public class JiraWorklogService {
 private static final int MAX_ATTEMPTS=8;
 private static final long[] BACKOFF_SECONDS={60,300,900,1800,3600,7200,14400,28800};
 private static final String TEMPO_WORKLOGS="/rest/tempo-timesheets/4/worklogs",TEMPO_WORKLOGS_V3="/rest/tempo-timesheets/3/worklogs";
 private static final double EPSILON=0.01;
 private static final ZoneId ZONE=ZoneId.of("Europe/Istanbul");

 private final JdbcTemplate db; private final JiraConfigStore configs; private final JiraTransport transport; private final ObjectMapper mapper; private final Clock clock;
 private final Map<String,String> workerKeys=new HashMap<>();
 public JiraWorklogService(JdbcTemplate db,JiraConfigStore configs,JiraTransport transport,ObjectMapper mapper,Clock clock){
  this.db=db;this.configs=configs;this.transport=transport;this.mapper=mapper;this.clock=clock;
 }

 /** One Tempo request per call, so the worker stays inside Jira's request budget. */
 public boolean logNext(){
  var config=configs.load();
  if(!config.enabled())return false;
  int from=firstSprint(config);
  if(from<=0)return false;
  var due=db.queryForList("""
    SELECT t.id task_id,t.title,a.member_id,m.jira_username,sl.jira_issue_key,sl.jira_issue_id,s.id sprint_id,s.start_date,s.end_date,
           a.estimated_hours-COALESCE((SELECT SUM(e.hours) FROM jira_worklog_entry e WHERE e.task_id=t.id AND e.member_id=a.member_id),0) remaining,
           COALESCE(r.attempts,0) attempts
    FROM assignment a
    JOIN sprint_task t ON t.id=a.task_id
    JOIN sprint s ON s.id=t.sprint_id
    JOIN member m ON m.id=a.member_id
    JOIN jira_subtask_link sl ON sl.task_id=t.id AND sl.member_id=a.member_id
    LEFT JOIN jira_worklog_retry r ON r.task_id=t.id AND r.member_id=a.member_id
    WHERE t.status IN ('done','undone') AND a.support_only=FALSE
      AND t.work_kind<>'LEAVE' AND t.task_category<>'BAU'
      AND s.number>=? AND sl.jira_issue_key<>'' AND m.jira_username<>''
      AND (r.next_attempt_at IS NULL OR r.next_attempt_at<=?) AND COALESCE(r.attempts,0)<?
      AND a.estimated_hours-COALESCE((SELECT SUM(e.hours) FROM jira_worklog_entry e WHERE e.task_id=t.id AND e.member_id=a.member_id),0)>?
    ORDER BY s.number,t.id,a.member_id LIMIT 1""",from,now(),MAX_ATTEMPTS,EPSILON);
  if(due.isEmpty())return false;
  var row=due.getFirst();
  String taskId=String.valueOf(row.get("TASK_ID")),memberId=String.valueOf(row.get("MEMBER_ID"));
  try{
   write(config,row,taskId,memberId);
  }catch(JiraTransport.RateLimited waiting){
   retry(taskId,memberId,waiting.seconds,"Jira istek sınırı; otomatik yeniden denenecek.");
  }catch(RuntimeException failure){
   int attempts=((Number)row.get("ATTEMPTS")).intValue();
   retry(taskId,memberId,BACKOFF_SECONDS[Math.min(attempts,BACKOFF_SECONDS.length-1)],message(failure));
   audit(taskId,"jira-worklog-failed",Map.of("memberId",memberId,"error",message(failure)));
  }
  return true;
 }

 private void write(JiraConfigStore.Config config,Map<String,Object> row,String taskId,String memberId){
  double remaining=((Number)row.get("REMAINING")).doubleValue();
  var sprintStart=((java.sql.Date)row.get("START_DATE")).toLocalDate();
  var sprintEnd=((java.sql.Date)row.get("END_DATE")).toLocalDate();
  var plan=place(String.valueOf(row.get("SPRINT_ID")),memberId,sprintStart,sprintEnd,remaining);

  String username=String.valueOf(row.get("JIRA_USERNAME")),issue=String.valueOf(row.get("JIRA_ISSUE_KEY"));
  var body=mapper.createObjectNode();
  body.put("worker",workerKey(config,username));
  // Tempo wants the numeric issue id here; the key makes its server answer 500.
  body.put("originTaskId",((Number)row.get("JIRA_ISSUE_ID")).longValue());
  body.put("started",plan.day().toString());
  body.put("timeSpentSeconds",Math.round(plan.hours()*3600));
  body.put("comment","SprintBoard: "+Objects.toString(row.get("TITLE"),""));
  try{transport.post(config.baseUrl(),configs.token(),TEMPO_WORKLOGS,body);}
  catch(JiraTransport.Rejected notThere){
   if(!notThere.getMessage().contains("bulunamadı"))throw notThere;
   transport.post(config.baseUrl(),configs.token(),TEMPO_WORKLOGS_V3,body);
  }

  db.update("INSERT INTO jira_worklog_entry(id,task_id,member_id,work_day,hours,issue_key,created_at) VALUES(?,?,?,?,?,?,?)",
    "jirawl-"+UUID.randomUUID(),taskId,memberId,java.sql.Date.valueOf(plan.day()),plan.hours(),issue,now());
  db.update("DELETE FROM jira_worklog_retry WHERE task_id=? AND member_id=?",taskId,memberId);
  audit(taskId,"jira-worklog-written",Map.of("memberId",memberId,"issue",issue,"day",plan.day().toString(),"hours",plan.hours(),"overflow",plan.overflow()));
 }

 record Slot(LocalDate day,double hours,boolean overflow){}

 /**
  * The first working day with room left. Days after today are never used, because a timesheet
  * entry for a day that has not happened is a promise rather than a record; when every day up to
  * today is full the rest lands on the last one instead of being dropped.
  */
 Slot place(String sprintId,String memberId,LocalDate start,LocalDate end,double remaining){
  LocalDate today=LocalDate.now(clock.withZone(ZONE));
  LocalDate last=end.isBefore(today)?end:today;
  if(last.isBefore(start))last=start;
  var schedule=new WorkScheduleService(db,mapper).forSprint(sprintId);
  var off=new HashSet<LocalDate>();
  for(var day:db.queryForList("SELECT day_date FROM non_working_day WHERE member_id IS NULL OR member_id=?",java.sql.Date.class,memberId))off.add(day.toLocalDate());
  for(var leave:db.queryForList("SELECT start_on,end_on FROM leave_record WHERE member_id=? AND start_on IS NOT NULL AND end_on IS NOT NULL AND end_on>=? AND start_on<=?",memberId,java.sql.Date.valueOf(start),java.sql.Date.valueOf(last)))
   for(LocalDate d=((java.sql.Date)leave.get("START_ON")).toLocalDate();!d.isAfter(((java.sql.Date)leave.get("END_ON")).toLocalDate());d=d.plusDays(1))off.add(d);

  var days=new ArrayList<LocalDate>();
  for(LocalDate d=start;!d.isAfter(last);d=d.plusDays(1))if(schedule.works(d)&&!off.contains(d))days.add(d);
  if(days.isEmpty())days.add(last);

  var used=new HashMap<LocalDate,Double>();
  for(var row:db.queryForList("SELECT work_day,SUM(hours) h FROM jira_worklog_entry WHERE member_id=? AND work_day BETWEEN ? AND ? GROUP BY work_day",
    memberId,java.sql.Date.valueOf(start),java.sql.Date.valueOf(last)))
   used.put(((java.sql.Date)row.get("WORK_DAY")).toLocalDate(),((Number)row.get("H")).doubleValue());

  double perDay=schedule.hoursPerDay();
  for(LocalDate d:days){
   double free=perDay-used.getOrDefault(d,0d);
   if(free>EPSILON)return new Slot(d,Math.round(Math.min(free,remaining)*100)/100d,false);
  }
  return new Slot(days.getLast(),Math.round(remaining*100)/100d,true);
 }

 /** Tempo identifies the worker by Jira user key, which is not the login name on newer servers. */
 private String workerKey(JiraConfigStore.Config config,String username){
  var cached=workerKeys.get(username);
  if(cached!=null)return cached;
  var user=transport.get(config.baseUrl(),configs.token(),"/rest/api/2/user",Map.of("username",username));
  String key=user.path("key").asText(user.path("name").asText(username));
  workerKeys.put(username,key);
  return key;
 }

 private int firstSprint(JiraConfigStore.Config config){
  String value=new JiraFieldDefaults(mapper,config.fieldDefaults()).text("worklogFromSprint","").trim();
  return value.matches("[0-9]{1,6}")?Integer.parseInt(value):0;
 }

 private void retry(String taskId,String memberId,long seconds,String reason){
  db.update("MERGE INTO jira_worklog_retry(task_id,member_id,attempts,last_error,next_attempt_at) KEY(task_id,member_id) "+
    "VALUES(?,?,COALESCE((SELECT attempts FROM jira_worklog_retry WHERE task_id=? AND member_id=?),0)+1,?,?)",
    taskId,memberId,taskId,memberId,cut(reason),clock.instant().plusSeconds(seconds).toString());
 }

 private void audit(String taskId,String action,Map<String,Object> detail){
  try{
   var details=new LinkedHashMap<String,Object>(detail);details.put("actor","system");
   db.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json) VALUES(?,?,?,?,?)",Timestamp.from(clock.instant()),"jira",taskId,action,mapper.writeValueAsString(details));
  }catch(Exception ignored){/* an audit gap must not undo a successful write */}
 }
 private static String cut(String text){return text==null?"":text.length()>900?text.substring(0,900):text;}
 private static String message(RuntimeException failure){
  String text=failure.getMessage();
  return text==null||text.isBlank()?"Bilinmeyen hata":cut(text);
 }
 private String now(){return clock.instant().toString();}
}
