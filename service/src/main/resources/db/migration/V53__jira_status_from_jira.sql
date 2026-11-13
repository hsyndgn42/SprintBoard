-- Jira itself is now asked what state an issue is in, because its own subtasks count too and a
-- local flag could not see them. Nothing reads these columns any more.
ALTER TABLE jira_subtask_link DROP COLUMN closed;
ALTER TABLE jira_task_sync DROP COLUMN closed;
