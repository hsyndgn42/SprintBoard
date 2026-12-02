package com.sprintboard;
import static org.junit.jupiter.api.Assertions.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

/** A leave entered for days nobody took has to be removable, not only shrinkable to half a day. */
@SpringBootTest(properties="spring.datasource.url=jdbc:h2:mem:leavedelete;DB_CLOSE_DELAY=-1")
@Transactional
class LeaveDeleteTest {
 @Autowired WorkspaceService w;@Autowired JdbcTemplate db;

 String sprint(){
  LocalDate start=LocalDate.now(ZoneId.of("Europe/Istanbul")).plusDays(30);
  while(start.getDayOfWeek()!=DayOfWeek.MONDAY)start=start.plusDays(1);
  return w.createSprint(Map.of("name","Silme QA","start",start.toString(),"end",start.plusDays(4).toString())).get("id").toString();
 }
 double available(String sprint,String member){
  return ((Number)w.capacity(sprint).stream().filter(r->member.equals(r.get("memberId"))).findFirst().orElseThrow().get("availableHours")).doubleValue();
 }

 @Test void deletingALeaveGivesTheCapacityBackAndLeavesAnAuditTrail(){
  String member=w.createMember(Map.of("name","Silme QA")).get("id").toString(),sprint=sprint();
  double before=available(sprint,member);
  String id=w.createLeave(Map.of("leaveType","ANNUAL","memberId",member,"sprintId",sprint,"days",2)).get("id").toString();
  assertTrue(available(sprint,member)<before);

  assertTrue(w.deleteLeave(id));

  assertEquals(before,available(sprint,member),.0001);
  assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM leave_record WHERE id=?",Integer.class,id));
  assertEquals(1,db.queryForObject("SELECT COUNT(*) FROM audit_event WHERE entity_type='leave' AND entity_id=? AND action='deleted'",Integer.class,id));
  assertFalse(w.deleteLeave(id),"a leave that is already gone is reported, not an error");
 }
}
