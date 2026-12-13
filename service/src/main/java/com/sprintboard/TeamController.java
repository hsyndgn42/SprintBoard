package com.sprintboard;

import java.util.Map;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Super admin only (see SecurityConfig): teams, and which team the super admin is working in. */
@RestController
@RequestMapping("/api/super")
public class TeamController {
  private final TeamService teams;
  public TeamController(TeamService teams) { this.teams = teams; }

  @GetMapping("/teams") public Object list() { return teams.list(); }

  @PostMapping("/teams")
  public ResponseEntity<?> create(@RequestBody Map<String, String> input) {
    return ResponseEntity.status(201).body(teams.create(input));
  }

  @PutMapping("/teams/{id}")
  public ResponseEntity<Void> update(@PathVariable int id, @RequestBody Map<String, Object> input) {
    teams.update(id, input);
    return ResponseEntity.noContent().build();
  }

  public record Selection(Integer teamId) {}

  @PostMapping("/selected-team")
  public ResponseEntity<?> select(@RequestBody Selection input, HttpServletRequest request) {
    if (input.teamId() == null || !teams.isActive(input.teamId())) throw new IllegalArgumentException("Aktif bir ekip seçin.");
    request.getSession().setAttribute(AccountSessionFilter.SELECTED_TEAM, input.teamId());
    return ResponseEntity.noContent().build();
  }
}
