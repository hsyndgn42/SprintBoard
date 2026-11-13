-- Jira Data Center identifies a person by login name, not by e-mail, and nothing here held it.
ALTER TABLE member ADD COLUMN jira_username VARCHAR(100) NOT NULL DEFAULT '';

-- Assignments are made on the planning page long after the PBI reached Jira, and they keep
-- changing during the sprint, so the Jira side is reconciled on every change instead of being
-- written once at creation time.
CREATE TABLE jira_task_sync (
 task_id VARCHAR(100) PRIMARY KEY REFERENCES sprint_task(id),
 state VARCHAR(20) NOT NULL CHECK(state IN ('PENDING','DONE','FAILED','BLOCKED')),
 attempts INT NOT NULL DEFAULT 0,
 last_error VARCHAR(1000) NOT NULL DEFAULT '',
 next_attempt_at VARCHAR(40),
 -- What Jira was last told, so an unchanged owner costs no request.
 assignee VARCHAR(100) NOT NULL DEFAULT '',
 updated_at VARCHAR(40) NOT NULL
);
CREATE INDEX idx_jira_task_sync_state ON jira_task_sync(state,next_attempt_at);

-- One subtask per assigned person; the pair is what tells a missing subtask from an extra one.
CREATE TABLE jira_subtask_link (
 id VARCHAR(100) PRIMARY KEY,
 task_id VARCHAR(100) NOT NULL REFERENCES sprint_task(id),
 member_id VARCHAR(100) NOT NULL REFERENCES member(id),
 jira_issue_id BIGINT,
 jira_issue_key VARCHAR(40) NOT NULL DEFAULT '',
 created_at VARCHAR(40) NOT NULL,
 CONSTRAINT uq_jira_subtask UNIQUE(task_id,member_id)
);
