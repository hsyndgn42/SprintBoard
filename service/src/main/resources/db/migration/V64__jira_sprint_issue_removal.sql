-- A task taken out of a sprint has to leave the Jira sprint too; the mark keeps that move queued
-- until Jira confirms it, so an outage does not leave the PBI stranded in the sprint.
ALTER TABLE jira_sprint_issue ADD COLUMN removed_at VARCHAR(40);
