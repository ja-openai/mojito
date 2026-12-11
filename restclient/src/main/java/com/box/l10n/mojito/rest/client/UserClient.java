package com.box.l10n.mojito.rest.client;

import com.box.l10n.mojito.rest.client.exception.ResourceNotCreatedException;
import com.box.l10n.mojito.rest.client.exception.ResourceNotFoundException;
import com.box.l10n.mojito.rest.entity.Authority;
import com.box.l10n.mojito.rest.entity.Locale;
import com.box.l10n.mojito.rest.entity.Page;
import com.box.l10n.mojito.rest.entity.Role;
import com.box.l10n.mojito.rest.entity.User;
import com.box.l10n.mojito.rest.entity.UserLocale;
import com.box.l10n.mojito.security.RepositoryAccess;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.client.HttpClientErrorException;

/**
 * @author jyi
 */
@Component
public class UserClient extends BaseClient {

  /** logger */
  static Logger logger = LoggerFactory.getLogger(UserClient.class);

  @Override
  public String getEntityName() {
    return "users";
  }

  /**
   * Get a list of {@link User}s.
   *
   * @param username
   * @return List of {@link User}s
   */
  public List<User> getUsers(String username) {

    Map<String, String> filterParams = new HashMap<>();

    if (username != null) {
      filterParams.put("username", username);
    }

    filterParams.put("page", "0");
    filterParams.put("size", String.valueOf(Integer.MAX_VALUE));

    ResponseEntity<Page<User>> responseEntity =
        authenticatedRestTemplate.getForEntityWithQueryParams(
            getBasePathForEntity(), new ParameterizedTypeReference<Page<User>>() {}, filterParams);

    return responseEntity.getBody().getContent();
  }

  /**
   * Creates a {@link User}
   *
   * @param username
   * @param password
   * @param role
   * @param surname
   * @param givenName
   * @param commonName
   * @return
   * @throws com.box.l10n.mojito.rest.client.exception.ResourceNotCreatedException
   */
  public User createUser(
      String username,
      String password,
      Role role,
      String surname,
      String givenName,
      String commonName)
      throws ResourceNotCreatedException {
    return createUser(username, password, role, surname, givenName, commonName, null, true);
  }

  /**
   * Creates a {@link User}
   *
   * @param username
   * @param password
   * @param role
   * @param surname
   * @param givenName
   * @param commonName
   * @param localeTags
   * @param canTranslateAllLocales
   * @return
   * @throws com.box.l10n.mojito.rest.client.exception.ResourceNotCreatedException
   */
  public User createUser(
      String username,
      String password,
      Role role,
      String surname,
      String givenName,
      String commonName,
      List<String> localeTags,
      boolean canTranslateAllLocales)
      throws ResourceNotCreatedException {
    return createUser(
        username,
        password,
        role,
        surname,
        givenName,
        commonName,
        localeTags,
        canTranslateAllLocales,
        null);
  }

  public User createUser(
      String username,
      String password,
      Role role,
      String surname,
      String givenName,
      String commonName,
      List<String> localeTags,
      boolean canTranslateAllLocales,
      RepositoryAccess repositoryAccess)
      throws ResourceNotCreatedException {
    logger.debug("Creating user with username [{}]", username);

    User userToCreate = new User();
    userToCreate.setUsername(username);
    userToCreate.setRepositoryAccess(repositoryAccess);
    userToCreate.setPassword(password);
    userToCreate.setSurname(surname);
    userToCreate.setGivenName(givenName);
    userToCreate.setCommonName(commonName);
    userToCreate.setCanTranslateAllLocales(canTranslateAllLocales);

    if (role != null) {
      userToCreate.setAuthorities(authoritiesForRole(role));
    }

    if (localeTags != null) {
      Set<UserLocale> userLocales =
          localeTags.stream()
              .filter(StringUtils::hasText)
              .map(this::createUserLocale)
              .collect(Collectors.toSet());
      userToCreate.setUserLocales(userLocales);
    }

    try {
      return authenticatedRestTemplate.postForObject(
          getBasePathForEntity(), userToCreate, User.class);
    } catch (HttpClientErrorException exception) {
      if (exception.getStatusCode().equals(HttpStatus.CONFLICT)) {
        throw new ResourceNotCreatedException(
            "User with username [" + username + "] already exists");
      } else {
        throw exception;
      }
    }
  }

