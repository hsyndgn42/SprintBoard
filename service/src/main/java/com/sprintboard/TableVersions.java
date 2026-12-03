package com.sprintboard;

import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Remembers when each table last changed, as seen through the application's own JDBC connections.
 * Cached read models record which tables they read and stay valid until one of those tables is
 * written. Statements that cannot be attributed to a table invalidate everything, so a parsing gap
 * costs speed, never correctness. Writes made by other processes are invisible here, which is why
 * only one application instance may use a database.
 */
final class TableVersions {
  static final String ALL = "*";
  private static final AtomicLong SEQUENCE = new AtomicLong();
  private static final ConcurrentHashMap<String, Long> LAST_CHANGE = new ConcurrentHashMap<>();
  private static final ThreadLocal<Set<String>> READS = new ThreadLocal<>();
  private static final ThreadLocal<Boolean> QUIET = ThreadLocal.withInitial(() -> false);
  private static volatile Consumer<Set<String>> listener = tables -> {};

  private static final String NAME = "(\"?[A-Za-z_][\\w$#]*\"?(?:\\.\"?[A-Za-z_][\\w$#]*\"?)?)";
  private static final Pattern READ = Pattern.compile("(?i)\\b(?:FROM|JOIN)\\s+" + NAME);
  private static final Pattern WRITE = Pattern.compile("(?is)^\\s*(?:INSERT\\s+INTO|UPDATE|DELETE(?:\\s+FROM)?|MERGE\\s+INTO)\\s+" + NAME);
  private static final Pattern NO_WRITE = Pattern.compile("(?is)^\\s*(?:SELECT|WITH|VALUES|ALTER\\s+SESSION|SET\\s|COMMIT|ROLLBACK|SAVEPOINT|RELEASE)\\b.*");

  private TableVersions() {}

  static long sequence() { return SEQUENCE.get(); }

  static boolean unchangedSince(Set<String> tables, long sequence) {
    if (LAST_CHANGE.getOrDefault(ALL, 0L) > sequence) return false;
    for (String table : tables) if (LAST_CHANGE.getOrDefault(table, 0L) > sequence) return false;
    return true;
  }

  static void listen(Consumer<Set<String>> changes) { listener = changes; }

  /** Writes made while quiet still invalidate caches but do not ask for a background refresh (the refresh itself may write). */
  static void quiet(boolean on) { QUIET.set(on); }

  static void startReading() { READS.set(new HashSet<>()); }

  static Set<String> stopReading() {
    Set<String> tables = READS.get();
    READS.remove();
    return tables == null ? Set.of() : tables;
  }

  static void read(String sql) {
    Set<String> tables = READS.get();
    if (tables == null) return;
    Matcher matcher = READ.matcher(sql);
    while (matcher.find()) {
      String table = normalize(matcher.group(1));
      if (!table.equals("DUAL")) tables.add(table);
    }
  }

  /** Tables a statement may change; ALL when it is not a plain read and its target cannot be named. */
  static Set<String> written(String sql) {
    Matcher matcher = WRITE.matcher(sql);
    if (matcher.find()) return Set.of(normalize(matcher.group(1)));
    return NO_WRITE.matcher(sql).matches() ? Set.of() : Set.of(ALL);
  }

  static void changed(Collection<String> tables) {
    if (tables.isEmpty()) return;
    long sequence = SEQUENCE.incrementAndGet();
    for (String table : tables) LAST_CHANGE.merge(table, sequence, Math::max);
    if (!QUIET.get()) listener.accept(Set.copyOf(tables));
  }

  private static String normalize(String name) {
    String bare = name.replace("\"", "");
    return bare.substring(bare.lastIndexOf('.') + 1).toUpperCase(Locale.ROOT);
  }
}
