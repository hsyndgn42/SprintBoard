-- Test-only Flyway callback. Tests seed rows with raw INSERTs written before teams existed; production
-- keeps tenant_id without a default so a forgotten team fails loudly. IF EXISTS keeps old-version migration tests working.
ALTER TABLE IF EXISTS sprint ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS backlog_item ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS roadmap_item ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS bau_template ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS backlog_request ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS retro_action ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS member ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS jira_defect_inbox ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS slack_inbox ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS slack_backlog_inbox ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS slack_overtime_inbox ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS slack_history_job ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS slack_history_checkpoint ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS slack_digest_run ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS slack_weekly_run ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS slack_receipt_reaction ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
ALTER TABLE IF EXISTS product_setting ALTER COLUMN IF EXISTS tenant_id SET DEFAULT 1;
