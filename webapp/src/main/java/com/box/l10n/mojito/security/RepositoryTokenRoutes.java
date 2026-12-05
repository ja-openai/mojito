package com.box.l10n.mojito.security;

import static org.springframework.http.HttpMethod.*;

import jakarta.servlet.http.HttpServletRequest;
import java.util.function.Supplier;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.util.StringUtils;

final class RepositoryTokenRoutes {
  private static final PathPatternRequestMatcher.Builder API =
      PathPatternRequestMatcher.withDefaults();
  private static final String ASSET = "/api/assets/{id:[0-9]+}/localized";
  private static final String VIRTUAL = "/api/virtualAssets/{id:[0-9]+}";
  private static final String TASK = "/api/pollableTasks/{id:[0-9]+}";
  private static final RequestMatcher LOOKUP = API.matcher(GET, "/api/repositories");
  private static final RequestMatcher OPERATIONS =
      new OrRequestMatcher(
          API.matcher(GET, "/api/repositories/{id:[0-9]+}/branches"),
          API.matcher(GET, "/api/assets"),
          API.matcher(GET, "/api/assets/ids"),
          API.matcher(POST, "/api/assets"),
          API.matcher(DELETE, "/api/assets"),
          API.matcher(POST, ASSET),
          API.matcher(POST, ASSET + "/{locale:[0-9]+}"),
          API.matcher(POST, ASSET + "/parallel"),
          API.matcher(POST, "/api/virtualAssets"),
          API.matcher(GET, VIRTUAL + "/textUnits"),
          API.matcher(POST, VIRTUAL + "/textUnits"),
          API.matcher(PUT, VIRTUAL + "/textUnits"),
          API.matcher(DELETE, VIRTUAL + "/textUnits"),
          API.matcher(GET, VIRTUAL + "/locale/{locale:[0-9]+}/textUnits"),
          API.matcher(GET, TASK),
          API.matcher(GET, TASK + "/output"));

  static boolean applies() {
    var auth = SecurityContextHolder.getContext().getAuthentication();
    return RepositoryTokenAccess.hasRole(auth)
        || auth != null
            && auth.getPrincipal() instanceof UserDetailsImpl principal
            && principal.getUser().getRepositoryAccess() != null;
  }

  static AuthorizationDecision authorize(
      Supplier<Authentication> auth, RequestAuthorizationContext context) {
    HttpServletRequest request = context.getRequest();
    Authentication authentication = auth.get();
    return new AuthorizationDecision(
        authentication instanceof WebSecurityJWTConfig.StatelessAuthenticationToken
            && RepositoryTokenAccess.hasRole(authentication)
            && (OPERATIONS.matches(request)
                || LOOKUP.matches(request) && StringUtils.hasText(request.getParameter("name"))));
  }

  private RepositoryTokenRoutes() {}
}
