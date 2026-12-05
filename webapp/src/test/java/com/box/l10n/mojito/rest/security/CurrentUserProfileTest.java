package com.box.l10n.mojito.rest.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.react.FrontendConfigController;
import com.box.l10n.mojito.rest.WSTestBase;
import com.box.l10n.mojito.security.Role;
import com.box.l10n.mojito.security.UserDetailsImpl;
import com.box.l10n.mojito.service.security.user.UserService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.util.Set;
import org.hibernate.Hibernate;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

public class CurrentUserProfileTest extends WSTestBase {

  @Autowired UserService userService;
  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired WebApplicationContext context;

  @Test
  public void profileEndpointsLoadLocalesForDetachedPrincipal() throws Exception {
    User account =
        userService.createUserWithRole(
            "profile-translator",
            "unused",
            Role.ROLE_TRANSLATOR,
            null,
            null,
            null,
            Set.of("fr-FR"),
            false,
            false);
    UserDetailsImpl principal;
    try (EntityManager entityManager = entityManagerFactory.createEntityManager()) {
      principal = new UserDetailsImpl(entityManager.find(User.class, account.getId()));
    }
    assertThat(Hibernate.isInitialized(principal.getUser().getUserLocales())).isFalse();

    MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    mvc.perform(get("/api/users/me").with(user(principal)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.role").value("ROLE_TRANSLATOR"))
        .andExpect(jsonPath("$.userLocales[0]").value("fr-FR"));
    mvc.perform(get(FrontendConfigController.CONFIG_PATH).with(user(principal)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.user.role").value("ROLE_TRANSLATOR"))
        .andExpect(jsonPath("$.user.userLocales[0]").value("fr-FR"));
  }
}
