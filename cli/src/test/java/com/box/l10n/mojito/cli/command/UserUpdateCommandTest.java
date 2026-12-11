package com.box.l10n.mojito.cli.command;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.box.l10n.mojito.cli.CLITestBase;
import com.box.l10n.mojito.cli.command.param.Param;
import com.box.l10n.mojito.cli.console.Console;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.security.RepositoryAccess;
import com.box.l10n.mojito.security.Role;
import com.box.l10n.mojito.service.security.user.UserRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import java.util.List;
import java.util.Set;
import org.junit.Test;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * @author jyi
 */
public class UserUpdateCommandTest extends CLITestBase {

  /** logger */
  static Logger logger = LoggerFactory.getLogger(UserUpdateCommandTest.class);

  @Autowired UserRepository userRepository;

  @Autowired UserService userService;

  @Test
  public void testUpdateUserNames() throws Exception {
    String username = testIdWatcher.getEntityName("user");
    User user = createTestUserUsingUserService(username, null);

    String givenName = user.getGivenName() + "_updated";
    String surname = user.getSurname() + "_updated";
    String commonName = user.getCommonName() + " Updated";

    getL10nJCommander()
        .run(
            "user-update",
            Param.USERNAME_SHORT,
            user.getUsername(),
            Param.GIVEN_NAME_SHORT,
            givenName,
            Param.SURNAME_SHORT,
            surname,
            Param.COMMON_NAME_SHORT,
            commonName);
    assertTrue(outputCapture.toString().contains("updated --> user: "));

    User updatedUser = userRepository.findByUsername(username);
    assertEquals(user.getId(), updatedUser.getId());
    assertEquals(user.getUsername(), updatedUser.getUsername());
    assertEquals(
        user.getAuthorities().iterator().next().getAuthority(),
        updatedUser.getAuthorities().iterator().next().getAuthority());
    assertEquals(givenName, updatedUser.getGivenName());
    assertEquals(surname, updatedUser.getSurname());
    assertEquals(commonName, updatedUser.getCommonName());
  }

  @Test
  public void testUpdateUserRole() throws Exception {
    String role = "PM";
    String username = testIdWatcher.getEntityName("user");
    User user = createTestUserUsingUserService(username, null);
    assertFalse(user.getAuthorities().iterator().next().getAuthority().contains(role));

    getL10nJCommander()
        .run("user-update", Param.USERNAME_SHORT, user.getUsername(), Param.ROLE_SHORT, role);
    assertTrue(outputCapture.toString().contains("updated --> user: "));

    User updatedUser = userRepository.findByUsername(username);
    assertEquals(user.getId(), updatedUser.getId());
    assertEquals(user.getUsername(), updatedUser.getUsername());
    assertEquals(user.getGivenName(), updatedUser.getGivenName());
    assertEquals(user.getSurname(), updatedUser.getSurname());
    assertEquals(user.getCommonName(), updatedUser.getCommonName());
    assertTrue(updatedUser.getAuthorities().iterator().next().getAuthority().contains(role));
  }

  @Test
  public void replacesDeniesAndExplicitlyClearsRepositoryAccess() throws Exception {
    String username = testIdWatcher.getEntityName("service");
    createTestUserUsingUserService(username, null);
    long first = repositoryService.createRepository(testIdWatcher.getEntityName("first")).getId();
    long second = repositoryService.createRepository(testIdWatcher.getEntityName("second")).getId();
    getL10nJCommander()
        .run(
            "user-update",
            "--username",
            username,
            "--role",
            "USER_PUSH_PULL_BY_REPO",
            "--repository-access-allow=" + first + "," + second);
    RepositoryAccess allowed = new RepositoryAccess(false, Set.of(first, second));
    assertEquals(allowed, userRepository.findByUsername(username).getRepositoryAccess());
    getL10nJCommander()
        .run("user-update", "--username", username, Param.COMMON_NAME_LONG, "Catalog");
    assertEquals(allowed, userRepository.findByUsername(username).getRepositoryAccess());
    getL10nJCommander()
        .run("user-update", "--username", username, "--repository-access-deny=" + second);
    RepositoryAccess denied = userRepository.findByUsername(username).getRepositoryAccess();
    assertEquals(new RepositoryAccess(false, Set.of(), Set.of(second)), denied);
    assertTrue(denied.allows(first));
    assertFalse(denied.allows(second));
    getL10nJCommander()
        .run("user-update", "--username", username, "--repository-access-allow-all=false");
    assertEquals(
        new RepositoryAccess(false, Set.of()),
        userRepository.findByUsername(username).getRepositoryAccess());
    var rollback = getL10nJCommander();
    rollback.run(
        "user-update", "--username", username, "--role", "ADMIN", "--repository-access", "null");
    assertEquals(0, rollback.getExitCode());
    User restored = userRepository.findByUsername(username);
    assertNull(restored.getRepositoryAccess());
    assertEquals(
        Role.ROLE_ADMIN.name(), restored.getAuthorities().iterator().next().getAuthority());
    assertEquals("Catalog", restored.getCommonName());
  }

