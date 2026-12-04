package com.sprintboard;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.web.server.context.WebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.annotation.Profile;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Keeps the JSON of the heavy read pages ready in memory. Over a remote Oracle every page costs
 * hundreds of network round trips, while the data behind it changes rarely. Each answer remembers
 * the tables it was built from and is served again until one of them is written (see
 * {@link TableVersions}). After a write, answers that users opened recently are rebuilt in the
 * background, so the next visit is fast instead of paying the full price.
 */
@Component
@Profile("oracle")
class ReadModelCache extends OncePerRequestFilter implements ApplicationListener<WebServerInitializedEvent> {
  private static final Logger LOG = LoggerFactory.getLogger(ReadModelCache.class);
  static final String WARMUP_HEADER = "X-SprintBoard-Warmup";
  private static final ZoneId ZONE = ZoneId.of("Europe/Istanbul");
  // Only pages computed purely from the database; settings and integration status read live state.
  private static final Pattern CACHEABLE = Pattern.compile("/api/(overview|roadmap|backlog(/[^/]+/readiness)?|team(/[^/]+/(participation|capacity-policy))?"
      + "|sprints(/[^/]+(/(capacity|retro|retro/actions|review-team|closure-preview))?)?"
      + "|reports(/[a-z-]+)?|leaves|calendar|overtime(/(entries|balances))?|task-subtypes|bau-templates)");
  // A safety net for anything the table tracking cannot see, such as edits made directly in the database.
  private static final long MAX_AGE_MS = TimeUnit.MINUTES.toMillis(15);
  // Only pages someone looked at recently are rebuilt; this also bounds how long a refresh keeps a session alive.
  private static final long WARM_WINDOW_MS = TimeUnit.MINUTES.toMillis(15);
  private static final long MAX_BYTES = 64L * 1024 * 1024;

  private record Entry(byte[] body, String contentType, Set<String> tables, long sequence, long createdAt) {
    boolean valid() { return System.currentTimeMillis() - createdAt < MAX_AGE_MS && TableVersions.unchangedSince(tables, sequence); }
  }

  private static final class Slot {
    final String path;
    volatile Entry entry;
    volatile long lastAccess;
    volatile String cookie;
    Slot(String path) { this.path = path; }
  }

