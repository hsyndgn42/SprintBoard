package com.sprintboard;

import java.util.function.Supplier;

/**
 * The team the current work belongs to. Web requests get it from the session (see AccountSessionFilter);
 * background workers set it explicitly per team with {@link #run}. Every query on a team-owned table
 * filters by {@link #id()}, so a missing team fails loudly instead of reading or writing another team's rows.
 */
public final class Tenant {
  private static final ThreadLocal<Integer> CURRENT = new ThreadLocal<>();
  // Set only by the test launcher (TenantTestDefault) so the many single-team tests need no wiring.
  private static volatile Integer fallback;
  /** The pre-existing installation; it keeps its data, integrations and users after the upgrade. */
  public static final int DEFAULT = 1;

  private Tenant() {}

  public static int id() {
    Integer id = CURRENT.get();
    if (id == null) id = fallback;
    if (id == null) throw new IllegalStateException("Ekip seçili değil.");
    return id;
  }

  public static boolean present() { return CURRENT.get() != null || fallback != null; }

  static void fallbackForTests(Integer id) { fallback = id; }

  public static void run(int id, Runnable work) {
    call(id, () -> { work.run(); return null; });
  }

  public static <T> T call(int id, Supplier<T> work) {
    Integer previous = CURRENT.get();
    CURRENT.set(id);
    try { return work.get(); }
    finally { if (previous == null) CURRENT.remove(); else CURRENT.set(previous); }
  }

  /** Only for the request filter, which clears it in a finally block. */
  static void enter(Integer id) { if (id == null) CURRENT.remove(); else CURRENT.set(id); }
  static void leave() { CURRENT.remove(); }
}
