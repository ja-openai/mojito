package com.box.l10n.mojito.rest.textunit;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

import com.box.l10n.mojito.entity.TranslationUpdatePolicy;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.TMTextUnitUpdatePolicyService;
import org.junit.Test;
import org.springframework.security.access.AccessDeniedException;

public class TranslationUpdatePolicyWSTest {
  @Test
  public void policyChangesRequireLocaleEditPermissionBeforeMutation() {
    var users = mock(UserService.class);
    var policies = mock(TMTextUnitUpdatePolicyService.class);
    var controller = new TranslationUpdatePolicyWS(policies, users);
    var change =
        new TranslationUpdatePolicyWS.Change(
            TranslationUpdatePolicy.READ_ONLY, TranslationUpdatePolicy.NORMAL);
    doThrow(new AccessDeniedException("No locale permission"))
        .when(users)
        .checkUserCanEditLocale(2L);
    assertThatThrownBy(() -> controller.update(1L, 2L, change))
        .isInstanceOf(AccessDeniedException.class);
    verifyNoInteractions(policies);
    reset(users);
    controller.update(1L, 2L, change);
    var order = inOrder(users, policies);
    order.verify(users).checkUserCanEditLocale(2L);
    order
        .verify(policies)
        .update(1L, 2L, TranslationUpdatePolicy.READ_ONLY, TranslationUpdatePolicy.NORMAL);
  }
}
