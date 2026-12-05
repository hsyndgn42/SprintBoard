-- Retro is one ongoing team board with its own menu entry; actions no longer belong to a sprint.
-- Existing sprint_id values stay as history of where an action came from.
ALTER TABLE retro_action ALTER COLUMN sprint_id SET NULL;

-- Text columns are nullable because Oracle exports '' as NULL and backups are checked against this schema.
-- A single row holds the shared notes. Until it is first saved, the old per-sprint notes are shown merged.
CREATE TABLE retro_board (
  id INTEGER PRIMARY KEY CHECK(id = 1),
  worked_well CLOB DEFAULT '',
  improve CLOB DEFAULT '',
  actions CLOB DEFAULT '',
  updated_at TIMESTAMP WITH TIME ZONE NOT NULL
);