  @Test
  public void nullRemovesTheGrantWithoutChangingTheRole() {
    String username = testIdWatcher.getEntityName("service");
    createTestUserUsingUserService(username, Role.ROLE_USER_PUSH_PULL_BY_REPO.name());
    getL10nJCommander()
        .run("user-update", "--username", username, "--repository-access-allow-all=true");
    assertTrue(userRepository.findByUsername(username).getRepositoryAccess().accessToAll());

    var reset = getL10nJCommander();
    reset.run("user-update", "--username", username, "--repository-access", "null");
    assertEquals(0, reset.getExitCode());
    User updated = userRepository.findByUsername(username);
    assertNull(updated.getRepositoryAccess());
    assertEquals(
        Role.ROLE_USER_PUSH_PULL_BY_REPO.name(),
        updated.getAuthorities().iterator().next().getAuthority());
  }

  @Test
  public void rejectsInvalidRepositoryAccessOptions() {
    String username = testIdWatcher.getEntityName("service");
    createTestUserUsingUserService(username, Role.ROLE_USER_PUSH_PULL_BY_REPO.name());
    for (String option :
        List.of(
            "--repository-access=none",
            "--repository-access-allow-all=always",
            "--repository-access-allow=",
            "--repository-access-allow=0",
            "--repository-access-deny=1,",
            "--repository-access-deny=-1")) {
      var command = getL10nJCommander();
      command.run("user-update", "--username", username, option);
      assertEquals(option, 1, command.getExitCode());
    }
    for (String option :
        List.of(
            "--repository-access=null",
            "--repository-access-allow-all=false",
            "--repository-access-allow-all=true",
            "--repository-access-deny=1,2")) {
      var conflict = getL10nJCommander();
      conflict.run("user-update", "--username", username, option, "--repository-access-allow=3,4");
      assertEquals(option, 1, conflict.getExitCode());
    }
    assertTrue(outputCapture.toString().contains("Specify only one repository access option"));
    assertNull(userRepository.findByUsername(username).getRepositoryAccess());
  }

  @Test
  public void testUpdateUserPassword() throws Exception {
    String username = testIdWatcher.getEntityName("user");
    User user = createTestUserUsingUserService(username, null);

    logger.debug("Mocking the console input for password");
    Console mockConsole = mock(Console.class);
    when(mockConsole.readPassword())
        .thenAnswer(
            new Answer<String>() {
              @Override
              public String answer(InvocationOnMock invocation) throws Throwable {
                return "test";
              }
            });

    L10nJCommander l10nJCommander = getL10nJCommander();
    UserUpdateCommand userUpdateCommand = l10nJCommander.getCommand(UserUpdateCommand.class);
    userUpdateCommand.console = mockConsole;

    l10nJCommander.run("user-update", Param.USERNAME_SHORT, user.getUsername());
    assertTrue(outputCapture.toString().contains("updated --> user: "));

    User updatedUser = userRepository.findByUsername(username);
    assertEquals(user.getId(), updatedUser.getId());
    assertEquals(user.getUsername(), updatedUser.getUsername());
    assertEquals(
        user.getAuthorities().iterator().next().getAuthority(),
        updatedUser.getAuthorities().iterator().next().getAuthority());
    assertEquals(user.getGivenName(), updatedUser.getGivenName());
    assertEquals(user.getSurname(), updatedUser.getSurname());
    assertEquals(user.getCommonName(), updatedUser.getCommonName());
  }

  private User createTestUserUsingUserService(String username, String rolename) {
    String password = "test";
    String surname = "Mojito";
    String givenName = "Test";
    String commonName = "Test Mojito " + username;

    Role role = Role.ROLE_USER;
    if (rolename != null) {
      role = Role.valueOf(rolename);
    }
    User user =
        userService.createUserWithRole(
            username, password, role, givenName, surname, commonName, null, true, false);
    return user;
  }
}
