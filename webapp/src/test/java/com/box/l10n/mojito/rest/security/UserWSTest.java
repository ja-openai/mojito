package com.box.l10n.mojito.rest.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.box.l10n.mojito.bootstrap.BootstrapConfig;
import com.box.l10n.mojito.rest.WSTestBase;
import com.box.l10n.mojito.rest.client.UserClient;
import com.box.l10n.mojito.rest.client.exception.ResourceNotCreatedException;
import com.box.l10n.mojito.rest.client.exception.ResourceNotFoundException;
import com.box.l10n.mojito.rest.entity.Authority;
import com.box.l10n.mojito.rest.entity.Role;
import com.box.l10n.mojito.rest.entity.User;
import com.box.l10n.mojito.security.RepositoryAccess;
import com.box.l10n.mojito.service.security.user.UserRepository;
import com.box.l10n.mojito.test.TestIdWatcher;
import com.fasterxml.jackson.databind.node.NullNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.Rule;
import org.junit.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;

/**
 * @author jyi
 */
public class UserWSTest extends WSTestBase {

  /** logger */
  static Logger logger = LoggerFactory.getLogger(UserWSTest.class);

  @Rule public TestIdWatcher testIdWatcher = new TestIdWatcher();

  @Autowired BootstrapConfig bootstrapConfig;

  @Autowired UserClient userClient;

  @Autowired UserRepository userRepository;

  @Test
  public void testGetUsers() {
    List<User> users = userClient.getUsers(null);
    assertFalse(users.isEmpty());

    for (User user : users) {
      logger.debug("{}: {}", user.getUsername(), authoritiesToString(user.getAuthorities()));
    }
  }

  @Test
  public void testGetDefaultUser() {
    List<User> users = userClient.getUsers(bootstrapConfig.getDefaultUser().getUsername());
    assertEquals(1, users.size());
    assertEquals(bootstrapConfig.getDefaultUser().getUsername(), users.get(0).getUsername());
  }

  @Test
  public void testCreateAndDeleteUser()
      throws ResourceNotCreatedException, ResourceNotFoundException {

    String username = testIdWatcher.getEntityName("user");
    User user = createTestUser(username);

    List<User> users = userClient.getUsers(username);
    assertEquals(username, users.get(0).getUsername());

    // try creating same user again
    boolean shouldFailToCreateWithExistingUsername = false;
    try {
      createTestUser(username);
    } catch (ResourceNotCreatedException ex) {
      shouldFailToCreateWithExistingUsername = true;
    }
    assertTrue(shouldFailToCreateWithExistingUsername);

    users = userClient.getUsers(username);
    assertFalse(users.isEmpty());
    userClient.deleteUserByUsername(username);
    users = userClient.getUsers(username);
    assertTrue(users.isEmpty());

    // try deleting same user again
    boolean shouldFailToDeleteNonExistingUsername = false;
    try {
      userClient.deleteUserByUsername(username);
    } catch (ResourceNotFoundException ex) {
      shouldFailToDeleteNonExistingUsername = true;
    }
    assertTrue(shouldFailToDeleteNonExistingUsername);
  }

  @Test
  public void testUpdateUser() throws ResourceNotCreatedException, ResourceNotFoundException {
    String username = testIdWatcher.getEntityName("user");
    User user = createTestUser(username);

    String password = "test_updated";
    Role role = Role.ROLE_ADMIN;
    String surname = "Mojito_updated";
    String givenName = "Test_updated";
    String commonName = "Test_updated Mojito_updated";

    userClient.updateUserByUsername(username, password, role, surname, givenName, commonName);
    List<User> users = userClient.getUsers(username);
    assertFalse(users.isEmpty());
    User updatedUser = users.get(0);
    assertEquals(user.getId(), updatedUser.getId());
    assertEquals(username, updatedUser.getUsername());
    assertEquals(1, user.getAuthorities().size());
    assertEquals(role.name(), updatedUser.getAuthorities().iterator().next().getAuthority());
    assertEquals(surname, updatedUser.getSurname());
    assertEquals(givenName, updatedUser.getGivenName());
    assertEquals(commonName, updatedUser.getCommonName());
  }