  private final ConcurrentHashMap<String, Slot> slots = new ConcurrentHashMap<>();
  private final ConcurrentHashMap<String, CompletableFuture<Entry>> running = new ConcurrentHashMap<>();
  private final ScheduledExecutorService warmer = Executors.newSingleThreadScheduledExecutor(r -> {
    Thread t = new Thread(r, "read-cache-warmup");
    t.setDaemon(true);
    return t;
  });
  private final AtomicBoolean warmScheduled = new AtomicBoolean();
  private final HttpClient loopback = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).connectTimeout(Duration.ofSeconds(5)).build();
  private volatile long lastChange;
  private volatile int port;

  ReadModelCache() {
    TableVersions.listen(tables -> {
      lastChange = System.currentTimeMillis();
      if (warmScheduled.compareAndSet(false, true)) warmer.schedule(this::warm, 2, TimeUnit.SECONDS);
    });
  }

  @Override
  public void onApplicationEvent(WebServerInitializedEvent event) { port = event.getWebServer().getPort(); }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain) throws ServletException, IOException {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    if (!"GET".equals(request.getMethod()) || !CACHEABLE.matcher(request.getRequestURI()).matches()
        || auth == null || !auth.isAuthenticated() || auth instanceof AnonymousAuthenticationToken) {
      chain.doFilter(request, response);
      return;
    }
    boolean warmup = "1".equals(request.getHeader(WARMUP_HEADER));
    String path = request.getRequestURI() + (request.getQueryString() == null ? "" : "?" + request.getQueryString());
    // Access was checked by Spring Security before this filter, but personal rows (leave, overtime, capacity)
    // differ per viewer, so each role/user keeps its own answers. Pages also depend on today's date.
    String key = LocalDate.now(ZONE) + " " + Viewer.scope(auth) + " " + path;
    Slot slot = slots.computeIfAbsent(key, k -> new Slot(path));
    if (!warmup) {
      slot.lastAccess = System.currentTimeMillis();
      if (request.getHeader("Cookie") != null) slot.cookie = request.getHeader("Cookie");
    }
    Entry cached = slot.entry;
    if (cached != null && cached.valid()) {
      write(response, cached);
      return;
    }
    // The UI often asks for the same page several times at once; build it once and share it.
    var mine = new CompletableFuture<Entry>();
    var other = running.putIfAbsent(key, mine);
    if (other != null) {
      Entry shared = null;
      try {
        shared = other.get(3, TimeUnit.MINUTES);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      } catch (Exception ignored) {
        // Fall through and build the answer ourselves.
      }
      if (shared != null) write(response, shared);
      else chain.doFilter(request, response);
      return;
    }
    Entry fresh = null;
    try {
      long sequence = TableVersions.sequence();
      var wrapper = new ContentCachingResponseWrapper(response);
      Set<String> tables;
      TableVersions.startReading();
      TableVersions.quiet(warmup);
      try {
        chain.doFilter(request, wrapper);
      } finally {
        tables = TableVersions.stopReading();
        TableVersions.quiet(false);
      }
      if (wrapper.getStatus() == 200 && wrapper.getContentType() != null && wrapper.getContentType().contains("json")) {
        fresh = new Entry(wrapper.getContentAsByteArray(), wrapper.getContentType(), Set.copyOf(tables), sequence, System.currentTimeMillis());
        // Something changed while the page was being built: hand it out once, but do not keep it.
        if (fresh.valid()) {
          slot.entry = fresh;
          trim();
        }
      }
      wrapper.copyBodyToResponse();
    } finally {
      mine.complete(fresh);
      running.remove(key, mine);
    }
  }

  private static void write(HttpServletResponse response, Entry entry) throws IOException {
    response.setStatus(200);
    response.setContentType(entry.contentType());
    response.setContentLength(entry.body().length);
    response.getOutputStream().write(entry.body());
  }

  private void trim() {
    String today = LocalDate.now(ZONE) + " ";
    slots.entrySet().removeIf(e -> !e.getKey().startsWith(today));
    long total = slots.values().stream().mapToLong(s -> s.entry == null ? 0 : s.entry.body().length).sum();
    if (total <= MAX_BYTES) return;
    for (var slot : slots.values().stream().sorted(Comparator.comparingLong(s -> s.lastAccess)).toList()) {
      if (total <= MAX_BYTES) break;
      Entry entry = slot.entry;
      if (entry == null) continue;
      slot.entry = null;
      total -= entry.body().length;
    }
  }

  /** Rebuilds recently viewed pages after writes have settled, using the viewer's own session. */
  private void warm() {
    if (System.currentTimeMillis() - lastChange < 1500) {
      warmer.schedule(this::warm, 1, TimeUnit.SECONDS);
      return;
    }
    warmScheduled.set(false);
    if (port <= 0) return;
    long now = System.currentTimeMillis();
    var due = slots.values().stream()
        .filter(s -> s.cookie != null && now - s.lastAccess < WARM_WINDOW_MS && (s.entry == null || !s.entry.valid()))
        .sorted(Comparator.comparingLong((Slot s) -> s.lastAccess).reversed())
        .limit(40)
        .toList();
    for (Slot slot : due) {
      if (slot.entry != null && slot.entry.valid()) continue;
      try {
        var request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + slot.path))
            .timeout(Duration.ofMinutes(3)).header("Cookie", slot.cookie).header(WARMUP_HEADER, "1").header("Accept", "application/json").GET().build();
        int status = loopback.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
        if (status == 401 || status == 403) slot.cookie = null;
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        return;
      } catch (Exception e) {
        LOG.debug("Read cache refresh of {} failed: {}", slot.path, e.getMessage());
      }
    }
  }
}
