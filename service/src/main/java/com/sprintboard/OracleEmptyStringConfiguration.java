package com.sprintboard;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.CallableStatement;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.ResultSetMetaData;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.Set;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

/**
 * Oracle stores an empty string as NULL, while the application (written against H2) treats text columns as
 * never null. Reading NULL back as "" keeps every caller's isBlank()/equals() logic working unchanged.
 * Only columns that were NOT NULL in the original schema are converted; optional and outer-joined columns keep their NULL.
 */
@Configuration(proxyBeanMethods = false)
@Profile("oracle")
public class OracleEmptyStringConfiguration {
  static final Set<String> REQUIRED_TEXT = Set.of(
      "ACTION", "ACTIONS", "ACTOR", "APP_SECRET", "ASSIGNEE", "BACKLOG_CHANNEL_ID", "BACKLOG_PAGE_ID", "BACKLOG_TEMPLATE", "BASE_URL",
      "BASELINE_JSON", "BOARD_ID", "BOT_SECRET", "BUCKET_KEY", "CASE_FOUND_IN", "CATEGORY", "CHANNEL_ID", "CLOSED_AT", "CODE", "COMPLETED_UNTIL",
      "CREATED_AT", "CRITERIA", "DAYS_JSON", "DECISION_NOTE", "DECISIONS", "DEFECT_JQL", "DEFECT_KIND", "DEMO_NOTES", "DEPENDS_ON_ID", "DESCRIPTION", "DETAIL_JSON",
      "ENGAGEMENT", "ENTITY_ID", "ENTITY_TYPE", "ENVIRONMENT", "EXTERNAL_ID", "FETCHED_AT", "FIELD_DEFAULTS", "GOAL", "ID", "IMAGE_DATA", "IMPROVE",
      "ITEM_KIND", "JIRA_KEY", "JIRA_PRIORITY", "JIRA_SPRINT_ERROR", "JIRA_SPRINT_NAME", "JIRA_STATUS", "JIRA_USERNAME", "KIND", "LABEL",
      "LAST_ERROR", "LATEST", "LEAVE_TYPE", "LOCAL_ID", "LOCAL_KIND", "MEMBER_NAME", "MESSAGE", "MESSAGE_TS", "MODE", "NAME", "NEXT_AT", "NEXT_DUE",
      "NEXT_STEPS", "NOTE", "OCCURRED_AT", "OLDEST", "ORIGIN", "OVERTIME_ACCOUNTING", "OVERTIME_CHANNEL_ID", "PAGE_CURSOR", "PAGE_ID", "PAGE_LATEST",
      "PAGE_URL", "PARENT_PAGE_ID", "PARSED_JSON", "PASSWORD_HASH", "PAT_SECRET", "PAYLOAD_JSON", "PERIOD_END", "PERIOD_START", "PLACED_AT",
      "PLAN_CLASSIFICATION", "PLAN_ID", "PRECISION_LABEL", "PRIORITY", "PROD_DEFECT_JQL", "PROJECT_KEY", "PUBLISHED_AT", "PUBLISHED_BY", "RAW_TEXT", "REASON",
      "RECEIVED_AT", "REQUESTER", "RESERVE_TASK_ID", "ROLE", "SCOPE_KEY", "SCOPE_LABEL", "SEND_TIME", "SETTING_KEY", "SETTING_VALUE", "SEVERITY",
      "SOURCE", "SOURCE_KEY", "SPACE_KEY", "STAKEHOLDER_FEEDBACK", "STATE", "STATUS", "STATUS_NOTE", "SUMMARY", "TASK_CATEGORY", "TASK_JSON",
      "TC_TASK_ID", "TEAM_ID", "TEAM_ROLE", "TEMPLATE", "TITLE", "TRACKED_AT", "TYPE", "UPDATED_AT", "UPDATED_BY", "USER_ID", "USERNAME",
      "VERIFICATION", "VERIFICATION_NOTE", "WORK_KIND", "WORKED_WELL");

  @Bean
  static BeanPostProcessor emptyStringDataSource() {
    return new BeanPostProcessor() {
      @Override
      public Object postProcessAfterInitialization(Object bean, String name) {
        return bean instanceof DataSource source ? wrap(source) : bean;
      }
    };
  }

  static final ThreadLocal<int[]> QUERY_COUNT = ThreadLocal.withInitial(() -> new int[1]);
  static final ThreadLocal<java.util.Map<String, Integer>> QUERY_TEXT = ThreadLocal.withInitial(java.util.HashMap::new);
  /** Time spent inside JDBC calls and the calls slow enough to be a network round trip, so slow pages show whether the database link or the CPU is the bottleneck. */
  static final ThreadLocal<long[]> JDBC_NANOS = ThreadLocal.withInitial(() -> new long[1]);
  static final ThreadLocal<java.util.Map<String, Integer>> ROUND_TRIPS = ThreadLocal.withInitial(java.util.HashMap::new);
  private static final long ROUND_TRIP_NANOS = 3_000_000;

