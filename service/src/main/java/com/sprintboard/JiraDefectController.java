package com.sprintboard;

import java.security.Principal;
import java.util.Map;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

/** Approval queue for defects pulled from Jira; the Jira counterpart of the Slack defect inbox. */
@RestController
@RequestMapping("/api/admin/jira/defects")
public class JiraDefectController {
 private final JiraDefectIntakeService intake;
 public JiraDefectController(JiraDefectIntakeService intake){this.intake=intake;}
 private ResponseEntity<?> response(Object data){return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(data);}
 @GetMapping public ResponseEntity<?> list(@RequestParam(defaultValue="WAITING") String filter,@RequestParam(defaultValue="0") int page){return response(intake.list(filter,page));}
 @PostMapping("/fetch") public ResponseEntity<?> fetch(){return response(intake.fetch());}
 @PutMapping("/intake") public ResponseEntity<?> intake(@RequestBody Map<String,Object> input,Principal principal){return response(intake.intake(Boolean.TRUE.equals(input.get("enabled")),principal.getName()));}
 @PostMapping("/{id}/decision") public ResponseEntity<?> decide(@PathVariable String id,@RequestBody Map<String,Object> input,Principal principal){return response(intake.decide(id,input,principal.getName()));}
}
