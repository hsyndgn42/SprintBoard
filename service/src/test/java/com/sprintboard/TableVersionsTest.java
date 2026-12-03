package com.sprintboard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.junit.jupiter.api.Test;

class TableVersionsTest {
  @Test void namesTheTablesAStatementWrites() {
    assertEquals(Set.of("SPRINT_TASK"), TableVersions.written("UPDATE sprint_task SET status=? WHERE id=?"));
    assertEquals(Set.of("SPRINT_TASK"), TableVersions.written("  insert into SPRINT_TASK(id) values (?)"));
    assertEquals(Set.of("LEAVE_RECORD"), TableVersions.written("DELETE FROM leave_record WHERE id=?"));
    assertEquals(Set.of("TASK_BLOCKER"), TableVersions.written("MERGE INTO \"VIBEAPP\".\"TASK_BLOCKER\" t USING dual ON (t.task_id=?)"));
    assertEquals(Set.of(), TableVersions.written("SELECT * FROM sprint WHERE id=? FOR UPDATE"));
    assertEquals(Set.of(TableVersions.ALL), TableVersions.written("TRUNCATE TABLE sprint_task"));
  }

  @Test void recordsTablesReadWhileTracking() {
    TableVersions.startReading();
    TableVersions.read("SELECT s.*, (SELECT COUNT(*) FROM sprint_task t WHERE t.sprint_id=s.id) FROM sprint s LEFT JOIN member m ON m.id=s.owner");
    TableVersions.read("SELECT 1 FROM DUAL");
    assertEquals(Set.of("SPRINT", "SPRINT_TASK", "MEMBER"), TableVersions.stopReading());
  }

  @Test void answersStayValidUntilOneOfTheirTablesChanges() {
    long sequence = TableVersions.sequence();
    TableVersions.changed(Set.of("UNRELATED_TABLE_X"));
    assertTrue(TableVersions.unchangedSince(Set.of("READ_TABLE_Y"), sequence));
    TableVersions.changed(Set.of("READ_TABLE_Y"));
    assertFalse(TableVersions.unchangedSince(Set.of("READ_TABLE_Y"), sequence));
  }
}
