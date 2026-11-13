-- Subtasks opened by hand in Jira are invisible to SprintBoard, so the first pass over a task
-- would open a second subtask for somebody who already has one. The flag records that Jira has
-- been asked what already hangs under the PBI, so that question costs one request per task.
ALTER TABLE jira_task_sync ADD COLUMN adopted BOOLEAN NOT NULL DEFAULT FALSE;