  private static Object timed(String type, Method method, Object target, Object[] args) throws Throwable {
    long started = System.nanoTime();
    try {
      return method.invoke(target, args);
    } catch (InvocationTargetException e) {
      throw e.getCause();
    } finally {
      long spent = System.nanoTime() - started;
      JDBC_NANOS.get()[0] += spent;
      if (spent >= ROUND_TRIP_NANOS) ROUND_TRIPS.get().merge(type + "." + method.getName(), 1, Integer::sum);
    }
  }

  private static void counted(String sql) {
    QUERY_COUNT.get()[0]++;
    QUERY_TEXT.get().merge(sql.length() > 140 ? sql.substring(0, 140) : sql, 1, Integer::sum);
    TableVersions.read(sql);
  }

  /** Logs how many statements each request sent: every one is a network round trip to the remote database. */
  @Bean
  org.springframework.boot.web.servlet.FilterRegistrationBean<org.springframework.web.filter.OncePerRequestFilter> queryTimingFilter() {
    var filter = new org.springframework.web.filter.OncePerRequestFilter() {
      @Override
      protected void doFilterInternal(jakarta.servlet.http.HttpServletRequest request, jakarta.servlet.http.HttpServletResponse response, jakarta.servlet.FilterChain chain)
          throws jakarta.servlet.ServletException, java.io.IOException {
        QUERY_COUNT.get()[0] = 0;
        QUERY_TEXT.get().clear();
        JDBC_NANOS.get()[0] = 0;
        ROUND_TRIPS.get().clear();
        long started = System.nanoTime();
        try {
          chain.doFilter(request, response);
        } finally {
          long ms = (System.nanoTime() - started) / 1_000_000;
          if (request.getRequestURI().startsWith("/api/") && (ms > 500 || QUERY_COUNT.get()[0] > 30))
            org.slf4j.LoggerFactory.getLogger("sprintboard.timing").warn("{} {} took {} ms with {} statements; {} ms in JDBC; slow JDBC calls {}", request.getMethod(), request.getRequestURI(), ms, QUERY_COUNT.get()[0],
                JDBC_NANOS.get()[0] / 1_000_000, ROUND_TRIPS.get());
          if (request.getRequestURI().startsWith("/api/") && QUERY_COUNT.get()[0] > 100)
            QUERY_TEXT.get().entrySet().stream().sorted(java.util.Map.Entry.<String, Integer>comparingByValue().reversed()).limit(8)
                .forEach(e -> org.slf4j.LoggerFactory.getLogger("sprintboard.timing").warn("  {}x {}", e.getValue(), e.getKey().replace('\n', ' ')));
        }
      }
    };
    return new org.springframework.boot.web.servlet.FilterRegistrationBean<>(filter);
  }

  /** Logs the database round-trip time at startup; page speed on Oracle is dominated by it. */
  @Bean
  org.springframework.boot.ApplicationRunner databaseLatencyProbe(DataSource dataSource) {
    return args -> {
      try (Connection c = dataSource.getConnection(); Statement s = c.createStatement()) {
        long best = Long.MAX_VALUE, total = 0;
        for (int i = 0; i < 10; i++) {
          long started = System.nanoTime();
          try (ResultSet rs = s.executeQuery("SELECT 1 FROM DUAL")) { rs.next(); }
          long spent = System.nanoTime() - started;
          best = Math.min(best, spent);
          total += spent;
        }
        org.slf4j.LoggerFactory.getLogger("sprintboard.timing").info("Database round trip: best {} ms, average {} ms", best / 1_000_000, total / 10 / 1_000_000);
      } catch (SQLException e) {
        org.slf4j.LoggerFactory.getLogger("sprintboard.timing").warn("Database round trip probe failed: {}", e.getMessage());
      }
    };
  }

  static DataSource wrap(DataSource source) {
    return proxy(DataSource.class, source, (method, args, result) -> result instanceof Connection c ? connection(c) : result, (method, args) -> {}, "DataSource");
  }

