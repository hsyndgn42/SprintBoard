package db.migration;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Multi-team, H2 side. Java instead of SQL because the old unique/check constraints were declared
 * inline and H2 generated their names; they have to be looked up before they can be dropped.
 * The Oracle twin is db/oracle/V10__multi_team.sql, where the baseline fixed those names.
 */
public class V65__multi_team extends BaseJavaMigration {
  /** Root tables. Everything else belongs to a team through one of these. */
  static final List<String> TENANT_TABLES = List.of(
      "sprint", "backlog_item", "roadmap_item", "bau_template", "backlog_request", "retro_action", "member",
      "jira_defect_inbox", "slack_inbox", "slack_backlog_inbox", "slack_overtime_inbox", "slack_history_job",
      "slack_history_checkpoint", "slack_digest_run", "slack_weekly_run", "slack_receipt_reaction", "product_setting");
  /** Former single-row settings. Their id becomes the owning team's id. */
  static final List<String> CONFIG_TABLES = List.of(
      "jira_config", "slack_config", "slack_digest_config", "slack_weekly_config", "confluence_config",
      "confluence_backlog_publish", "retro_board");

  @Override
  public void migrate(Context context) throws Exception {
    Connection c = context.getConnection();
    exec(c, "CREATE TABLE team (id INTEGER PRIMARY KEY, code VARCHAR(40) NOT NULL UNIQUE, name VARCHAR(120) NOT NULL,"
        + " active BOOLEAN NOT NULL DEFAULT TRUE, created_at TIMESTAMP WITH TIME ZONE DEFAULT CURRENT_TIMESTAMP NOT NULL)");
    // The existing installation becomes team 1 and keeps the name it already shows in the top bar.
    exec(c, "INSERT INTO team(id,code,name,active) VALUES (1,'DEFAULT',COALESCE((SELECT MAX(setting_value) FROM product_setting"
        + " WHERE setting_key='team_name' AND setting_value<>''),'Varsayılan ekip'),TRUE)");

    for (String table : TENANT_TABLES) {
      // Backfill through a temporary default, then drop it: a forgotten tenant_id in an INSERT must fail, not land in team 1.
      exec(c, "ALTER TABLE " + table + " ADD COLUMN tenant_id INTEGER DEFAULT 1 NOT NULL");
      exec(c, "ALTER TABLE " + table + " ALTER COLUMN tenant_id DROP DEFAULT");
      exec(c, "ALTER TABLE " + table + " ADD CONSTRAINT fk_" + table + "_team FOREIGN KEY (tenant_id) REFERENCES team(id)");
      exec(c, "CREATE INDEX ix_" + table + "_tenant ON " + table + "(tenant_id)");
    }

    for (String table : CONFIG_TABLES) {
      for (String name : checks(c, table, "\"?ID\"?\\s*=\\s*1")) exec(c, "ALTER TABLE " + table + " DROP CONSTRAINT \"" + name + "\"");
      exec(c, "ALTER TABLE " + table + " ADD CONSTRAINT fk_" + table + "_team FOREIGN KEY (id) REFERENCES team(id)");
    }

    // Numbers and keys are unique per team now.
    dropSingleColumnUnique(c, "sprint", "NUMBER");
    exec(c, "ALTER TABLE sprint ADD CONSTRAINT uq_sprint_team_number UNIQUE (tenant_id, number)");
    dropSingleColumnUnique(c, "jira_defect_inbox", "JIRA_KEY");
    exec(c, "ALTER TABLE jira_defect_inbox ADD CONSTRAINT uq_jira_defect_team_key UNIQUE (tenant_id, jira_key)");
    exec(c, "ALTER TABLE product_setting DROP PRIMARY KEY");
    exec(c, "ALTER TABLE product_setting ADD CONSTRAINT pk_product_setting PRIMARY KEY (tenant_id, setting_key)");

    // NULL team = official holiday shared by every team; team without member = team-only day off.
    exec(c, "ALTER TABLE non_working_day ADD COLUMN tenant_id INTEGER REFERENCES team(id)");
    exec(c, "UPDATE non_working_day SET tenant_id=1 WHERE member_id IS NOT NULL");
    // Audit rows of team actions carry the team; NULL is a super admin or system action.
    exec(c, "ALTER TABLE audit_event ADD COLUMN tenant_id INTEGER");
    exec(c, "UPDATE audit_event SET tenant_id=1");
    exec(c, "CREATE INDEX ix_audit_event_tenant ON audit_event(tenant_id)");

    // NULL team only for the super admin; the admin bootstrap at startup decides who that is.
    exec(c, "ALTER TABLE app_user ADD COLUMN tenant_id INTEGER REFERENCES team(id)");
    exec(c, "UPDATE app_user SET tenant_id=1");
    exec(c, "ALTER TABLE app_user ADD COLUMN must_change_password BOOLEAN DEFAULT FALSE NOT NULL");
    for (String name : checks(c, "app_user", "ROLE")) exec(c, "ALTER TABLE app_user DROP CONSTRAINT \"" + name + "\"");
    exec(c, "ALTER TABLE app_user ADD CONSTRAINT ck_app_user_role CHECK (role IN ('SUPER_ADMIN','ADMIN','USER','TEST'))");
    exec(c, "ALTER TABLE app_user ADD CONSTRAINT ck_app_user_team CHECK ((role='SUPER_ADMIN' AND tenant_id IS NULL) OR (role<>'SUPER_ADMIN' AND tenant_id IS NOT NULL))");
  }

