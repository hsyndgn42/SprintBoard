-- What has been written to Tempo, one row per chunk, so a person's day can be topped up from
-- every task they worked on and nothing is ever logged twice.
CREATE TABLE jira_worklog_entry (
 id VARCHAR(100) PRIMARY KEY,
 task_id VARCHAR(100) NOT NULL REFERENCES sprint_task(id),
 member_id VARCHAR(100) NOT NULL REFERENCES member(id),
 work_day DATE NOT NULL,
 hours DOUBLE PRECISION NOT NULL,
 issue_key VARCHAR(40) NOT NULL,
 created_at VARCHAR(40) NOT NULL
);
CREATE INDEX idx_jira_worklog_entry_person ON jira_worklog_entry(member_id,work_day);
CREATE INDEX idx_jira_worklog_entry_task ON jira_worklog_entry(task_id,member_id);

-- Retry state for a task/person pair whose last write was refused, kept apart from the entries
-- because an entry only exists once Tempo has accepted it.
CREATE TABLE jira_worklog_retry (
 task_id VARCHAR(100) NOT NULL REFERENCES sprint_task(id),
 member_id VARCHAR(100) NOT NULL REFERENCES member(id),
 attempts INT NOT NULL DEFAULT 0,
 last_error VARCHAR(1000) NOT NULL DEFAULT '',
 next_attempt_at VARCHAR(40),
 PRIMARY KEY (task_id,member_id)
);