  private static Connection connection(Connection c) {
    // Tables written in the open transaction: they change again for readers once it commits or rolls back.
    Set<String> pending = new java.util.HashSet<>();
    Wrapper afterCall = (method, args, result) -> {
      String name = method.getName();
      if (name.equals("commit") || name.equals("rollback") || name.equals("close")) {
        TableVersions.changed(pending);
        pending.clear();
      }
      return statements(method, args, result, pending);
    };
    return proxy(Connection.class, c, afterCall, (method, args) -> {
      if (args != null && args.length > 0 && args[0] instanceof String sql
          && (method.getName().equals("prepareStatement") || method.getName().equals("prepareCall") || method.getName().equals("nativeSQL"))) {
        args[0] = oracleSql(sql);
        counted(sql);
      }
      // Oracle only offers READ COMMITTED and SERIALIZABLE. Read-only transactions get the snapshot they ask for; writers keep
      // READ COMMITTED because SERIALIZABLE fails with ORA-08177 on big inserts, and they already serialize through FOR UPDATE locks.
      if (method.getName().equals("setTransactionIsolation") && args[0] instanceof Integer level
          && (level == Connection.TRANSACTION_REPEATABLE_READ || level == Connection.TRANSACTION_SERIALIZABLE)) {
        args[0] = c.isReadOnly() ? Connection.TRANSACTION_SERIALIZABLE : Connection.TRANSACTION_READ_COMMITTED;
      }
    }, "Connection");
  }

  /**
   * Oracle 19c has no boolean type: flags are NUMBER(1), so the TRUE/FALSE keywords become 1/0 outside quotes.
   * A SELECT without any FROM needs the DUAL table there.
   */
  static String oracleSql(String sql) {
    var out = new StringBuilder(sql.length() + 10);
    int depth = 0;
    boolean from = false;
    boolean select = false;
    int whereAt = -1;
    int i = 0;
    while (i < sql.length()) {
      char ch = sql.charAt(i);
      if (ch == (char) 39 || ch == (char) 34) {
        int end = sql.indexOf(ch, i + 1);
        end = end < 0 ? sql.length() : end + 1;
        out.append(sql, i, end);
        i = end;
      } else if (Character.isLetter(ch) || ch == (char) 95) {
        int end = i;
        while (end < sql.length() && (Character.isLetterOrDigit(sql.charAt(end)) || sql.charAt(end) == (char) 95 || sql.charAt(end) == (char) 36)) end++;
        String word = sql.substring(i, end);
        if (depth == 0 && word.equalsIgnoreCase("SELECT")) select = true;
        if (depth == 0 && select && !from && whereAt < 0 && word.equalsIgnoreCase("WHERE")) whereAt = out.length();
        if (depth == 0 && select && word.equalsIgnoreCase("FROM")) from = true;
        out.append(word.equalsIgnoreCase("TRUE") ? "1" : word.equalsIgnoreCase("FALSE") ? "0" : word);
        i = end;
      } else {
        if (ch == (char) 40) depth++;
        if (ch == (char) 41) depth--;
        out.append(ch);
        i++;
      }
    }
    if (!select || from) return out.toString();
    return whereAt < 0 ? out + " FROM DUAL" : out.insert(whereAt, "FROM DUAL ").toString();
  }

  private interface Wrapper { Object apply(Method method, Object[] args, Object result); }
  private interface Before { void accept(Method method, Object[] args) throws SQLException; }

  private static Object statements(Method method, Object[] args, Object result, Set<String> pending) {
    String prepared = args != null && args.length > 0 && args[0] instanceof String sql ? sql : null;
    if (result instanceof CallableStatement s) return proxy(CallableStatement.class, s, tracked(prepared, pending), (m, a) -> {}, "Statement");
    if (result instanceof PreparedStatement s) return proxy(PreparedStatement.class, s, tracked(prepared, pending), (m, a) -> {}, "Statement");
    if (result instanceof Statement s) return proxy(Statement.class, s, tracked(null, pending), (m, a) -> {
      if (a != null && a.length > 0 && a[0] instanceof String sql && m.getName().startsWith("execute")) {
        a[0] = oracleSql(sql);
        counted(sql);
      }
    }, "Statement");
    return result;
  }

  /** Marks written tables as changed once a statement has run, and again when its transaction ends. */
  private static Wrapper tracked(String prepared, Set<String> pending) {
    return (method, args, result) -> {
      String name = method.getName();
      String sql = args != null && args.length > 0 && args[0] instanceof String text ? text : prepared;
      if (name.equals("addBatch") && sql != null) pending.addAll(TableVersions.written(sql));
      if (name.startsWith("execute")) {
        if (sql != null && !name.contains("Batch")) pending.addAll(TableVersions.written(sql));
        TableVersions.changed(pending);
      }
      return resultSets(method, args, result);
    };
  }

