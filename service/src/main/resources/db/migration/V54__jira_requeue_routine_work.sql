-- Routine work used to be left without a subtask whenever the nominated person was not on the
-- assignment; those rows ended as settled, so they are queued once more under the new rule.
UPDATE jira_task_sync SET state='PENDING',attempts=0,next_attempt_at=NULL
WHERE state='DONE'
  AND task_id IN (SELECT id FROM sprint_task WHERE task_category='BAU' AND status<>'done')
  AND task_id NOT IN (SELECT task_id FROM jira_subtask_link);