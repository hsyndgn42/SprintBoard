-- Jira records a worklog under the token owner, so each person sends their own time with their own token.
CREATE TABLE user_jira_token (
 username VARCHAR(100) PRIMARY KEY,
 token_secret VARCHAR(4000) NOT NULL,
 jira_name VARCHAR(100) NOT NULL,
 display_name VARCHAR(300),
 updated_at VARCHAR(40) NOT NULL
);
-- One row per task and day; PENDING rows are sent by the background worker one request at a time.
-- No foreign keys: a sent worklog stays in Jira even if the task is later removed here.
CREATE TABLE worklog_entry (
 id VARCHAR(100) PRIMARY KEY,
 sprint_id VARCHAR(100) NOT NULL,
 task_id VARCHAR(100) NOT NULL,
 member_id VARCHAR(100) NOT NULL,
 username VARCHAR(100) NOT NULL,
 task_title VARCHAR(300) NOT NULL,
 issue_key VARCHAR(40) NOT NULL,
 work_day DATE NOT NULL,
 hours DOUBLE PRECISION NOT NULL,
 status VARCHAR(20) NOT NULL CHECK(status IN ('PENDING','SENDING','SENT','FAILED')),
 jira_worklog_id VARCHAR(40),
 last_error VARCHAR(1000),
 created_at VARCHAR(40) NOT NULL,
 attempted_at VARCHAR(40),
 sent_at VARCHAR(40)
);
CREATE INDEX worklog_entry_status ON worklog_entry(status,created_at);
CREATE INDEX worklog_entry_member ON worklog_entry(member_id,sprint_id);