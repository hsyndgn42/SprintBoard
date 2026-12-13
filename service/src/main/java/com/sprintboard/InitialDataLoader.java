package com.sprintboard;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Production startup never imports historical or demonstration data. */
@Component
public class InitialDataLoader implements ApplicationRunner {
  private final JdbcTemplate jdbc;
  private final WorkspaceService workspace;

  public InitialDataLoader(JdbcTemplate jdbc, WorkspaceService workspace) {
    this.jdbc = jdbc;
    this.workspace = workspace;
  }

  @Override
  @Transactional
  public void run(ApplicationArguments args) {
    // Install-level seeding concerns only the original team; new teams are seeded by TeamService.create.
    Tenant.run(Tenant.DEFAULT, this::seedDefaultTeam);
  }

  private void seedDefaultTeam() {
    int team = Tenant.id();
    if (jdbc.queryForObject("SELECT COUNT(*) FROM product_setting WHERE tenant_id=? AND setting_key='restore_completed' AND setting_value='true'", Integer.class, team) > 0) return;
    if (jdbc.queryForObject("SELECT COUNT(*) FROM sprint WHERE tenant_id=?", Integer.class, team) > 0) {
      workspace.backfillHistoricalBau();
      return;
    }
    if (jdbc.queryForObject("SELECT COUNT(*) FROM product_setting WHERE tenant_id=? AND setting_key='workspace_initialized'", Integer.class, team) > 0) return;
    // Only reset the migration's old default channel for a genuinely unused installation. The super admin does not count.
    if (jdbc.queryForObject("SELECT (SELECT COUNT(*) FROM app_user WHERE role<>'SUPER_ADMIN') + (SELECT COUNT(*) FROM member) + (SELECT COUNT(*) FROM slack_config)", Integer.class) == 0) {
      jdbc.update("UPDATE slack_digest_config SET channel_id='' WHERE id=? AND enabled=false AND version=1", team);
      jdbc.update("INSERT INTO product_setting(tenant_id,setting_key,setting_value) SELECT ?,'team_name','SprintBoard' FROM team WHERE id=? AND NOT EXISTS (SELECT 1 FROM product_setting WHERE tenant_id=? AND setting_key='team_name')", team, team, team);
    }
    jdbc.update("INSERT INTO product_setting(tenant_id,setting_key,setting_value) VALUES (?,'workspace_initialized','true')", team);
  }
}
