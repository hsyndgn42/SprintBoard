package com.sprintboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/**
 * Fills a person's Jira timesheet for a whole sprint in one go.
 *
 * Jira records a worklog under whoever owns the token, so a shared token cannot log time for other
 * people. Each user therefore stores their own personal token and sends only their own time.
 *
 * The plan walks the sprint's working days (no weekends, holidays or the person's leave) and fills
 * each day up to the working-day length. Routine BAU work such as meetings happens every day, so it
 * is spread evenly first; other tasks are then laid down one after another, a task that does not fit
 * a day carrying over to the next. Hours already queued or sent are never planned again, so pressing
 * the button twice only adds what is missing.
 *
 * Sending happens in the background, one request per tick, because Jira allows about one request a
 * second and a sprint can need dozens of worklogs. Worklogs go through Tempo rather than Jira's own
 * worklog API, because the Jira API refuses past days and closed issues that Tempo still accepts.
 */
@Service
public class WorklogService {
  private static final Duration STUCK = Duration.ofMinutes(10);
  static final String TEMPO = "/rest/tempo-timesheets/4/worklogs", TEMPO_V3 = "/rest/tempo-timesheets/3/worklogs";
  // Both lookups are stable, so caching them halves the requests spent per worklog. Keys start with the team: each team has its own Jira.
  private final Map<String, String> workerKeys = new java.util.concurrent.ConcurrentHashMap<>();
  private final Map<String, Target> targets = new java.util.concurrent.ConcurrentHashMap<>();

  private final JdbcTemplate db; private final ObjectMapper mapper; private final JiraConfigStore configs;
  private final JiraSecretVault vault; private final JiraTransport transport; private final CollaborationService people;
  private final TeamService teams; private final Clock clock; private final boolean enabled;

  public WorklogService(JdbcTemplate db, ObjectMapper mapper, JiraConfigStore configs, JiraSecretVault vault, JiraTransport transport,
      CollaborationService people, TeamService teams, Clock clock, @Value("${sprintboard.jira.worker-enabled:true}") boolean enabled) {
    this.db = db; this.mapper = mapper; this.configs = configs; this.vault = vault; this.transport = transport;
    this.people = people; this.teams = teams; this.clock = clock; this.enabled = enabled;
  }

