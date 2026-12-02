package org.snippetsearcher.printscript.core.rules.api;

import java.util.List;
import org.snippetsearcher.printscript.core.rules.Rule;
import org.snippetsearcher.printscript.core.rules.RuleKind;
import org.snippetsearcher.printscript.core.rules.RulesService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The lint and formatting rules of the user in the token ({@code sub}). Each user sees and edits
 * only their own.
 */
@RestController
@RequestMapping("/rules")
public class RulesController {

  private final RulesService rules;

  public RulesController(RulesService rules) {
    this.rules = rules;
  }

  @GetMapping("/lint")
  public List<Rule> lintRules(@AuthenticationPrincipal Jwt jwt) {
    return rules.rules(jwt.getSubject(), RuleKind.LINT);
  }

  @PutMapping("/lint")
  public List<Rule> replaceLintRules(
      @AuthenticationPrincipal Jwt jwt, @RequestBody List<Rule> body) {
    return rules.replace(jwt.getSubject(), RuleKind.LINT, body);
  }

  @GetMapping("/format")
  public List<Rule> formatRules(@AuthenticationPrincipal Jwt jwt) {
    return rules.rules(jwt.getSubject(), RuleKind.FORMAT);
  }

  @PutMapping("/format")
  public List<Rule> replaceFormatRules(
      @AuthenticationPrincipal Jwt jwt, @RequestBody List<Rule> body) {
    return rules.replace(jwt.getSubject(), RuleKind.FORMAT, body);
  }
}
