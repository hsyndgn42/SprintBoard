package com.sprintboard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** Only admins change the backlog, yet team members are the ones who spot new work.
 *  A request keeps their wording intact until an admin sizes it and turns it into a
 *  backlog item, the same way Slack backlog requests are approved. */
@Service
public class BacklogRequestService {
  private static final int PAGE = 20;
  private final JdbcTemplate db; private final ObjectMapper mapper; private final WorkspaceService workspace;

  public BacklogRequestService(JdbcTemplate db, ObjectMapper mapper, WorkspaceService workspace) {
    this.db = db; this.mapper = mapper; this.workspace = workspace;
  }

  private static String text(Map<String, ?> input, String key) { return SlackDefectParser.safe(Objects.toString(input.get(key), "")).strip(); }
  private static String bounded(Map<String, ?> input, String key, String label, int max) {
    String value = text(input, key);
    if (value.isBlank() || value.length() > max) throw new IllegalArgumentException(label + " en fazla " + max + " karakter olmalı ve boş bırakılamaz.");
    return value;
  }
  private static boolean admin() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return auth != null && auth.getAuthorities().stream().anyMatch(a -> a.getAuthority().equals("ROLE_ADMIN"));
  }
  private static String category(Map<String, ?> input) {
    String value = text(input, "taskCategory");
    if (!SlackBacklogParser.CATEGORIES.contains(value)) throw new IllegalArgumentException("İş tipi geçersiz; defect ve izinler kendi akışlarından girilmelidir.");
    return value;
  }
  private String roadmap(Map<String, ?> input) {
    String value = text(input, "roadmapId");
    if (!value.isBlank() && db.queryForObject("SELECT COUNT(*) FROM roadmap_item WHERE id=? AND tenant_id=?", Integer.class, value, Tenant.id()) != 1)
      throw new IllegalArgumentException("Roadmap hedefi bulunamadı.");
    return value;
  }

  @Transactional public Map<String, Object> create(Map<String, Object> input) {
    String id = text(input, "requestId");
    try { UUID.fromString(id); } catch (Exception e) { throw new IllegalArgumentException("Talep anahtarı geçersiz."); }
    String title = bounded(input, "title", "Başlık", 300), description = bounded(input, "description", "Açıklama", 8000), category = category(input), roadmap = roadmap(input);
    String actor = TaskActivity.actor();
    var existing = db.queryForList("SELECT requester,title FROM backlog_request WHERE id=? AND tenant_id=?", id, Tenant.id());
    if (!existing.isEmpty()) {
      // A retried submit returns the stored request instead of creating a duplicate.
      var row = existing.getFirst();
      if (!actor.equals(row.get("REQUESTER")) || !title.equals(row.get("TITLE"))) throw new IllegalArgumentException("Talep anahtarı başka bir kayıt için kullanılmış.");
      return Map.of("id", id);
    }
    db.update("INSERT INTO backlog_request(id,requester,title,description,task_category,roadmap_id,created_at,status,tenant_id) VALUES(?,?,?,?,?,?,?,'PENDING',?)",
        id, actor, title, description, category, roadmap.isBlank() ? null : roadmap, Instant.now().toString(), Tenant.id());
    audit(id, "REQUESTED", Map.of("title", title, "taskCategory", category));
    return Map.of("id", id);
  }

  public Map<String, Object> list(String filter, int page) {
    if (!Set.of("PENDING", "APPROVED", "REJECTED", "ALL").contains(filter) || page < 0 || page > 100000) throw new IllegalArgumentException("Geçersiz talep filtresi.");
    var where = new ArrayList<String>(List.of("r.tenant_id=?")); var args = new ArrayList<Object>(List.of(Tenant.id()));
    if (!filter.equals("ALL")) { where.add("r.status=?"); args.add(filter); }
    // Users only follow their own requests; the admin queue shows everyone's.
    if (!admin()) { where.add("r.requester=?"); args.add(TaskActivity.actor()); }
    String clause = where.isEmpty() ? "" : " WHERE " + String.join(" AND ", where);
    var pageArgs = new ArrayList<>(args); pageArgs.add(page * PAGE);
    var items = db.query("SELECT r.*,m.name requester_name,i.title roadmap_title FROM backlog_request r LEFT JOIN app_user u ON u.username=r.requester LEFT JOIN member m ON m.id=u.member_id LEFT JOIN roadmap_item i ON i.id=r.roadmap_id"
        + clause + " ORDER BY r.created_at DESC,r.id OFFSET ? ROWS FETCH NEXT " + PAGE + " ROWS ONLY", (r, n) -> {
      var out = new LinkedHashMap<String, Object>();
      for (String[] k : new String[][]{{"id","id"},{"requester","requester"},{"requesterName","requester_name"},{"title","title"},{"description","description"},{"taskCategory","task_category"},{"roadmapId","roadmap_id"},{"roadmapTitle","roadmap_title"},{"createdAt","created_at"},{"status","status"},{"decidedAt","decided_at"},{"decidedBy","decided_by"},{"decisionNote","decision_note"},{"backlogId","backlog_id"}})
        out.put(k[0], Objects.toString(r.getString(k[1]), ""));
      return out;
    }, pageArgs.toArray());
    int total = db.queryForObject("SELECT COUNT(*) FROM backlog_request r" + clause, Integer.class, args.toArray());
    int pending = admin() ? db.queryForObject("SELECT COUNT(*) FROM backlog_request WHERE status='PENDING' AND tenant_id=?", Integer.class, Tenant.id())
        : db.queryForObject("SELECT COUNT(*) FROM backlog_request WHERE status='PENDING' AND requester=? AND tenant_id=?", Integer.class, TaskActivity.actor(), Tenant.id());
    return Map.of("items", items, "total", total, "pending", pending);
  }

  @Transactional public Map<String, Object> decide(String id, Map<String, Object> input) {
    if (!admin()) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Yönetici yetkisi gerekli.");
    var rows = db.queryForList("SELECT status FROM backlog_request WHERE id=? AND tenant_id=? FOR UPDATE", id, Tenant.id());
    if (rows.isEmpty()) throw new IllegalArgumentException("Talep bulunamadı.");
    if (!"PENDING".equals(rows.getFirst().get("STATUS"))) throw new IllegalArgumentException("Bu talep zaten sonuçlandırılmış; listeyi yenileyin.");
    String action = text(input, "action"), note = text(input, "note"), backlog = "";
    if (note.length() > 1000) throw new IllegalArgumentException("Karar notu en fazla 1.000 karakter.");
    if (action.equals("APPROVE")) {
      String title = bounded(input, "title", "Başlık", 300), description = bounded(input, "description", "Açıklama", 8000), category = category(input), subtype = text(input, "taskSubtype");
      if (subtype.equals("LEAVE")) throw new IllegalArgumentException("İzinler kendi akışından girilmelidir.");
      Object raw = input.getOrDefault("estimatedHours", 0);
      if (!(raw instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() < 0 || n.doubleValue() > 10000) throw new IllegalArgumentException("Efor 0–10.000 saat olmalı.");
      var draft = new LinkedHashMap<String, Object>();
      draft.put("title", title); draft.put("criteria", title + "\n\n" + description); draft.put("taskCategory", category); draft.put("taskSubtype", subtype);
      draft.put("size", input.get("size")); draft.put("storyPoints", input.get("storyPoints")); draft.put("estimatedHours", n.doubleValue()); draft.put("roadmapId", roadmap(input));
      backlog = workspace.createBacklog(draft).get("id").toString();
    } else if (!action.equals("REJECT")) throw new IllegalArgumentException("Karar APPROVE veya REJECT olmalı.");
    else if (note.isBlank()) throw new IllegalArgumentException("Reddederken gerekçe yazın; talep sahibi bu notu görür.");
    String state = action.equals("APPROVE") ? "APPROVED" : "REJECTED";
    db.update("UPDATE backlog_request SET status=?,decided_at=?,decided_by=?,decision_note=?,backlog_id=? WHERE id=?",
        state, Instant.now().toString(), TaskActivity.actor(), note, backlog.isBlank() ? null : backlog, id);
    audit(id, state, Map.of("note", note, "backlogId", backlog));
    return Map.of("status", state, "backlogId", backlog);
  }

  private void audit(String id, String action, Map<String, ?> details) {
    var detail = new LinkedHashMap<String, Object>(details); detail.put("actor", TaskActivity.actor());
    try {
      db.update("INSERT INTO audit_event(occurred_at,entity_type,entity_id,action,detail_json,tenant_id) VALUES(CURRENT_TIMESTAMP,'backlog-request',?,?,?,?)", id, action, mapper.writeValueAsString(detail), Tenant.id());
    } catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("İşlem günlüğü kaydedilemedi.", e); }
  }

  @RestController @RequestMapping("/api")
  static class Controller {
    private final BacklogRequestService service;
    Controller(BacklogRequestService service) { this.service = service; }
    @GetMapping("/self/backlog-requests") public Object list(@RequestParam(defaultValue = "PENDING") String filter, @RequestParam(defaultValue = "0") int page) { return service.list(filter, page); }
    @PostMapping("/self/backlog-requests") public Object create(@RequestBody Map<String, Object> body) { return service.create(body); }
    @PostMapping("/admin/backlog-requests/{id}/decision") public Object decide(@PathVariable String id, @RequestBody Map<String, Object> body) { return service.decide(id, body); }
  }
}