  private String baseUrl() {
    String url = Objects.toString(configs.load().baseUrl(), "");
    if (url.isBlank()) throw new IllegalArgumentException("Jira adresi tanımlı değil. Yöneticinin Ayarlar → Jira bölümünden adresi girmesi gerekiyor.");
    return url;
  }
  private Map<String, Object> me() {
    var me = people.identity(TaskActivity.actor());
    if (me.isEmpty()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Hesabınız etkin bir takım üyesine bağlı değil. Yöneticiyle görüşün.");
    return me;
  }

  // ---- personal token ----

  public Map<String, Object> tokenStatus() {
    var rows = db.queryForList("SELECT jira_name,display_name,updated_at FROM user_jira_token WHERE username=?", TaskActivity.actor());
    var out = new LinkedHashMap<String, Object>();
    out.put("configured", !rows.isEmpty());
    if (!rows.isEmpty()) {
      var r = rows.getFirst();
      out.put("jiraName", Objects.toString(r.get("JIRA_NAME"), "")); out.put("displayName", Objects.toString(r.get("DISPLAY_NAME"), "")); out.put("updatedAt", Objects.toString(r.get("UPDATED_AT"), ""));
    }
    return out;
  }

  @Transactional public Map<String, Object> saveToken(Map<String, Object> input) {
    String token = Objects.toString(input.get("token"), "").strip();
    if (token.isEmpty() || token.length() > 500 || token.chars().anyMatch(Character::isWhitespace)) throw new IllegalArgumentException("Geçerli bir Jira kişisel erişim tokenı girin.");
    var me = me();
    // Asking Jira who owns the token catches a pasted colleague's token before it logs time in their name.
    var myself = transport.get(baseUrl(), token, "/rest/api/2/myself", Map.of());
    String name = myself.path("name").asText(""), display = myself.path("displayName").asText("");
    if (name.isBlank()) throw new IllegalArgumentException("Jira token sahibini döndürmedi; tokenı kontrol edin.");
    String expected = Objects.toString(db.queryForObject("SELECT jira_username FROM member WHERE id=? AND tenant_id=?", String.class, me.get("memberId"), Tenant.id()), "").strip();
    if (!expected.isEmpty() && !expected.equalsIgnoreCase(name))
      throw new IllegalArgumentException("Bu token " + name + " kullanıcısına ait; takım üyenizde Jira kullanıcı adı " + expected + " olarak kayıtlı.");
    String secret = vault.encrypt(token), now = clock.instant().toString(), user = TaskActivity.actor();
    if (db.update("UPDATE user_jira_token SET token_secret=?,jira_name=?,display_name=?,updated_at=? WHERE username=?", secret, name, display, now, user) == 0)
      db.update("INSERT INTO user_jira_token(username,token_secret,jira_name,display_name,updated_at) VALUES(?,?,?,?,?)", user, secret, name, display, now);
    audit(user, "TOKEN_SAVED", Map.of("jiraName", name));
    return tokenStatus();
  }

  @Transactional public void deleteToken() {
    String user = TaskActivity.actor();
    if (db.update("DELETE FROM user_jira_token WHERE username=?", user) > 0) audit(user, "TOKEN_DELETED", Map.of());
  }

  // ---- planning ----

  record Task(String id, String title, String issueKey, boolean routine, int remaining) {}

  private static int quarters(double hours) { return (int) Math.round(hours * 4); }
  private static double hours(int quarters) { return quarters / 4.0; }

  /** The sprint's working days for this person, oldest first. */
  List<LocalDate> days(String sprintId, String memberId, LocalDate start, LocalDate end) {
    var schedule = new WorkScheduleService(db, mapper).forSprint(sprintId);
    var off = new HashSet<LocalDate>();
    for (var day : db.queryForList("SELECT day_date FROM non_working_day WHERE (tenant_id IS NULL OR tenant_id=?) AND (member_id IS NULL OR member_id=?) AND day_date BETWEEN ? AND ?", java.sql.Date.class, Tenant.id(), memberId, java.sql.Date.valueOf(start), java.sql.Date.valueOf(end)))
      off.add(day.toLocalDate());
    for (var leave : db.queryForList("SELECT start_on,end_on FROM leave_record WHERE member_id=? AND start_on IS NOT NULL AND end_on IS NOT NULL AND end_on>=? AND start_on<=?", memberId, java.sql.Date.valueOf(start), java.sql.Date.valueOf(end)))
      for (LocalDate d = date(leave.get("START_ON")); !d.isAfter(date(leave.get("END_ON"))); d = d.plusDays(1)) off.add(d);
    var days = new ArrayList<LocalDate>();
    for (LocalDate d = start; !d.isAfter(end); d = d.plusDays(1)) if (schedule.works(d) && !off.contains(d)) days.add(d);
    return days;
  }
  private static LocalDate date(Object value) {
    if (value instanceof java.sql.Date d) return d.toLocalDate();
    if (value instanceof java.sql.Timestamp t) return t.toLocalDateTime().toLocalDate();
    if (value instanceof LocalDateTime t) return t.toLocalDate();
    return LocalDate.parse(value.toString().substring(0, 10));
  }

  public Map<String, Object> plan(String sprintId) {
    var me = me();
    String memberId = me.get("memberId").toString(), warning = "";
    Map<LocalDate, Integer> elsewhere = Map.of();
    // The screen still shows a plan when Tempo cannot be read; sending insists on it.
    try {
      var found = loggedElsewhere(TaskActivity.actor(), sprintId, memberId);
      if (found == null) warning = "Tempo'ya daha önce girdiğiniz saatlerin hesaba katılması için kişisel Jira tokenınızı kaydedin.";
      else elsewhere = found;
    } catch (RuntimeException e) {
      warning = "Tempo'daki mevcut saatleriniz okunamadı (" + Objects.toString(e.getMessage(), "bilinmeyen hata") + "); gönderim bu okuma başarılı olana kadar yapılmaz.";
    }
    var out = plan(sprintId, memberId, elsewhere);
    out.put("tempoWarning", warning);
    return out;
  }

  Map<String, Object> plan(String sprintId, String memberId) { return plan(sprintId, memberId, Map.of()); }

  Map<String, Object> plan(String sprintId, String memberId, Map<LocalDate, Integer> elsewhere) {
    var sprints = db.queryForList("SELECT name,start_date,end_date FROM sprint WHERE id=? AND tenant_id=?", sprintId, Tenant.id());
    if (sprints.isEmpty()) throw new IllegalArgumentException("Sprint bulunamadı.");
    var sprint = sprints.getFirst();
    LocalDate start = date(sprint.get("START_DATE")), end = date(sprint.get("END_DATE"));
    var days = days(sprintId, memberId, start, end);
    int perDay = quarters(new WorkScheduleService(db, mapper).forSprint(sprintId).hoursPerDay());

    // Hours already queued or sent take their room on the day and count against the task. Time that
    // reached Tempo some other way (typed in by hand, or from another sprint) fills the day too.
    var free = new LinkedHashMap<LocalDate, Integer>();
    for (var d : days) free.put(d, Math.max(0, perDay - elsewhere.getOrDefault(d, 0)));
    var logged = new HashMap<String, Integer>();
    for (var row : db.queryForList("SELECT task_id,work_day,hours FROM worklog_entry WHERE member_id=? AND sprint_id=?", memberId, sprintId)) {
      int q = quarters(((Number) row.get("HOURS")).doubleValue());
      logged.merge(row.get("TASK_ID").toString(), q, Integer::sum);
      free.computeIfPresent(date(row.get("WORK_DAY")), (k, v) -> v - q);
    }

    var tasks = new ArrayList<Task>(); var skipped = new ArrayList<Map<String, Object>>();
    for (var row : db.queryForList("""
        SELECT t.id,t.title,t.task_category,t.status,a.estimated_hours,sl.jira_issue_key subtask_key,il.jira_issue_key pbi_key
        FROM assignment a JOIN sprint_task t ON t.id=a.task_id
        LEFT JOIN jira_subtask_link sl ON sl.task_id=t.id AND sl.member_id=a.member_id
        LEFT JOIN jira_issue_link il ON il.local_kind='backlog' AND il.local_id=t.backlog_id
        WHERE t.sprint_id=? AND a.member_id=? AND a.support_only=false AND t.work_kind<>'LEAVE' AND a.estimated_hours>0
        ORDER BY CASE WHEN t.task_category='BAU' THEN 0 ELSE 1 END,
                 CASE t.status WHEN 'done' THEN 0 WHEN 'undone' THEN 1 WHEN 'doing' THEN 2 ELSE 3 END,t.title,t.id""", sprintId, memberId)) {
      String id = row.get("ID").toString(), title = Objects.toString(row.get("TITLE"), "");
      // The person's own subtask carries their time; without a known one the PBI stands in and the sender swaps it for the person's subtask under it.
      String key = Objects.toString(row.get("SUBTASK_KEY"), "").strip();
      if (key.isEmpty()) key = Objects.toString(row.get("PBI_KEY"), "").strip();
      int remaining = quarters(((Number) row.get("ESTIMATED_HOURS")).doubleValue()) - logged.getOrDefault(id, 0);
      if (key.isEmpty()) { skipped.add(Map.of("taskId", id, "title", title, "reason", "Jira kaydı yok")); continue; }
      if (remaining <= 0) continue;
      tasks.add(new Task(id, title, key, "BAU".equals(row.get("TASK_CATEGORY")), remaining));
    }

    var cells = new LinkedHashMap<String, Map<LocalDate, Integer>>();
    var left = new HashMap<String, Integer>();
    for (var t : tasks) { cells.put(t.id(), new TreeMap<>()); left.put(t.id(), t.remaining()); }
    var open = days.stream().filter(d -> free.get(d) > 0).toList();
    // Routine work is spread evenly so a meeting slot appears on every day rather than all on day one.
    for (var t : tasks) {
      if (!t.routine() || open.isEmpty()) continue;
      int total = left.get(t.id()), base = total / open.size(), extra = total % open.size();
      for (int i = 0; i < open.size(); i++) {
        var d = open.get(i); int want = base + (i < extra ? 1 : 0), take = Math.min(want, free.get(d));
        if (take <= 0) continue;
        cells.get(t.id()).merge(d, take, Integer::sum); free.merge(d, -take, Integer::sum); left.merge(t.id(), -take, Integer::sum);
      }
    }
    for (var t : tasks) {
      for (var d : days) {
        int need = left.get(t.id()); if (need <= 0) break;
        int take = Math.min(need, free.get(d)); if (take <= 0) continue;
        cells.get(t.id()).merge(d, take, Integer::sum); free.merge(d, -take, Integer::sum); left.merge(t.id(), -take, Integer::sum);
      }
    }

    var rows = new ArrayList<Map<String, Object>>(); int planned = 0, unplaced = 0;
    for (var t : tasks) {
      var row = new LinkedHashMap<String, Object>();
      row.put("taskId", t.id()); row.put("title", t.title()); row.put("issueKey", t.issueKey()); row.put("routine", t.routine());
      var byDay = new LinkedHashMap<String, Double>();
      for (var e : cells.get(t.id()).entrySet()) { byDay.put(e.getKey().toString(), hours(e.getValue())); planned += e.getValue(); }
      row.put("cells", byDay); row.put("unplacedHours", hours(left.get(t.id()))); unplaced += left.get(t.id());
      rows.add(row);
    }
    var out = new LinkedHashMap<String, Object>();
    out.put("sprintId", sprintId); out.put("sprintName", sprint.get("NAME")); out.put("hoursPerDay", hours(perDay));
    out.put("days", days.stream().map(LocalDate::toString).toList());
    out.put("rows", rows); out.put("skipped", skipped);
    out.put("plannedHours", hours(planned)); out.put("unplacedHours", hours(unplaced));
    var other = new LinkedHashMap<String, Double>();
    for (var d : days) if (elsewhere.getOrDefault(d, 0) > 0) other.put(d.toString(), hours(elsewhere.get(d)));
    out.put("loggedElsewhere", other);
    out.put("entries", entries(sprintId, memberId));
    return out;
  }

  /**
   * Hours per working day that Tempo already holds for the person and this sprint's own entries do
   * not account for: time typed in by hand, logged from another sprint sharing a day, or anything
   * else. Returns null when the person has no token yet.
   */
  Map<LocalDate, Integer> loggedElsewhere(String user, String sprintId, String memberId) {
    var tokens = db.queryForList("SELECT token_secret,jira_name FROM user_jira_token WHERE username=?", user);
    if (tokens.isEmpty()) return null;
    var sprints = db.queryForList("SELECT start_date,end_date FROM sprint WHERE id=? AND tenant_id=?", sprintId, Tenant.id());
    if (sprints.isEmpty()) return Map.of();
    String from = date(sprints.getFirst().get("START_DATE")).toString(), to = date(sprints.getFirst().get("END_DATE")).toString();
    String base = baseUrl(), token = vault.decrypt(tokens.getFirst().get("TOKEN_SECRET").toString());
    var body = mapper.createObjectNode();
    body.put("from", from); body.put("to", to); body.putArray("worker").add(workerKey(base, token, user));
    com.fasterxml.jackson.databind.JsonNode found;
    try { found = transport.post(base, token, TEMPO + "/search", body); }
    catch (JiraTransport.Rejected notThere) {
      // Older Tempo servers only expose v3, which lists by login name instead.
      if (!Objects.toString(notThere.getMessage(), "").contains("bulunamadı")) throw notThere;
      found = transport.get(base, token, TEMPO_V3, Map.of("dateFrom", from, "dateTo", to, "username", Objects.toString(tokens.getFirst().get("JIRA_NAME"), "")));
    }
    if (found == null || !found.isArray()) throw new IllegalStateException("Tempo worklog listesi okunamadı.");
    // Our own sent rows of this sprint are already counted from the local table.
    var own = new HashSet<String>(db.queryForList("SELECT jira_worklog_id FROM worklog_entry WHERE member_id=? AND sprint_id=? AND status='SENT' AND jira_worklog_id IS NOT NULL", String.class, memberId, sprintId));
    var byDay = new HashMap<LocalDate, Integer>();
    for (var w : found) {
      String id = w.path("tempoWorklogId").asText(w.path("id").asText(""));
      String started = w.path("started").asText(w.path("dateStarted").asText(""));
      long seconds = w.path("timeSpentSeconds").asLong(0);
      if (started.length() < 10 || seconds <= 0 || (!id.isBlank() && own.contains(id))) continue;
      LocalDate day;
      try { day = LocalDate.parse(started.substring(0, 10)); } catch (DateTimeException e) { continue; }
      // Rounded up to the quarter hour, so a partly used quarter is never planned twice.
      byDay.merge(day, (int) ((seconds + 899) / 900), Integer::sum);
    }
    return byDay;
  }

  private List<Map<String, Object>> entries(String sprintId, String memberId) {
    return db.query("SELECT * FROM worklog_entry WHERE member_id=? AND sprint_id=? ORDER BY work_day,task_title,id", (r, n) -> {
      var e = new LinkedHashMap<String, Object>();
      e.put("id", r.getString("id")); e.put("taskId", r.getString("task_id")); e.put("title", r.getString("task_title")); e.put("issueKey", r.getString("issue_key"));
      e.put("day", r.getDate("work_day").toLocalDate().toString()); e.put("hours", r.getDouble("hours")); e.put("status", r.getString("status"));
      e.put("error", Objects.toString(r.getString("last_error"), ""));
      return e;
    }, memberId, sprintId);
  }

  @Transactional public Map<String, Object> submit(Map<String, Object> input) {
    String sprintId = Objects.toString(input.get("sprintId"), "");
    var me = me(); String memberId = me.get("memberId").toString(), user = TaskActivity.actor();
    if (db.queryForObject("SELECT COUNT(*) FROM user_jira_token WHERE username=?", Integer.class, user) == 0)
      throw new IllegalArgumentException("Önce kişisel Jira tokenınızı kaydedin.");
    Map<LocalDate, Integer> elsewhere;
    try { elsewhere = loggedElsewhere(user, sprintId, memberId); }
    catch (RuntimeException e) {
      throw new IllegalArgumentException("Tempo'daki mevcut saatleriniz okunamadı (" + Objects.toString(e.getMessage(), "bilinmeyen hata") + "). Günü 8 saatin üstüne taşımamak için gönderim yapılmadı; biraz sonra tekrar deneyin.");
    }
    // The member lock keeps two clicks from planning the same free hours twice.
    db.queryForList("SELECT id FROM member WHERE id=? AND tenant_id=? FOR UPDATE", memberId, Tenant.id());
    var plan = plan(sprintId, memberId, elsewhere == null ? Map.of() : elsewhere);
    int count = 0; String now = clock.instant().toString();
    for (var row : castRows(plan.get("rows"))) {
      @SuppressWarnings("unchecked") var byDay = (Map<String, Double>) row.get("cells");
      for (var cell : byDay.entrySet()) {
        db.update("INSERT INTO worklog_entry(id,sprint_id,task_id,member_id,username,task_title,issue_key,work_day,hours,status,created_at) VALUES(?,?,?,?,?,?,?,?,?,'PENDING',?)",
            "wl-" + UUID.randomUUID(), sprintId, row.get("taskId"), memberId, user, cut(row.get("title").toString(), 300), row.get("issueKey"), java.sql.Date.valueOf(cell.getKey()), cell.getValue(), now);
        count++;
      }
    }
    if (count == 0) throw new IllegalArgumentException("Gönderilecek yeni worklog yok; sprintin saatleri zaten sıraya alınmış veya gönderilmiş.");
    audit(user, "QUEUED", Map.of("sprintId", sprintId, "entries", count, "hours", plan.get("plannedHours")));
    return Map.of("queued", count, "hours", plan.get("plannedHours"));
  }
  @SuppressWarnings("unchecked") private static List<Map<String, Object>> castRows(Object rows) { return (List<Map<String, Object>>) rows; }

  @Transactional public Map<String, Object> retry(Map<String, Object> input) {
    var me = me();
    int n = db.update("UPDATE worklog_entry SET status='PENDING',last_error=NULL WHERE member_id=? AND sprint_id=? AND status='FAILED'", me.get("memberId"), Objects.toString(input.get("sprintId"), ""));
    return Map.of("requeued", n);
  }

  /** Only what has not reached Jira can be dropped here; sent worklogs are corrected in Jira. */
  @Transactional public Map<String, Object> cancel(Map<String, Object> input) {
    var me = me();
    int n = db.update("DELETE FROM worklog_entry WHERE member_id=? AND sprint_id=? AND status IN ('PENDING','FAILED')", me.get("memberId"), Objects.toString(input.get("sprintId"), ""));
    return Map.of("cancelled", n);
  }

  // ---- sending ----

  /** Each active team sends one worklog per tick through its own Jira; a failing team never holds up the rest. */
  @Scheduled(fixedDelay = 1500, initialDelay = 25000) public void scheduled() {
    if (!enabled) return;
    for (int team : teams.activeIds())
      Tenant.run(team, () -> { try { sendNext(); } catch (RuntimeException ignored) { /* the row keeps its own error state */ } });
  }

  /** Worklog rows carry no team; they belong to the team of their sprint. */
  private static final String TEAM_ROWS = " AND sprint_id IN (SELECT id FROM sprint WHERE tenant_id=?)";

  /** Sends one queued worklog of the current team; returns false when nothing was waiting. */
  synchronized boolean sendNext() {
    int team = Tenant.id();
    // A crash between claiming and recording leaves the outcome unknown; the person checks Jira and retries.
    db.update("UPDATE worklog_entry SET status='FAILED',last_error=? WHERE status='SENDING' AND attempted_at<?" + TEAM_ROWS,
        "Gönderim yarıda kaldı; Jira'da kaydın oluşup oluşmadığını kontrol edip gerekirse tekrar deneyin.", clock.instant().minus(STUCK).toString(), team);
    var due = db.queryForList("SELECT id,username,issue_key,work_day,hours,task_title,task_id FROM worklog_entry WHERE status='PENDING'" + TEAM_ROWS + " ORDER BY created_at,work_day,id FETCH FIRST 1 ROWS ONLY", team);
    if (due.isEmpty()) return false;
    var row = due.getFirst(); String id = row.get("ID").toString(), user = row.get("USERNAME").toString();
    // Claiming first means a second application instance never sends the same row.
    if (db.update("UPDATE worklog_entry SET status='SENDING',attempted_at=? WHERE id=? AND status='PENDING'", clock.instant().toString(), id) == 0) return true;
    var tokens = db.queryForList("SELECT t.token_secret FROM user_jira_token t JOIN app_user u ON u.username=t.username AND u.tenant_id=? WHERE t.username=?", String.class, team, user);
    if (tokens.isEmpty()) { failUser(user, "Kişisel Jira tokenı yok; Worklog ekranından kaydedip tekrar deneyin."); return true; }
    String issueKey = row.get("ISSUE_KEY").toString();
    try {
      String base = baseUrl(), token = vault.decrypt(tokens.getFirst()), day = date(row.get("WORK_DAY")).toString();
      var target = target(base, token, user, issueKey, Objects.toString(row.get("TASK_ID"), ""));
      if (!target.key().equals(issueKey)) {
        // Show the subtask that really carries the time, for this row and the rest of the same task.
        db.update("UPDATE worklog_entry SET issue_key=? WHERE username=? AND issue_key=? AND status IN ('PENDING','SENDING','FAILED')" + TEAM_ROWS, target.key(), user, issueKey, team);
        issueKey = target.key();
      }
      var body = mapper.createObjectNode();
      body.put("worker", workerKey(base, token, user));
      // Tempo wants the numeric issue id; the key makes its server answer 500.
      body.put("originTaskId", target.id());
      body.put("started", day);
      body.put("endDate", day);
      body.put("timeSpentSeconds", Math.round(((Number) row.get("HOURS")).doubleValue() * 3600));
      body.put("comment", "SprintBoard: " + cut(Objects.toString(row.get("TASK_TITLE"), ""), 200));
      com.fasterxml.jackson.databind.JsonNode result;
      try { result = transport.post(base, token, TEMPO, body); }
      catch (JiraTransport.Rejected notThere) {
        // Older Tempo servers only expose v3.
        if (!Objects.toString(notThere.getMessage(), "").contains("bulunamadı")) throw notThere;
        result = transport.post(base, token, TEMPO_V3, body);
      }
      var created = result.isArray() && !result.isEmpty() ? result.get(0) : result;
      String worklogId = created.path("tempoWorklogId").asText(created.path("id").asText(""));
      db.update("UPDATE worklog_entry SET status='SENT',jira_worklog_id=?,sent_at=?,last_error=NULL WHERE id=?", worklogId, clock.instant().toString(), id);
    } catch (JiraTransport.RateLimited wait) {
      db.update("UPDATE worklog_entry SET status='PENDING' WHERE id=?", id);
    } catch (RuntimeException failure) {
      String message = Objects.toString(failure.getMessage(), "Bilinmeyen hata");
      // A rejected token fails every other row of that person too, instead of one request per row.
      if (message.contains("tokenı geçersiz")) failUser(user, "Kişisel Jira tokenınız geçersiz veya süresi dolmuş. Worklog ekranından yenileyip tekrar deneyin.");
      // Permission refusals hold for the whole issue, so the remaining days of it would fail the same way.
      else if (message.contains("yetki vermedi") || message.contains("alt görev yok") || message.toLowerCase(Locale.ROOT).contains("permission"))
        db.update("UPDATE worklog_entry SET status='FAILED',last_error=? WHERE username=? AND issue_key=? AND status IN ('PENDING','SENDING')" + TEAM_ROWS,
            cut(message, 900), user, issueKey, team);
      else db.update("UPDATE worklog_entry SET status='FAILED',last_error=? WHERE id=?", cut(message, 900), id);
    }
    return true;
  }
  /** Tempo names the worker by Jira user key, which differs from the login name on newer servers. */
  private String workerKey(String base, String token, String user) {
    String cacheKey = Tenant.id() + "|" + user;
    var cached = workerKeys.get(cacheKey);
    if (cached != null) return cached;
    var me = transport.get(base, token, "/rest/api/2/myself", Map.of());
    String key = me.path("key").asText(me.path("name").asText(""));
    if (key.isBlank()) throw new IllegalStateException("Jira kullanıcı anahtarı okunamadı.");
    workerKeys.put(cacheKey, key);
    return key;
  }
  record Target(String key, long id) {}
  /**
   * Picks the issue that accepts the time. Jira refuses worklogs on a PBI and only takes them on the
   * person's subtask, so a PBI is swapped for the subtask under it that is assigned to the token owner.
   * Routine BAU work has a single subtask kept by one nominated person, so everybody else's hours go
   * onto that one; Tempo still records them under the person who worked them.
   */
  private Target target(String base, String token, String user, String issueKey, String taskId) {
    String cacheKey = Tenant.id() + "|" + user + "|" + issueKey;
    var cached = targets.get(cacheKey);
    if (cached != null) return cached;
    var issue = transport.get(base, token, "/rest/api/2/issue/" + issueKey, Map.of("fields", "issuetype"));
    long id = issue.path("id").asLong(0);
    if (id <= 0) throw new IllegalStateException(issueKey + " için Jira iş numarası okunamadı.");
    Target found = new Target(issueKey, id);
    if (!issue.path("fields").path("issuetype").path("subtask").asBoolean(false)) {
      var hits = transport.get(base, token, "/rest/api/2/search", Map.of(
          "jql", "parent = " + issueKey + " AND assignee = currentUser() ORDER BY created ASC", "fields", "summary", "maxResults", "1")).path("issues");
      if (!hits.isEmpty() && hits.get(0).path("id").asLong(0) > 0) found = new Target(hits.get(0).path("key").asText(), hits.get(0).path("id").asLong());
      else {
        var shared = routineSubtask(base, token, issueKey, taskId);
        if (shared == null)
          throw new IllegalStateException(issueKey + " altında size atanmış alt görev yok; Jira PBI'a worklog kabul etmiyor. Jira'da kendinize alt görev açıp tekrar deneyin.");
        found = shared;
      }
    }
    targets.put(cacheKey, found);
    return found;
  }
  /**
   * The BAU keeper's subtask of a routine task, or null when the task is not BAU or nothing hangs
   * under it. A subtask opened by hand (older sprints) is found in Jira when SprintBoard has none recorded.
   */
  private Target routineSubtask(String base, String token, String issueKey, String taskId) {
    if (db.queryForObject("SELECT COUNT(*) FROM sprint_task WHERE id=? AND task_category='BAU'", Integer.class, taskId) == 0) return null;
    var rows = db.queryForList("SELECT jira_issue_key,jira_issue_id FROM jira_subtask_link WHERE task_id=? AND jira_issue_id IS NOT NULL ORDER BY created_at", taskId);
    if (!rows.isEmpty()) {
      long subtaskId = rows.getFirst().get("JIRA_ISSUE_ID") instanceof Number n ? n.longValue() : 0;
      String key = Objects.toString(rows.getFirst().get("JIRA_ISSUE_KEY"), "");
      if (subtaskId > 0 && !key.isBlank()) return new Target(key, subtaskId);
    }
    var hits = transport.get(base, token, "/rest/api/2/search", Map.of(
        "jql", "parent = " + issueKey + " ORDER BY created ASC", "fields", "summary", "maxResults", "1")).path("issues");
    return !hits.isEmpty() && hits.get(0).path("id").asLong(0) > 0 ? new Target(hits.get(0).path("key").asText(), hits.get(0).path("id").asLong()) : null;
  }
  private void failUser(String user, String message) {
    db.update("UPDATE worklog_entry SET status='FAILED',last_error=? WHERE username=? AND status IN ('PENDING','SENDING')" + TEAM_ROWS, message, user, Tenant.id());
  }

  private void audit(String user, String action, Map<String, ?> detail) {
    var d = new LinkedHashMap<String, Object>(detail); d.put("actor", user);
    try { db.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json,tenant_id) VALUES(CURRENT_TIMESTAMP,'worklog',?,?,?,?)", user, action, mapper.writeValueAsString(d), Tenant.present() ? Tenant.id() : null); }
    catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("İşlem günlüğü kaydedilemedi.", e); }
  }
  private static String cut(String text, int max) { return text.length() > max ? text.substring(0, max) : text; }

  @RestController @RequestMapping("/api/self")
  static class Controller {
    private final WorklogService service;
    Controller(WorklogService service) { this.service = service; }
    @GetMapping("/jira-token") public Object token() { return service.tokenStatus(); }
    @PutMapping("/jira-token") public Object saveToken(@RequestBody Map<String, Object> body) { return service.saveToken(body); }
    @DeleteMapping("/jira-token") public org.springframework.http.ResponseEntity<Void> deleteToken() { service.deleteToken(); return org.springframework.http.ResponseEntity.noContent().build(); }
    @GetMapping("/worklog/plan") public Object plan(@RequestParam String sprintId) { return service.plan(sprintId); }
    @PostMapping("/worklog/submit") public Object submit(@RequestBody Map<String, Object> body) { return service.submit(body); }
    @PostMapping("/worklog/retry") public Object retry(@RequestBody Map<String, Object> body) { return service.retry(body); }
    @PostMapping("/worklog/cancel") public Object cancel(@RequestBody Map<String, Object> body) { return service.cancel(body); }
  }
}