  private static Object resultSets(Method method, Object[] args, Object result) {
    return result instanceof ResultSet rs ? new TextResultSet(rs).proxy() : result;
  }

  @SuppressWarnings("unchecked")
  private static <T> T proxy(Class<T> type, T target, Wrapper wrapper, Before before, String label) {
    InvocationHandler handler = (self, method, args) -> {
      before.accept(method, args);
      return wrapper.apply(method, args, timed(label, method, target, args));
    };
    return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, handler);
  }

  private static final class TextResultSet {
    private final ResultSet rs;
    private String[] labels;
    private int[] types;
    private String[] typeNames;
    private int[] precisions;
    private int[] scales;

    TextResultSet(ResultSet rs) { this.rs = rs; }

    ResultSet proxy() {
      return (ResultSet) Proxy.newProxyInstance(ResultSet.class.getClassLoader(), new Class<?>[] {ResultSet.class}, (self, method, args) -> {
        Object value = timed("ResultSet", method, rs, args);
        if (method.getName().equals("getMetaData") && value instanceof ResultSetMetaData meta) return dateMetaData(meta);
        boolean single = args != null && args.length == 1;
        boolean read = (method.getName().equals("getString") || method.getName().equals("getObject")) && single;
        if (read && value == null) return emptyText(args[0]) ? "" : null;
        return read && method.getName().equals("getObject") && value != null ? h2Shape(args[0], value) : value;
      });
    }

    /** Oracle reports DATE as TIMESTAMP, which makes Spring read it back as a timestamp; H2 reports it as DATE. */
    private static ResultSetMetaData dateMetaData(ResultSetMetaData meta) {
      return (ResultSetMetaData) Proxy.newProxyInstance(ResultSetMetaData.class.getClassLoader(), new Class<?>[] {ResultSetMetaData.class}, (self, method, args) -> {
        Object value;
        try {
          value = method.invoke(meta, args);
        } catch (InvocationTargetException e) {
          throw e.getCause();
        }
        if (method.getName().equals("getColumnType") && value instanceof Integer type && type == Types.TIMESTAMP && "DATE".equals(meta.getColumnTypeName((Integer) args[0]))) return Types.DATE;
        if (method.getName().equals("getColumnClassName") && "DATE".equals(meta.getColumnTypeName((Integer) args[0]))) return "java.sql.Date";
        return value;
      });
    }

    /** getObject must hand back what H2 did: DATE as java.sql.Date, NUMBER(1) as Boolean, NUMBER(10) as Integer, NUMBER(19) as Long, FLOAT as Double, TIMESTAMP WITH TIME ZONE as OffsetDateTime. */
    private Object h2Shape(Object column, Object value) throws SQLException {
      describe();
      int index = column instanceof Integer i ? i : rs.findColumn((String) column);
      if (types[index] == -101 || types[index] == Types.TIMESTAMP_WITH_TIMEZONE) return rs.getObject(index, java.time.OffsetDateTime.class);
      if (value instanceof java.math.BigDecimal decimal && (types[index] == Types.FLOAT || types[index] == Types.DOUBLE)) return decimal.doubleValue();
      if (value instanceof java.sql.Timestamp ts && "DATE".equals(typeNames[index])) return new java.sql.Date(ts.getTime());
      if (value instanceof java.math.BigDecimal number && types[index] == Types.NUMERIC && scales[index] == 0) {
        if (precisions[index] == 1) return number.signum() != 0;
        if (precisions[index] == 10) return number.intValue();
        if (precisions[index] == 19) return number.longValue();
      }
      return value;
    }

    private void describe() throws SQLException {
      if (labels != null) return;
      ResultSetMetaData meta = rs.getMetaData();
      int count = meta.getColumnCount() + 1;
      labels = new String[count];
      types = new int[count];
      typeNames = new String[count];
      precisions = new int[count];
      scales = new int[count];
      for (int i = 1; i < count; i++) {
        labels[i] = meta.getColumnLabel(i).toUpperCase(java.util.Locale.ROOT);
        types[i] = meta.getColumnType(i);
        typeNames[i] = meta.getColumnTypeName(i);
        precisions[i] = meta.getPrecision(i);
        scales[i] = meta.getScale(i);
      }
    }

    private boolean emptyText(Object column) throws SQLException {
      describe();
      int index = column instanceof Integer i ? i : rs.findColumn((String) column);
      int type = types[index];
      boolean text = type == Types.VARCHAR || type == Types.NVARCHAR || type == Types.CHAR || type == Types.NCHAR || type == Types.CLOB || type == Types.NCLOB || type == Types.LONGVARCHAR;
      return text && REQUIRED_TEXT.contains(labels[index]);
    }
  }
}