  private static void exec(Connection c, String sql) throws SQLException {
    try (var s = c.createStatement()) { s.execute(sql); }
  }

  private static List<String> checks(Connection c, String table, String clauseRegex) throws SQLException {
    var names = new ArrayList<String>();
    try (var q = c.prepareStatement("SELECT tc.CONSTRAINT_NAME, cc.CHECK_CLAUSE FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc"
        + " JOIN INFORMATION_SCHEMA.CHECK_CONSTRAINTS cc ON cc.CONSTRAINT_SCHEMA=tc.CONSTRAINT_SCHEMA AND cc.CONSTRAINT_NAME=tc.CONSTRAINT_NAME"
        + " WHERE tc.TABLE_SCHEMA=SCHEMA() AND tc.TABLE_NAME=? AND tc.CONSTRAINT_TYPE='CHECK'")) {
      q.setString(1, table.toUpperCase(java.util.Locale.ROOT));
      try (var r = q.executeQuery()) {
        while (r.next()) if (java.util.regex.Pattern.compile(clauseRegex).matcher(r.getString(2)).find()) names.add(r.getString(1));
      }
    }
    return names;
  }

  private static void dropSingleColumnUnique(Connection c, String table, String column) throws SQLException {
    var names = new ArrayList<String>();
    try (var q = c.prepareStatement("SELECT tc.CONSTRAINT_NAME FROM INFORMATION_SCHEMA.TABLE_CONSTRAINTS tc"
        + " JOIN INFORMATION_SCHEMA.KEY_COLUMN_USAGE k ON k.CONSTRAINT_SCHEMA=tc.CONSTRAINT_SCHEMA AND k.CONSTRAINT_NAME=tc.CONSTRAINT_NAME"
        + " WHERE tc.TABLE_SCHEMA=SCHEMA() AND tc.TABLE_NAME=? AND tc.CONSTRAINT_TYPE='UNIQUE'"
        + " GROUP BY tc.CONSTRAINT_NAME HAVING COUNT(*)=1 AND MAX(k.COLUMN_NAME)=?")) {
      q.setString(1, table.toUpperCase(java.util.Locale.ROOT));
      q.setString(2, column);
      try (var r = q.executeQuery()) { while (r.next()) names.add(r.getString(1)); }
    }
    if (names.isEmpty()) throw new IllegalStateException("Unique constraint on " + table + "." + column + " not found");
    for (String name : names) exec(c, "ALTER TABLE " + table + " DROP CONSTRAINT \"" + name + "\"");
  }
}
