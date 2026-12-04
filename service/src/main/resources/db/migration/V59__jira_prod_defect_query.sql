-- Production defects live in the DEF project, so they get their own query next to the TDEF one.
ALTER TABLE jira_config ADD COLUMN prod_defect_jql CLOB DEFAULT 'project = DEF AND component = "Vibe-Fix" AND status = Open ORDER BY created DESC' NOT NULL;
-- Tells the approver which query found the defect and preselects Test or Prod defect.
ALTER TABLE jira_defect_inbox ADD COLUMN defect_kind VARCHAR(10) DEFAULT 'TEST' NOT NULL;
-- PBIs are linked back to DEF keys in their titles as well as TDEF ones.
UPDATE jira_config SET field_defaults=REPLACE(field_defaults,'"defectProjectKey":"TDEF"','"defectProjectKey":"TDEF,DEF"');