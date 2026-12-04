-- Production defects live in the DEF project, so they get their own query next to the TDEF one.
ALTER TABLE JIRA_CONFIG ADD (PROD_DEFECT_JQL CLOB DEFAULT 'project = DEF AND component = "Vibe-Fix" AND status = Open ORDER BY created DESC');
-- Tells the approver which query found the defect and preselects Test or Prod defect.
ALTER TABLE JIRA_DEFECT_INBOX ADD (DEFECT_KIND VARCHAR2(10 CHAR) DEFAULT 'TEST' NOT NULL);
-- PBIs are linked back to DEF keys in their titles as well as TDEF ones.
UPDATE JIRA_CONFIG SET FIELD_DEFAULTS=REPLACE(FIELD_DEFAULTS,'"defectProjectKey":"TDEF"','"defectProjectKey":"TDEF,DEF"');