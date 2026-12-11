package com.box.l10n.mojito.rest.security;

import static com.box.l10n.mojito.rest.security.UserSpecification.enabledEquals;
import static com.box.l10n.mojito.rest.security.UserSpecification.usernameEquals;
import static com.box.l10n.mojito.specification.Specifications.ifParamNotNull;
import static com.box.l10n.mojito.specification.Specifications.where;
import static org.slf4j.LoggerFactory.getLogger;

import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.entity.security.user.Authority;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.entity.security.user.UserLocale;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.security.RepositoryAccess;
import com.box.l10n.mojito.security.RepositoryTokenAccess;
import com.box.l10n.mojito.security.Role;
import com.box.l10n.mojito.service.repository.RepositoryRepository;
import com.box.l10n.mojito.service.security.user.UserPreferencesService;
import com.box.l10n.mojito.service.security.user.UserRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * @author jyi
 */
@RestController
public class UserWS {

  /** logger */
  static Logger logger = getLogger(UserWS.class);

  @Autowired UserRepository userRepository;

  @Autowired ObjectMapper objectMapper;

  @Autowired RepositoryRepository repositoryRepository;

  @Autowired UserService userService;

  @Autowired UserProfileMapper userProfileMapper;

  @Autowired UserPreferencesService userPreferencesService;

  @RequestMapping(value = "/api/users/me/preferences", method = RequestMethod.GET)
  public UserPreferences getCurrentUserPreferences() {
    return userPreferencesService.getCurrentUserPreferences();
  }

  @RequestMapping(value = "/api/users/me/preferences", method = RequestMethod.PATCH)
  public UserPreferences patchCurrentUserPreferences(@RequestBody JsonNode patch) {
    return userPreferencesService.patchCurrentUserPreferences(patch);
  }

  /**
   * Returns list of {@link User}
   *
   * @param username
   * @return
   */
  @RequestMapping(value = "/api/users", method = RequestMethod.GET)
  public Page<User> getUsers(
      @RequestParam(value = "username", required = false) String username,
      @PageableDefault(sort = "username", direction = Sort.Direction.ASC) Pageable pageable) {
    return userService.findAll(
        where(ifParamNotNull(usernameEquals(username))).and(enabledEquals(true)), pageable);
  }

  /**
   * Returns list of {@link User} including disabled users for admin UI.
   *
   * @return
   */
  @RequestMapping(value = "/api/users/admin", method = RequestMethod.GET)
  public List<UserAdminSummary> getUsersAdmin() {
    return userService.findAdminSummaries();
  }

  /**
   * Endpoint to verify if the user session is active
   *
   * @return a 200 response if the user session is active.
   */
  @RequestMapping(value = "/api/users/session", method = RequestMethod.GET)
  public ResponseEntity isSessionActive() {
    return ResponseEntity.ok().build();
  }

  /**
   * Returns the current authenticated user profile. Useful in stateless JWT mode where the SPA
   * needs to fetch user details after completing MSAL login.
   */
  @RequestMapping(value = "/api/users/me", method = RequestMethod.GET)
  public ResponseEntity<UserProfile> getCurrentUser() {
    return ResponseEntity.ok(userProfileMapper.getCurrentUserProfile());
  }

  /**
   * Creates a {@link User}
   *
   * @param user
   * @return
   */
  @RequestMapping(value = "api/users", method = RequestMethod.POST)
  @Transactional
  public ResponseEntity<User> createUser(@RequestBody User user) {

    User existingUser = userRepository.findByUsername(user.getUsername());
    if (existingUser != null) {
      logger.error("User with username " + user.getUsername() + " already exists");
      return new ResponseEntity<>(HttpStatus.CONFLICT);
    }

    logger.info("Creating user");

    Role role;
    if (user.getAuthorities() == null || user.getAuthorities().isEmpty()) {
      role = Role.ROLE_USER;
    } else {
      Authority authority = user.getAuthorities().iterator().next();
      role = Role.valueOf(authority.getAuthority());
    }

    if (user.getRepositoryAccess() != null) {
      requireGrantAdmin();
      validateGrant(user.getRepositoryAccess(), role);
    }
    User createdUser =
        userService.createUserWithRole(
            user.getUsername(),
            user.getPassword(),
            role,
            user.getGivenName(),
            user.getSurname(),
            user.getCommonName(),
            user.getUserLocales().stream()
                .map(UserLocale::getLocale)
                .map(Locale::getBcp47Tag)
                .collect(Collectors.toSet()),
            user.getCanTranslateAllLocales(),
            false);

    if (user.getRepositoryAccess() != null) {
      createdUser.setRepositoryAccess(user.getRepositoryAccess());
    }
    return new ResponseEntity<>(createdUser, HttpStatus.CREATED);
  }

  /**
   * Deletes a {@link User}
   *
   * @param userId
   * @return
   */
  @RequestMapping(value = "/api/users/{userId}", method = RequestMethod.DELETE)
  public void deleteUserByUserId(@PathVariable Long userId) throws UserWithIdNotFoundException {
    logger.info("Deleting user [{}]", userId);
    User user = userRepository.findById(userId).orElse(null);

    if (user == null) {
      throw new UserWithIdNotFoundException(userId);
    }

    userService.deleteUser(user);
  }

