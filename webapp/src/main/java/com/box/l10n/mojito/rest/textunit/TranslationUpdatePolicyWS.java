package com.box.l10n.mojito.rest.textunit;

import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.TMTextUnitUpdatePolicyService;
import com.box.l10n.mojito.service.tm.TMTextUnitUpdatePolicyService.Policy;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class TranslationUpdatePolicyWS {
  private final TMTextUnitUpdatePolicyService policies;
  private final UserService users;

  public TranslationUpdatePolicyWS(TMTextUnitUpdatePolicyService policies, UserService users) {
    this.policies = policies;
    this.users = users;
  }

  public record Change(
      TranslationUpdatePolicy expectedUpdatePolicy, TranslationUpdatePolicy updatePolicy) {}

  @GetMapping("/api/textunits/{id}/update-policy")
  public Policy get(@PathVariable Long id, @RequestParam Long localeId) {
    return policies.get(id, localeId);
  }

  @PutMapping("/api/textunits/{id}/update-policy")
  public Policy update(
      @PathVariable Long id, @RequestParam Long localeId, @RequestBody Change change) {
    users.checkUserCanEditLocale(localeId);
    return policies.update(id, localeId, change.expectedUpdatePolicy(), change.updatePolicy());
  }
}
