package com.sprintboard;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Guards team isolation: SQL touching a team-owned table must mention the team (tenant_id) within a few lines.
 * Child joins reached through an id that was already checked for the team are listed by their first characters.
 */
class TenantScopeScanTest {
  private static final Pattern ROOT_SQL = Pattern.compile("\\b(FROM|JOIN|UPDATE|INTO)\\s+(sprint|backlog_item|roadmap_item|bau_template"
      + "|backlog_request|retro_action|member|jira_defect_inbox|slack_inbox|slack_backlog_inbox|slack_overtime_inbox|slack_history_job"
      + "|slack_history_checkpoint|slack_digest_run|slack_weekly_run|slack_receipt_reaction|product_setting)\\b", Pattern.CASE_INSENSITIVE);
  private static final Pattern SCOPED = Pattern.compile("tenant_id|Tenant\\.id|ownsSprint|lockSprint", Pattern.CASE_INSENSITIVE);
  private static final Set<String> CHECKED_BY_CALLER = Set.of(
      "BacklogRequestService.java|var items = db.query(\"SELECT r.*,m.name requester_name,i.tit",
      "BacklogRequestService.java|db.update(\"UPDATE backlog_request SET status=?,decided_at=?,",
      "CollaborationService.java|db.queryForList(\"SELECT id FROM member WHERE id=? FOR UPDATE",
      "CollaborationService.java|if(db.queryForObject(\"SELECT COUNT(*) FROM member WHERE id=?",
      "JiraAssignmentService.java|SELECT a.member_id,a.estimated_hours,m.name,m.jira_username ",
      "LeaveLedgerService.java|var snapshots=j.queryForList(\"SELECT o.*,s.\\\"NUMBER\\\" sprint",
      "LeaveLedgerService.java|if(accounting.equals(\"IN_SNAPSHOT\")&&j.queryForObject(\"SELEC",
      "LeaveLedgerService.java|double recorded=j.queryForObject(\"SELECT o.used_cumulative_h",
      "RetroActionService.java|jdbc.update(\"UPDATE retro_action SET title=?,description=?,o",
      "RetroActionService.java|jdbc.update(\"UPDATE retro_action SET backlog_id=?,version=ve",
      "WorkspaceService.java|jdbc.query(\"SELECT a.task_id,a.member_id,m.name,a.estimated_",
      "WorkspaceService.java|SELECT l.member_id,m.name,SUM(l.days) leave_days FROM leave_",
      "WorkspaceService.java|FROM backlog_item b LEFT JOIN sprint_task t ON t.backlog_id=",
      "WorkspaceService.java|LEFT JOIN sprint s ON s.id=t.sprint_id",
      "WorkspaceService.java|LEFT JOIN member m ON m.id=b.owner_id",
      "WorkspaceService.java|var previousAssignments=jdbc.query(\"SELECT a.member_id,m.nam",
      "WorkspaceService.java|var linked=jdbc.queryForList(\"SELECT t.id,t.sprint_id,t.exte");
  // Migrations, backup and the team/account infrastructure work across teams on purpose.
  private static final Set<String> CROSS_TEAM_FILES = Set.of("BackupService.java", "TeamService.java", "AdminBootstrap.java",
      "InitialDataLoader.java", "OracleEmptyStringConfiguration.java");

  @Test void everyTeamTableQueryIsScopedToTheTeam() throws Exception {
    List<String> unscoped = new ArrayList<>();
    try (var files = Files.list(Path.of("service/src/main/java/com/sprintboard"))) {
      for (Path file : files.filter(p -> p.toString().endsWith(".java")).sorted().toList()) {
        String name = file.getFileName().toString();
        if (CROSS_TEAM_FILES.contains(name)) continue;
        List<String> lines = Files.readAllLines(file);
        for (int i = 0; i < lines.size(); i++) {
          if (!ROOT_SQL.matcher(lines.get(i)).find()) continue;
          String window = String.join(" ", lines.subList(Math.max(0, i - 1), Math.min(lines.size(), i + 4)));
          if (SCOPED.matcher(window).find()) continue;
          String trimmed = lines.get(i).trim();
          String key = name + "|" + trimmed.substring(0, Math.min(60, trimmed.length()));
          if (!CHECKED_BY_CALLER.contains(key)) unscoped.add(name + ":" + (i + 1) + " " + trimmed);
        }
      }
    }
    assertEquals(List.of(), unscoped, "Add a tenant_id filter, or list the line if the id was already checked for the team.");
  }
}
