package com.sprintboard;

import java.io.IOException;
import java.util.Set;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Registered only in the security chain, before CSRF and authorization checks. Besides revoking stale
 * sessions it decides the request's team ({@link Tenant}) and holds back accounts that must change their password.
 */
final class AccountSessionFilter extends OncePerRequestFilter {
  /** Session attribute holding the team the super admin is working in. */
  static final String SELECTED_TEAM = "sprintboard.selectedTeam";
  // Enough to read the session and set a new password; everything else waits for the change.
  private static final Set<String> PASSWORD_CHANGE_PATHS = Set.of("/api/auth/session", "/api/auth/password", "/api/health");

  private final AccountService accounts;
  private final TeamService teams;
  AccountSessionFilter(AccountService accounts, TeamService teams) { this.accounts = accounts; this.teams = teams; }

  @Override
  protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
      throws ServletException, IOException {
    String path = request.getRequestURI().substring(request.getContextPath().length());
    var authentication = SecurityContextHolder.getContext().getAuthentication();
    Integer team = null;
    if (authentication != null && authentication.getPrincipal() instanceof AccountPrincipal principal) {
      var state = accounts.sessionState(principal);
      if (!state.valid()) {
        SecurityContextHolder.clearContext();
        var session = request.getSession(false);
        if (session != null) session.invalidate();
        // Session discovery must still be able to render the signed-out application.
        if (path.startsWith("/api/") && !path.equals("/api/auth/session")) {
          reject(response, 401, "Oturumunuz sona erdi. Yeniden giriş yapın.", null);
          return;
        }
      } else {
        if (state.mustChangePassword() && path.startsWith("/api/") && !PASSWORD_CHANGE_PATHS.contains(path)) {
          reject(response, 403, "Devam etmeden önce şifrenizi değiştirin.", "PASSWORD_CHANGE_REQUIRED");
          return;
        }
        team = principal.superAdmin() ? selectedTeam(request) : principal.teamId();
      }
    } else if (authentication != null && authentication.isAuthenticated() && !(authentication instanceof AnonymousAuthenticationToken)) {
      // Only test doubles authenticate without an account row; they act in the original team.
      team = Tenant.DEFAULT;
    }
    Tenant.enter(team);
    try { chain.doFilter(request, response); }
    finally { Tenant.leave(); }
  }

  /** The chosen team while it stays active; otherwise the first active team, so screens always have one. */
  private Integer selectedTeam(HttpServletRequest request) {
    var session = request.getSession(false);
    Object chosen = session == null ? null : session.getAttribute(SELECTED_TEAM);
    if (chosen instanceof Integer id && teams.isActive(id)) return id;
    Integer fallback = teams.firstActive();
    if (session != null) {
      if (fallback == null) session.removeAttribute(SELECTED_TEAM);
      else session.setAttribute(SELECTED_TEAM, fallback);
    }
    return fallback;
  }

  private static void reject(HttpServletResponse response, int status, String message, String code) throws IOException {
    response.setStatus(status);
    response.setContentType("application/json;charset=UTF-8");
    response.getWriter().write(code == null ? "{\"error\":\"" + message + "\"}" : "{\"error\":\"" + message + "\",\"code\":\"" + code + "\"}");
  }
}
