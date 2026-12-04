-- Jira defect intake: the defect query is polled into JIRA_DEFECT_INBOX for admin approval,
-- and both defect sources (Slack channel, Jira query) can be switched on and off on their own.
ALTER TABLE SLACK_CONFIG ADD (DEFECT_ENABLED NUMBER(1) DEFAULT 1 NOT NULL);
ALTER TABLE JIRA_CONFIG ADD (DEFECT_IMPORT_ENABLED NUMBER(1) DEFAULT 0 NOT NULL, DEFECT_ASSIGNEE VARCHAR2(100 CHAR));
ALTER TABLE JIRA_DEFECT_INBOX ADD (REPORTER_NAME VARCHAR2(300 CHAR), TASK_ID VARCHAR2(100 CHAR), SPRINT_ID VARCHAR2(100 CHAR));
-- Only open defects are wanted; replace the untouched old default.
UPDATE JIRA_CONFIG SET DEFECT_JQL=TO_CLOB('project = TDEF AND component = "Vibe-Fix" AND status = Open ORDER BY created DESC')
 WHERE DBMS_LOB.SUBSTR(DEFECT_JQL,4000,1)='project = TDEF AND component = "Vibe-Fix" ORDER BY created DESC';