  @Test
  public void roleAndScopeUpdatesPreserveOmittedAccountSettings() throws Exception {
    String username = testIdWatcher.getEntityName("service");
    User original =
        userClient.createUser(
            username,
            "test",
            Role.ROLE_TRANSLATOR,
            "Smith",
            "Alex",
            "Alex Smith",
            List.of("fr-FR"),
            false);
    String path = "/api/users/" + original.getId();
    String password = userRepository.findByUsername(username).getPassword();
    authenticatedRestTemplate.patch(
        path, Map.of("authorities", List.of(Map.of("authority", "ROLE_USER_PUSH_PULL_BY_REPO"))));
    assertThat(userRepository.findByUsername(username).getRepositoryAccess()).isNull();

    RepositoryAccess grant = new RepositoryAccess(true, Set.of());
    authenticatedRestTemplate.patch(path, Map.of("repositoryAccess", grant));
    authenticatedRestTemplate.patch(path, Map.of("givenName", "Alexandra"));
    assertThat(userRepository.findByUsername(username).getRepositoryAccess()).isEqualTo(grant);
    authenticatedRestTemplate.patch(
        path,
        Map.of(
            "repositoryAccess",
            NullNode.getInstance(),
            "authorities",
            List.of(Map.of("authority", "ROLE_TRANSLATOR"))));

    var restored = userRepository.findByUsername(username);
    assertThat(restored.getRepositoryAccess()).isNull();
    assertThat(restored.getAuthorities())
        .extracting(a -> a.getAuthority())
        .containsExactly("ROLE_TRANSLATOR");
    assertThat(restored.getEnabled()).isTrue();
    assertThat(restored.getPassword()).isEqualTo(password);
    assertThat(restored.getGivenName()).isEqualTo("Alexandra");
    assertThat(restored.getSurname()).isEqualTo("Smith");
    assertThat(restored.getCommonName()).isEqualTo("Alex Smith");
    assertThat(restored.getCanTranslateAllLocales()).isFalse();
    assertThat(restored.getUserLocales())
        .extracting(ul -> ul.getLocale().getBcp47Tag())
        .containsExactly("fr-FR");

    authenticatedRestTemplate.patch(
        path, Map.of("userLocales", List.of(), "canTranslateAllLocales", true));
    var updated = userRepository.findByUsername(username);
    assertThat(updated.getUserLocales()).isEmpty();
    assertThat(updated.getCanTranslateAllLocales()).isTrue();
  }

  @Test
  public void rejectsAmbiguousScopeChangesWithoutMutatingTheAccount() throws Exception {
    String username = testIdWatcher.getEntityName("service");
    RepositoryAccess grant = new RepositoryAccess(true, Set.of());
    User original =
        userClient.createUser(
            username,
            "test",
            Role.ROLE_USER_PUSH_PULL_BY_REPO,
            null,
            null,
            null,
            null,
            true,
            grant);
    String path = "/api/users/" + original.getId();
    var admin = Map.of("authority", "ROLE_ADMIN");
    var scoped = Map.of("authority", "ROLE_USER_PUSH_PULL_BY_REPO");
    var reset = NullNode.getInstance();
    for (var patch :
        List.of(
            Map.of("authorities", List.of(admin)),
            Map.of("repositoryAccess", "null"),
            Map.of("repositoryAccess", Map.of("accessToAll", true, "allowList", List.of(1L))),
            Map.of("repositoryAccess", Map.of("allowList", List.of(1L), "denyList", List.of(1L))),
            Map.of("repositoryAccess", reset, "authorities", List.of(admin, scoped)),
            Map.of(
                "repositoryAccess",
                new RepositoryAccess(false, Set.of()),
                "authorities",
                List.of(admin)),
            Map.of("repositoryAccess", reset, "authorities", List.of(admin), "enabled", false),
            Map.of(
                "repositoryAccess", reset, "authorities", List.of(admin), "username", "renamed"))) {
      assertThatThrownBy(() -> authenticatedRestTemplate.patch(path, patch))
          .isInstanceOf(HttpClientErrorException.BadRequest.class);
      var unchanged = userRepository.findByUsername(username);
      assertThat(unchanged.getRepositoryAccess()).isEqualTo(grant);
      assertThat(unchanged.getEnabled()).isTrue();
      assertThat(unchanged.getAuthorities())
          .extracting(a -> a.getAuthority())
          .containsExactly("ROLE_USER_PUSH_PULL_BY_REPO");
    }
  }

  private User createTestUser(String username) throws ResourceNotCreatedException {

    String password = "test";
    Role role = Role.ROLE_USER;
    String surname = "Mojito";
    String givenName = "Test";
    String commonName = "Test Mojito";

    User user =
        userClient.createUser(username, password, Role.ROLE_USER, surname, givenName, commonName);
    assertEquals(username, user.getUsername());
    assertEquals(role.name(), user.getAuthorities().iterator().next().getAuthority());
    assertEquals(surname, user.getSurname());
    assertEquals(givenName, user.getGivenName());
    assertEquals(commonName, user.getCommonName());

    return user;
  }

  private String authoritiesToString(Set<Authority> authorities) {
    List<String> list = new ArrayList<>();
    for (Authority authority : authorities) {
      list.add(authority.getAuthority());
    }
    return StringUtils.collectionToCommaDelimitedString(list);
  }
}
