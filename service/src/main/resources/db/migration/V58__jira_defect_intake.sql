-- Jira defect intake: the defect query is polled into jira_defect_inbox for admin approval,
-- and both defect sources (Slack channel, Jira query) can be switched on and off on their own.
ALTER TABLE slack_config ADD COLUMN defect_enabled BOOLEAN DEFAULT TRUE NOT NULL;
ALTER TABLE jira_config ADD COLUMN defect_import_enabled BOOLEAN DEFAULT FALSE NOT NULL;
ALTER TABLE jira_config ADD COLUMN defect_assignee VARCHAR(100) DEFAULT '' NOT NULL;
ALTER TABLE jira_defect_inbox ADD COLUMN reporter_name VARCHAR(300) DEFAULT '' NOT NULL;
ALTER TABLE jira_defect_inbox ADD COLUMN task_id VARCHAR(100);
ALTER TABLE jira_defect_inbox ADD COLUMN sprint_id VARCHAR(100);
-- Only open defects are wanted; replace the untouched old default.
UPDATE jira_config SET defect_jql='project = TDEF AND component = "Vibe-Fix" AND status = Open ORDER BY created DESC'
 WHERE CAST(defect_jql AS VARCHAR(4000))='project = TDEF AND component = "Vibe-Fix" ORDER BY created DESC';
