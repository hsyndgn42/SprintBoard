package com.sprintboard;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Supplier;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * Remembers lookups for the duration of one GET request. Report pages ask the same small
 * configuration questions hundreds of times, and over a remote database each repeat is a network
 * round trip. Only GET requests are memoized: they do not write, so the remembered answer cannot
 * go stale inside the request. Writes and background threads always hit the database.
 */
final class RequestMemo {
  private static final String KEY = RequestMemo.class.getName();
  private RequestMemo() {}

  static boolean active() {
    return RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes && "GET".equals(attributes.getRequest().getMethod());
  }

  @SuppressWarnings("unchecked")
  static <T> T get(String key, Supplier<T> load) {
    if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes)
        || !"GET".equals(attributes.getRequest().getMethod())) return load.get();
    // A request normally has one team, but code may switch teams with Tenant.run inside it.
    String scoped = (Tenant.present() ? Tenant.id() : "-") + "|" + key;
    var cache = (Map<String, Object>) attributes.getAttribute(KEY, RequestAttributes.SCOPE_REQUEST);
    if (cache == null) { cache = new HashMap<>(); attributes.setAttribute(KEY, cache, RequestAttributes.SCOPE_REQUEST); }
    if (cache.containsKey(scoped)) return (T) cache.get(scoped);
    T value = load.get();
    cache.put(scoped, value);
    return value;
  }
}