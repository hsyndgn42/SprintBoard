package com.sprintboard;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Arrays;
import org.springframework.jdbc.core.JdbcOperations;

/** SQL that H2 and Oracle both accept, where the two dialects differ in how they spell it. */
final class Sql {
  private Sql() {}

  /**
   * Insert-or-update by key. MERGE ... KEY is H2-only, and a standard MERGE needs a source query whose
   * bind types the two databases infer differently, so this updates first and inserts when nothing matched.
   * Arguments are the key values followed by the value-column values.
   */
  static void upsert(JdbcOperations jdbc, String table, String keyColumns, String valueColumns, Object... args) {
    String[] keys = keyColumns.split(",");
    String[] values = valueColumns.split(",");
    var set = new ArrayList<String>();
    for (String value : values) set.add(value + "=?");
    var where = new ArrayList<String>();
    for (String key : keys) where.add(key + "=?");

    var updateArgs = new ArrayList<Object>(Arrays.asList(args).subList(keys.length, args.length));
    updateArgs.addAll(Arrays.asList(args).subList(0, keys.length));
    int changed = jdbc.update("UPDATE " + table + " SET " + String.join(",", set) + " WHERE " + String.join(" AND ", where), updateArgs.toArray());
    if (changed > 0) return;
    String marks = String.join(",", Collections.nCopies(args.length, "?"));
    jdbc.update("INSERT INTO " + table + "(" + keyColumns + "," + valueColumns + ") VALUES(" + marks + ")", args);
  }
}