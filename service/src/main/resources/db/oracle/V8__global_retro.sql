-- Retro is one ongoing team board with its own menu entry. retro_action.sprint_id is already
-- nullable here; it stays as history of where an action came from.

-- A single row holds the shared notes. Until it is first saved, the old per-sprint notes are shown merged.
-- Oracle stores '' as NULL, so the text columns are nullable and read as empty.
CREATE TABLE retro_board (
  id NUMBER(10) PRIMARY KEY,
  worked_well CLOB,
  improve CLOB,
  actions CLOB,
  updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
  CONSTRAINT retro_board_single CHECK (id = 1)
);
