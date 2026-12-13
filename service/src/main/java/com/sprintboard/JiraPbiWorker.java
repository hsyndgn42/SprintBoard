package com.sprintboard;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.ContextRefreshedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Drains the backlog outbox and keeps the Jira sprint in step. One item per tick keeps the whole
 * application inside Jira's one-request-per-second budget without needing a lock, and a stuck item
 * can never starve the rest because a failure always moves the row out of PENDING or pushes its
 * next attempt forward.
 */
@Component
public class JiraPbiWorker {
 private final JiraPbiService pbi; private final JiraSprintService sprints; private final JiraAssignmentService assignments; private final TeamService teams; private final boolean enabled;
 public JiraPbiWorker(JiraPbiService pbi,JiraSprintService sprints,JiraAssignmentService assignments,TeamService teams,@Value("${sprintboard.jira.worker-enabled:true}") boolean enabled){this.pbi=pbi;this.sprints=sprints;this.assignments=assignments;this.teams=teams;this.enabled=enabled;}

 @Scheduled(fixedDelay=2000,initialDelay=20000) public void scheduled(){if(enabled)tick();}

 /**
  * A rejection is usually something this version has since learned to handle, and leaving those
  * tasks sitting in FAILED until somebody happens to open the settings hides work that would now
  * succeed. Starting up is the one moment where trying again costs nothing.
  */
 @EventListener(ContextRefreshedEvent.class) public void retryOnStartup(){
  if(!enabled)return;
  for(int team:teams.activeIds())
   try{Tenant.run(team,assignments::retryFailed);}
   catch(RuntimeException unexpected){/* one team's failure must not keep the others from retrying */}
 }

 /** Each active team gets one step with its own Jira settings; the transport keeps the shared pace. */
 synchronized void tick(){
  for(int team:teams.activeIds())
   try{Tenant.run(team,this::tickTeam);}
   catch(RuntimeException unexpected){/* one team's failure must not stop the others */}
 }

 private void tickTeam(){
  // PBIs come first: a sprint cannot be filled with issues that do not exist yet.
  try{if(pbi.sendNext())return;}
  catch(RuntimeException unexpected){return;/* the row keeps its own error state; the next tick retries */}
  // Owners and subtasks need the PBI to exist but not the sprint, so they are tried before it.
  try{if(assignments.syncNext())return;}
  catch(RuntimeException unexpected){return;/* the task row keeps its own error state */}
  try{sprints.syncNext();}
  catch(RuntimeException unexpected){/* the sprint row keeps its own error state */}
 }
}