  private UserLocale createUserLocale(String localeTag) {
    Locale locale = new Locale();
    locale.setBcp47Tag(localeTag);
    UserLocale userLocale = new UserLocale();
    userLocale.setLocale(locale);
    return userLocale;
  }

  private Set<Authority> authoritiesForRole(Role role) {
    Authority authority = new Authority();
    authority.setAuthority(role.name());
    return Set.of(authority);
  }

  /**
   * Deletes a {@link User} by the {@link User#username}
   *
   * @param username
   * @throws com.box.l10n.mojito.rest.client.exception.ResourceNotFoundException
   */
  public void deleteUserByUsername(String username) throws ResourceNotFoundException {
    logger.debug("Deleting user by username = [{}]", username);
    List<User> users = getUsers(username);
    if (users.isEmpty()) {
      throw new ResourceNotFoundException("User with username [" + username + "] is not found");
    } else {
      authenticatedRestTemplate.delete(getBasePathForEntity() + "/" + users.get(0).getId());
    }
  }

  /**
   * Updates a {@link User} by the {@link User#username}
   *
   * @param username
   * @param password
   * @param role
   * @param surname
   * @param givenName
   * @param commonName
   * @throws ResourceNotFoundException
   */
  public void updateUserByUsername(
      String username,
      String password,
      Role role,
      String surname,
      String givenName,
      String commonName)
      throws ResourceNotFoundException {
    updateUser(username, password, role, surname, givenName, commonName, null);
  }

  /** Explicit null resets the grant. The overload without a grant preserves it. */
  public void updateUserByUsername(
      String username,
      String password,
      Role role,
      String surname,
      String givenName,
      String commonName,
      RepositoryAccess repositoryAccess)
      throws ResourceNotFoundException {
    updateUser(
        username,
        password,
        role,
        surname,
        givenName,
        commonName,
        new RepositoryAccessUpdate(repositoryAccess));
  }

  private void updateUser(
      String username,
      String password,
      Role role,
      String surname,
      String givenName,
      String commonName,
      RepositoryAccessUpdate repositoryAccess)
      throws ResourceNotFoundException {
    logger.debug("Updating user by username = [{}]", username);

    if (repositoryAccess != null && !StringUtils.hasText(username)) {
      throw new IllegalArgumentException("Changing repository access requires a username");
    }
    List<User> users = getUsers(username);
    if (users.isEmpty()
        || (repositoryAccess != null
            && (users.size() != 1 || !username.equals(users.getFirst().getUsername())))) {
      throw new ResourceNotFoundException("User with username [" + username + "] is not found");
    }
    User user = users.getFirst();
    // Older servers replace omitted locale settings on ordinary updates.
    var patch =
        new UserPatch(
            password,
            role == null ? null : authoritiesForRole(role),
            surname,
            givenName,
            commonName,
            repositoryAccess,
            repositoryAccess != null ? null : user.getUserLocales(),
            repositoryAccess != null ? null : user.getCanTranslateAllLocales());
    authenticatedRestTemplate.patch(getBasePathForResource(user.getId()), patch);
  }

  // A present wrapper writes its value, including JSON null. An absent wrapper omits the field.
  private record RepositoryAccessUpdate(@JsonValue RepositoryAccess value) {}

  @JsonInclude(JsonInclude.Include.NON_NULL)
  private record UserPatch(
      String password,
      Set<Authority> authorities,
      String surname,
      String givenName,
      String commonName,
      RepositoryAccessUpdate repositoryAccess,
      Set<UserLocale> userLocales,
      Boolean canTranslateAllLocales) {}
}