  // Unlike the entity, a patch has no defaults for locale access or account status.
  public record UserUpdate(
      String username,
      String password,
      String givenName,
      String surname,
      String commonName,
      Boolean enabled,
      Boolean canTranslateAllLocales,
      List<UserLocale> userLocales,
      List<Authority> authorities,
      JsonNode repositoryAccess) {

    Role requestedRole() {
      if (authorities == null || authorities.isEmpty()) return null;
      if (authorities.size() != 1
          || authorities.getFirst() == null
          || authorities.getFirst().getAuthority() == null) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specify one role");
      }
      try {
        return Role.valueOf(authorities.getFirst().getAuthority());
      } catch (IllegalArgumentException e) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Unknown role");
      }
    }
  }

  @RequestMapping(value = "/api/users/{userId}", method = RequestMethod.PATCH)
  @Transactional
  public void updateUserByUserId(@PathVariable Long userId, @RequestBody UserUpdate patch)
      throws UserWithIdNotFoundException {
    logger.info("Updating user [{}]", userId);
    User user =
        userRepository.findById(userId).orElseThrow(() -> new UserWithIdNotFoundException(userId));
    Role role = patch.requestedRole();

    if (patch.username() != null) {
      String trimmedUsername = patch.username().trim();
      if (trimmedUsername.isEmpty()) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Username is required");
      }
      if (!trimmedUsername.equals(user.getUsername())) {
        if (RepositoryTokenAccess.isRepositoryAccount(user)) {
          throw new ResponseStatusException(
              HttpStatus.BAD_REQUEST, "A registered service token username cannot be renamed");
        }
        User existingUser = userRepository.findByUsername(trimmedUsername);
        if (existingUser != null && !existingUser.getId().equals(user.getId())) {
          throw new ResponseStatusException(HttpStatus.CONFLICT, "Username already exists");
        }
        user.setUsername(trimmedUsername);
      }
    }

    updateRepositoryAccess(user, patch, role);
    if (patch.enabled() != null) {
      user.setEnabled(patch.enabled());
    }

    userService.saveUserWithRole(
        user,
        patch.password(),
        role,
        patch.givenName(),
        patch.surname(),
        patch.commonName(),
        patch.userLocales() == null
            ? null
            : patch.userLocales().stream()
                .map(UserLocale::getLocale)
                .map(Locale::getBcp47Tag)
                .collect(Collectors.toSet()),
        patch.canTranslateAllLocales() == null
            ? user.getCanTranslateAllLocales()
            : patch.canTranslateAllLocales(),
        Boolean.TRUE.equals(user.getPartiallyCreated()));
  }

  private void updateRepositoryAccess(User user, UserUpdate patch, Role role) {
    // A missing property is Java null. An explicit JSON null resets the column.
    JsonNode access = patch.repositoryAccess();
    if (access == null) {
      if (role != null
          && role != Role.ROLE_USER_PUSH_PULL_BY_REPO
          && RepositoryTokenAccess.isRepositoryAccount(user)
          && user.getAuthorities().stream().noneMatch(a -> role.name().equals(a.getAuthority()))) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Set repositoryAccess to null when leaving repository scope");
      }
      return;
    }

    requireGrantAdmin();
    if (access.isNull()) {
      if (!Boolean.TRUE.equals(user.getEnabled()) || Boolean.FALSE.equals(patch.enabled())) {
        throw new ResponseStatusException(
            HttpStatus.BAD_REQUEST, "Cannot clear repository access for a disabled account");
      }
      user.setRepositoryAccess(null);
      return;
    }

    if (!access.isObject()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Expected a repository grant or null");
    }
    RepositoryAccess grant;
    try {
      grant = objectMapper.convertValue(access, RepositoryAccess.class);
    } catch (IllegalArgumentException e) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid repository grant", e);
    }
    Role effectiveRole =
        role != null ? role : Role.valueOf(user.getAuthorities().iterator().next().getAuthority());
    validateGrant(grant, effectiveRole);
    user.setRepositoryAccess(grant);
  }

  private void requireGrantAdmin() {
    if (!userService.isCurrentUserAdmin()) {
      throw new AccessDeniedException("Only administrators can change repository access");
    }
  }

  private void validateGrant(RepositoryAccess grant, Role role) {
    if (role != Role.ROLE_USER_PUSH_PULL_BY_REPO) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Repository access requires USER_PUSH_PULL_BY_REPO");
    }
    if ((!grant.allowList().isEmpty() && !grant.denyList().isEmpty())
        || (grant.accessToAll() && (!grant.allowList().isEmpty() || !grant.denyList().isEmpty()))) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Choose all repositories, an allow list, or a deny list");
    }
    var ids = grant.denyList().isEmpty() ? grant.allowList() : grant.denyList();
    if (!ids.isEmpty() && repositoryRepository.countByIdInAndDeletedFalse(ids) != ids.size()) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Unknown or deleted repository in grant");
    }
  }

  @RequestMapping(value = "/api/users/pw", method = RequestMethod.POST)
  public ResponseEntity<User> changePassword(@RequestBody PasswordChangeRequest requestDTO) {
    User user = userService.updatePassword(requestDTO.currentPassword(), requestDTO.newPassword());
    logger.info("Updated password for user [{}]", user.getId());
    return new ResponseEntity<>(user, HttpStatus.ACCEPTED);
  }
}
