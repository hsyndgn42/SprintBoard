-- Closing a Jira issue is not repeatable: the second attempt has no transition left and the
-- workflow may have moved on since. What was already closed is therefore recorded.
ALTER TABLE jira_subtask_link ADD COLUMN closed BOOLEAN NOT NULL DEFAULT FALSE;
ALTER TABLE jira_task_sync ADD COLUMN closed BOOLEAN NOT NULL DEFAULT FALSE;
