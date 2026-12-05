package com.box.l10n.mojito.security;

import com.box.l10n.mojito.entity.security.user.Authority;
import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.service.security.user.UserRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import jakarta.annotation.PostConstruct;
import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.util.StringUtils;

@EnableWebSecurity
@Configuration
@ConditionalOnAuthTypes(anyOf = SecurityConfig.AuthenticationType.JWT)
public class WebSecurityJWTConfig {

  /** logger */
  static Logger logger = LoggerFactory.getLogger(WebSecurityJWTConfig.class);

  private final UserService userService;
  private final UserRepository userRepository;
  private final SecurityConfig securityConfig;

  @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri:}")
  String issuerUri;

  @Value("${spring.security.oauth2.resourceserver.jwt.audience:}")
  String audience;

  private final DefaultBearerTokenResolver defaultBearerTokenResolver;

  public WebSecurityJWTConfig(
      UserService userService, UserRepository userRepository, SecurityConfig securityConfig) {
    this.userRepository = userRepository;
    this.userService = userService;
    this.securityConfig = securityConfig;
    this.defaultBearerTokenResolver = new DefaultBearerTokenResolver();
  }

  @PostConstruct
  public void validateStatelessConfig() {
    if (!StringUtils.hasText(issuerUri)) {
      throw new IllegalStateException(
          "Stateless mode is enabled but 'spring.security.oauth2.resourceserver.jwt.issuer-uri' is not set");
    }
    if (!StringUtils.hasText(audience)) {
      throw new IllegalStateException(
          "Stateless mode is enabled but 'spring.security.oauth2.resourceserver.jwt.audience' is not set");
    }
  }

  @Bean
  @Order(1)
  SecurityFilterChain security(HttpSecurity http, JwtDecoder jwtDecoder) throws Exception {

    http.securityMatcher(req -> matchesJwtRequest(req, jwtDecoder));

    applyStatelessSharedConfig(http, securityConfig);

    http.oauth2ResourceServer(
        oauth ->
            oauth
                .bearerTokenResolver(this::resolveAccessToken)
                .jwt(
                    jwtConfigurer -> {
                      jwtConfigurer.jwtAuthenticationConverter(
                          jwt -> {
                            logger.debug("Getting info from the JWT");
                            User user = ensureUserFromJwt(jwt);

                            List<SimpleGrantedAuthority> authoritiesFromUser =
                                user.getAuthorities().stream()
                                    .map(Authority::getAuthority)
                                    .map(SimpleGrantedAuthority::new)
                                    .toList();

                            logger.debug("Authorities from User: {}", authoritiesFromUser);
                            var userDetails = new UserDetailsImpl(user);
                            return new StatelessAuthenticationToken(
                                userDetails, authoritiesFromUser, jwt);
                          });
                    }));

    return http.build();
  }

  public static void applyStatelessSharedConfig(HttpSecurity http, SecurityConfig securityConfig)
      throws Exception {

    http.headers(h -> h.cacheControl(HeadersConfigurer.CacheControlConfig::disable))
        .csrf(AbstractHttpConfigurer::disable)
        .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS));

    // Make sure these URLs are also declared in the SPA forwarding controllers.
    //
    // Stateful mode:
    //   Accessing these URLs triggers a 302 redirect to the authentication endpoint.
    //   After successful login, the SPA client loads and navigates to the intended page.
    //
    // Stateless mode:
    //   Without this allowlist, requests to these URLs return 401 immediately and the flow stops.
    //   By allowlisting them, the server returns 200 so the SPA can load and handle navigation.
    List<String> spaSpecificPermitAll =
        new ArrayList<>(
            List.of(
                "/",
                "/login",
                "/auth/callback",
                "/repositories",
                "/project-requests",
                "/review-projects",
                "/review-projects/**",
                "/workbench",
                "/branches",
                "/string-authoring",
                "/monitoring",
                "/monitoring/**",
                "/statistics",
                "/screenshots",
                "/screenshots-legacy",
                "/ai-translate",
                "/settings/**",
                "/text-units/**",
                "/tools/**",
                "/n",
                "/n/**"));

    // forwarding was for the old implementation and is not needed anymore so
    // hardcoded to false.
    spaSpecificPermitAll.addAll(
        WebSecurityConfig.getActuatorPermitAllPatterns(
            false, securityConfig.getActuator().isPrometheusPermitAll()));
    WebSecurityConfig.setAuthorizationRequests(http, spaSpecificPermitAll);
  }

  private User ensureUserFromJwt(Jwt jwt) {
    String issuer = jwt.getIssuer() != null ? jwt.getIssuer().toString() : null;
    IdentityProviderType providerType = resolveProviderType(issuer);

    String clientId = jwt.getClaimAsString("common_name");
    if (StringUtils.hasText(clientId)) {
      User service = userRepository.findByUsername(clientId);
      if (service != null
          && (service.getRepositoryAccess() != null || RepositoryTokenAccess.hasRole(service))) {
        return requireServiceAccount(jwt, service, clientId, issuer);
      }
    }

    String email = jwt.getClaimAsString("email");
    String upn = jwt.getClaimAsString("preferred_username");
    String oid = jwt.getClaimAsString("oid");
    String sub = jwt.getSubject();
    String name = jwt.getClaimAsString("name");
    String given = jwt.getClaimAsString("given_name");
    String family = jwt.getClaimAsString("family_name");
    String commonName = jwt.getClaimAsString("common_name");
    String emailLocalPart = localPart(email);
    String upnLocalPart = localPart(upn);

    String username;

    switch (providerType) {
      case AZURE_AD -> {
        username =
            firstNonBlank(email, upnLocalPart, emailLocalPart, sub, oid, jwt.getTokenValue());
      }
      case CLOUDFLARE -> {
        // service token use commonName
        username =
            firstNonBlank(
                email, emailLocalPart, sub, oid, commonName, upnLocalPart, jwt.getTokenValue());
      }
      case AUTO -> {
        username =
            firstNonBlank(email, emailLocalPart, upnLocalPart, sub, oid, jwt.getTokenValue());
      }
      default ->
          throw new IllegalStateException("Unsupported identity provider type: " + providerType);
    }

    if (!StringUtils.hasText(name)) {
      String built = ((given != null ? given : "") + " " + (family != null ? family : "")).trim();
      name = StringUtils.hasText(built) ? built : username;
    }

    logger.debug(
        "JWT identity resolution: providerType={}, issuer={}, email={}, emailLocalPart={}, preferredUsername={}, preferredUsernameLocalPart={}, sub={}, oid={}, commonName={}, newUsername={}",
        providerType,
        issuer,
        email,
        emailLocalPart,
        upn,
        upnLocalPart,
        sub,
        oid,
        commonName,
        username);

    User user = userService.getOrCreateOrUpdateBasicUser(username, given, family, name);
    if (user.getRepositoryAccess() != null || RepositoryTokenAccess.hasRole(user)) {
      throw new InvalidBearerTokenException(
          "Service account requires its registered service token");
    }
    return user;
  }

  private User requireServiceAccount(Jwt jwt, User service, String clientId, String issuer) {
    if (!clientId.equals(service.getUsername())
        || !Boolean.TRUE.equals(service.getEnabled())
        || !RepositoryTokenAccess.hasRole(service)
        || !issuerUri.equals(issuer)
        || jwt.getAudience() == null
        || !jwt.getAudience().contains(audience)
        || jwt.getExpiresAt() == null
        || !"app".equals(jwt.getClaimAsString("type"))
        || StringUtils.hasText(jwt.getSubject())
        || StringUtils.hasText(jwt.getClaimAsString("email"))
        || StringUtils.hasText(jwt.getClaimAsString("preferred_username"))) {
      throw new InvalidBearerTokenException("Invalid repository service identity");
    }
    return service;
  }

  private boolean matchesJwtRequest(HttpServletRequest request, JwtDecoder decoder) {
    try {
      String token = resolveAccessToken(request);
      if (token == null) {
        return false;
      }
      if (request.getHeader(WebSecurityHeaderConfig.X_FORWARDED_USER) == null
          || !securityConfig
              .getAuthenticationType()
              .contains(SecurityConfig.AuthenticationType.HEADER)) {
        return true;
      }
      // Keep the existing forwarded-header precedence for human requests. A registered
      // service credential always uses JWT authentication, even after its grants are removed.
      String clientId = decoder.decode(token).getClaimAsString("common_name");
      if (!StringUtils.hasText(clientId)) {
        return false;
      }
      User user = userRepository.findByUsername(clientId);
      return user != null
          && (user.getRepositoryAccess() != null || RepositoryTokenAccess.hasRole(user));
    } catch (OAuth2AuthenticationException | JwtException invalid) {
      // The resource server handles invalid credentials and returns the authentication error.
      return true;
    }
  }

  private String resolveAccessToken(HttpServletRequest request) {
    CustomTokenHeader custom = getCustomTokenHeader();
    if (custom == null) {
      return defaultBearerTokenResolver.resolve(request);
    }
    String header = request.getHeader(custom.name());
    if (header == null) {
      return null;
    }
    String token = header.trim();
    if (custom.prefix() != null) {
      if (!token.startsWith(custom.prefix())) {
        throw new InvalidBearerTokenException("Invalid token header prefix");
      }
      token = token.substring(custom.prefix().length()).trim();
    }
    if (token.isEmpty()) {
      throw new InvalidBearerTokenException("Empty token header");
    }
    return token;
  }

  private CustomTokenHeader getCustomTokenHeader() {
    SecurityConfig.Jwt jwtConfig = securityConfig.getJwt();
    if (jwtConfig == null) {
      return null;
    }

    String headerName = jwtConfig.getTokenHeaderName();
    if (!StringUtils.hasText(headerName)) {
      return null;
    }

    String name = headerName.trim();
    if (!StringUtils.hasText(name)) {
      return null;
    }

    String prefix = jwtConfig.getTokenHeaderPrefix();
    if (StringUtils.hasText(prefix)) {
      prefix = prefix.trim();
      prefix = StringUtils.hasText(prefix) ? prefix : null;
    } else {
      prefix = null;
    }

    return new CustomTokenHeader(name, prefix);
  }

  private IdentityProviderType resolveProviderType(String issuer) {
    if (issuer == null) {
      return IdentityProviderType.AUTO;
    }
    if (issuer.contains("login.microsoftonline.com")) {
      return IdentityProviderType.AZURE_AD;
    }
    if (issuer.contains("cloudflareaccess.com")) {
      return IdentityProviderType.CLOUDFLARE;
    }
    return IdentityProviderType.AUTO;
  }

  private String firstNonBlank(String... values) {
    if (values == null) {
      return null;
    }
    for (String value : values) {
      if (StringUtils.hasText(value)) {
        return value;
      }
    }
    return null;
  }

  private String localPart(String value) {
    if (!StringUtils.hasText(value)) {
      return null;
    }
    int at = value.indexOf('@');
    if (at > 0) {
      return value.substring(0, at).trim();
    }
    return value.trim();
  }

  private enum IdentityProviderType {
    AUTO,
    AZURE_AD,
    CLOUDFLARE
  }

  private record CustomTokenHeader(String name, String prefix) {}

  static class StatelessAuthenticationToken extends AbstractAuthenticationToken {

    UserDetailsImpl userDetails;

    public StatelessAuthenticationToken(
        UserDetailsImpl userDetails, List<SimpleGrantedAuthority> authorities, Jwt jwt) {
      super(authorities);
      this.userDetails = userDetails;
      this.setAuthenticated(true);
      this.setDetails(jwt);
    }

    @Override
    public Object getCredentials() {
      return null;
    }

    @Override
    public Object getPrincipal() {
      return userDetails;
    }
  }
}
