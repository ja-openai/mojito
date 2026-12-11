package com.box.l10n.mojito.security;

import com.box.l10n.mojito.ActuatorHealthLegacyConfig;
import com.box.l10n.mojito.react.FrontendConfigController;
import com.box.l10n.mojito.service.security.user.UserRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AdviceMode;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder;
import org.springframework.security.config.annotation.authentication.configurers.ldap.LdapAuthenticationProviderConfigurer;
import org.springframework.security.config.annotation.method.configuration.EnableGlobalMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.expression.WebExpressionAuthorizationManager;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.util.StringUtils;

/**
 * @author wyau
 */
@EnableWebSecurity
// TOOD(spring2) we don't use method level security, do we? remove?
@EnableGlobalMethodSecurity(securedEnabled = true, mode = AdviceMode.ASPECTJ)
@Configuration
@ConditionalOnAuthTypes(
    anyOf = {
      SecurityConfig.AuthenticationType.AD,
      SecurityConfig.AuthenticationType.DATABASE,
      SecurityConfig.AuthenticationType.LDAP,
      SecurityConfig.AuthenticationType.OAUTH2
    },
    matchIfMissing = true)
public class WebSecurityConfig {

  static final String LOGIN_PAGE = "/login";

  /** logger */
  static Logger logger = LoggerFactory.getLogger(WebSecurityConfig.class);

  @Autowired SecurityConfig securityConfig;

  @Autowired LdapConfig ldapConfig;

  @Autowired ActiveDirectoryConfig activeDirectoryConfig;

  @Autowired ActuatorHealthLegacyConfig actuatorHealthLegacyConfig;

  @Autowired UserDetailsContextMapperImpl userDetailsContextMapperImpl;

  @Autowired UserService userService;

  @Autowired UserRepository userRepository;

  @Autowired UserDetailsServiceImpl userDetailsService;

  @Autowired
  public void configureGlobal(AuthenticationManagerBuilder auth) throws Exception {
    for (SecurityConfig.AuthenticationType authenticationType :
        securityConfig.getAuthenticationType()) {
      switch (authenticationType) {
        case DATABASE:
          configureDatabase(auth);
          break;
        case LDAP:
          configureLdap(auth);
          break;
        case AD:
          configureActiveDirectory(auth);
          break;
      }
    }
  }

  void configureActiveDirectory(AuthenticationManagerBuilder auth) throws Exception {
    logger.debug("Configuring in active directory authentication");
    ActiveDirectoryAuthenticationProviderConfigurer<AuthenticationManagerBuilder>
        activeDirectoryManagerConfigurer = new ActiveDirectoryAuthenticationProviderConfigurer<>();

    activeDirectoryManagerConfigurer.domain(activeDirectoryConfig.getDomain());
    activeDirectoryManagerConfigurer.url(activeDirectoryConfig.getUrl());
    activeDirectoryManagerConfigurer.rootDn(activeDirectoryConfig.getRootDn());
    activeDirectoryManagerConfigurer.userServiceDetailMapper(userDetailsContextMapperImpl);

    auth.with(activeDirectoryManagerConfigurer, Customizer.withDefaults());
  }

  void configureDatabase(AuthenticationManagerBuilder auth) throws Exception {
    logger.debug("Configuring in database authentication");
    auth.userDetailsService(userDetailsService).passwordEncoder(new BCryptPasswordEncoder());
  }

  void configureLdap(AuthenticationManagerBuilder auth) throws Exception {
    logger.debug("Configuring ldap server");
    if (!StringUtils.hasText(ldapConfig.getUrl())) {
      throw new IllegalStateException("l10n.security.ldap.url is required for LDAP authentication");
    }

    LdapAuthenticationProviderConfigurer<AuthenticationManagerBuilder>.ContextSourceBuilder
        contextSourceBuilder =
            auth.ldapAuthentication()
                .userSearchBase(ldapConfig.getUserSearchBase())
                .userSearchFilter(ldapConfig.getUserSearchFilter())
                .groupSearchBase(ldapConfig.getGroupSearchBase())
                .groupSearchFilter(ldapConfig.getGroupSearchFilter())
                .groupRoleAttribute(ldapConfig.getGroupRoleAttribute())
                .userDetailsContextMapper(userDetailsContextMapperImpl)
                .contextSource();

    if (ldapConfig.getPort() != null) {
      contextSourceBuilder.port(ldapConfig.getPort());
    }

    contextSourceBuilder
        .root(ldapConfig.getRoot())
        .url(ldapConfig.getUrl())
        .managerDn(ldapConfig.getManagerDn())
        .managerPassword(ldapConfig.getManagerPassword());
  }

  static void setAuthorizationRequests(HttpSecurity http, List<String> extraPermitAllPatterns)
      throws Exception {

    var permitMatchers =
        new ArrayList<>(
            List.of(
                "/intl/*",
                "/assets/**",
                LOGIN_PAGE,
                "/login/**",
                "/index.html",
                "/favicon.ico",
                "/fonts/*",
                "/cli/**",
                FrontendConfigController.CONFIG_PATH,
                "/error"));
    if (extraPermitAllPatterns != null) {
      permitMatchers.addAll(extraPermitAllPatterns);
    }

    // matcher order matters - "everything else" mapping must be last
    http.authorizeHttpRequests(
        authorizeRequests ->
            authorizeRequests
                .requestMatchers(request -> RepositoryTokenRoutes.applies())
                .access(RepositoryTokenRoutes::authorize)
                .requestMatchers(permitMatchers.toArray(String[]::new))
                .permitAll()
                // allow deep link creation and retrieval
                .requestMatchers(HttpMethod.GET, "/api/clobstorage", "/api/clobstorage/**")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/clobstorage", "/api/clobstorage/**")
                .authenticated()
                // local access only for rotation management and logger config
                .requestMatchers("/actuator/shutdown", "/actuator/loggers/**", "/api/rotation")
                .access(new WebExpressionAuthorizationManager("hasIpAddress('127.0.0.1')"))
                // Everyone can access the session endpoint
                .requestMatchers(
                    "/api/users/session",
                    "/api/users/me",
                    "/api/users/pw",
                    "/api/users/me/preferences")
                .authenticated()
                // user management is only allowed for ADMINs and PMs
                .requestMatchers("/api/users/**")
                .hasAnyRole("PM", "ADMIN")
                // Team APIs
                .requestMatchers(HttpMethod.GET, "/api/teams/*/locale-pools")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/teams/*/locale-pools")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/teams/*/project-managers")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/teams/*/users")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/teams/*/project-managers")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/teams/*/pm-pool")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/teams/*/pm-pool")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/teams/users/*/assignment")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/teams/*/translators")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/teams/*/translators")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/teams")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/teams/*")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/teams/**")
                .hasRole("ADMIN")
                .requestMatchers("/api/teams/**")
                .hasRole("ADMIN")
                // ingestion stats are visible to PMs and admins
                .requestMatchers(
                    HttpMethod.GET,
                    "/api/monitoring/text-unit-ingestion",
                    "/api/monitoring/text-unit-ingestion/**")
                .hasAnyRole("PM", "ADMIN")
                // recompute and DB latency probes remain admin-only
                .requestMatchers(HttpMethod.POST, "/api/monitoring/text-unit-ingestion/recompute")
                .hasRole("ADMIN")
                .requestMatchers("/api/monitoring/**")
                .hasRole("ADMIN")
                .requestMatchers(
                    "/api/repositories/*/translation-context",
                    "/api/repositories/*/integrity-checkers",
                    "/api/integrity-checker-configurations",
                    "/api/integrity-checker-configurations/**",
                    "/api/repositories/*/settings/history",
                    "/api/translation-locales/history",
                    "/api/generation-excluded-locales/history")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/ai-translate/automation")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/ai-translate/automation/runs")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/ai-translate/automation")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/ai-translate/automation/run")
                .hasRole("ADMIN")
                .requestMatchers("/api/string-authoring/**")
                .hasRole("ADMIN")
                .requestMatchers("/api/source-change-bundles/**")
                .hasRole("ADMIN")
                .requestMatchers(
                    "/api/admin/blob-cleanup-policies", "/api/admin/blob-cleanup-policies/**")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/admin/temporary-bulk-translation-accept/**")
                .hasRole("ADMIN")
                .requestMatchers(
                    "/api/admin/linguist-time-spent", "/api/admin/linguist-time-spent/**")
                .hasRole("ADMIN")
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/admin/translation-corrections",
                    "/api/admin/translation-corrections/**")
                .hasRole("ADMIN")
                .requestMatchers("/api/admin/async-job-queue/**")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.GET, "/api/mcp")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/mcp")
                .authenticated()
                .requestMatchers(HttpMethod.GET, "/api/review-features", "/api/review-features/*")
                .hasRole("ADMIN")
                .requestMatchers(
                    HttpMethod.POST, "/api/review-features", "/api/review-features/batch-upsert")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/review-features/*")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/review-features/*")
                .hasRole("ADMIN")
                .requestMatchers(
                    HttpMethod.GET, "/api/review-automations", "/api/review-automations/*")
                .hasRole("ADMIN")
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/review-automations",
                    "/api/review-automations/batch-upsert")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/review-automations/*")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/review-automations/*")
                .hasRole("ADMIN")
                // Read-only access is OK for users
                .requestMatchers(HttpMethod.GET, "/api/textunits/**")
                .authenticated()
                // Searching is also OK for users
                .requestMatchers(HttpMethod.POST, "/api/textunits/search")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/textunits/search-hybrid")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/translate")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/ai/review", "/api/ai/review/jobs")
                .authenticated()
                .requestMatchers(HttpMethod.DELETE, "/api/textunits/*")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/textunits/current-variants/delete-batch")
                .hasAnyRole("PM", "ADMIN")
                // Review projects search should be available to translators
                .requestMatchers(HttpMethod.POST, "/api/review-projects/search")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/review-project-requests/search")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/review-project-requests/search-hybrid")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/glossaries/match")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/review-projects/*/status")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/review-projects/*/assignment")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(
                    HttpMethod.POST, "/api/review-projects/*/assignment/claim-translator")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                // USERs are not allowed to change translations
                .requestMatchers("/api/textunits/**")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/review-project-text-units/**")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                // Human re-review uses the same project and locale checks as ordinary decisions.
                .requestMatchers(
                    HttpMethod.POST,
                    "/api/agent-reviews/projects/*/proposals/*/review-again",
                    "/api/agent-reviews/projects/*/proposals/*/reopen",
                    "/api/agent-reviews/projects/*/proposals/*/reopen-and-save")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/glossaries/*/terms")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(HttpMethod.PUT, "/api/glossaries/*/terms/*")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(HttpMethod.DELETE, "/api/glossaries/*/terms/*")
                .hasAnyRole("PM", "ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/glossaries/*/terms/*/proposals")
                .hasAnyRole("TRANSLATOR", "PM", "ADMIN")
                .requestMatchers(
                    HttpMethod.PUT,
                    "/api/repositories/*/target-locales",
                    "/api/repositories/*/target-locales/override",
                    "/api/translation-locales",
                    "/api/repositories/*/generation-excluded-locales",
                    "/api/repositories/*/generation-excluded-locales/override",
                    "/api/generation-excluded-locales")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.POST, "/api/translation-locales/apply")
                .hasRole("ADMIN")
                .requestMatchers(HttpMethod.PATCH, "/api/global-settings/repository-locales")
                .hasRole("ADMIN")
                // Read-only is OK for everyone
                .requestMatchers(HttpMethod.GET, "/api/**")
                .authenticated()
                // Everyone can retrieve & upload images
                .requestMatchers(HttpMethod.GET, "/api/images/**")
                .authenticated()
                .requestMatchers(HttpMethod.PUT, "/api/images/**")
                .authenticated()
                // Everyone can retrieve, upload and delete screenshots
                .requestMatchers(HttpMethod.GET, "/api/screenshots")
                .authenticated()
                .requestMatchers(HttpMethod.POST, "/api/screenshots")
                .authenticated()
                .requestMatchers(HttpMethod.PUT, "/api/screenshots/**")
                .authenticated()
                .requestMatchers(HttpMethod.DELETE, "/api/screenshots/**")
                .authenticated()
                // However, all other methods require is PM and ADMIN only unless overwritten above
                .requestMatchers("/api/**")
                .hasAnyRole("PM", "ADMIN")
                // everything else must be authenticated
                .requestMatchers("/**")
                .authenticated());
  }

  @Bean
  @Order(3)
  public SecurityFilterChain configure(HttpSecurity http) throws Exception {
    logger.debug("Configuring web security");

    // TODO should we just enable caching of static assets, this disabling cache control for
    // everything
    // https://docs.spring.io/spring-security/site/docs/current/reference/html5/#headers-cache-control
    http.headers(headers -> headers.cacheControl(cacheControl -> cacheControl.disable()));

    // no csrf on rotation end point - they are accessible only locally
    http.csrf(
        csrf ->
            csrf.ignoringRequestMatchers(
                "/actuator/shutdown", "/actuator/loggers/**", "/api/rotation"));

    // A session may predate conversion to a JWT-only account or rollback to a lower role.
    http.authorizeHttpRequests(
        rules ->
            rules
                .requestMatchers(
                    request -> {
                      var session = request.getSession(false);
                      if (session == null
                          || session.getAttribute(
                                  HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY)
                              == null) {
                        return false;
                      }
                      var authentication = SecurityContextHolder.getContext().getAuthentication();
                      if (authentication == null
                          || !(authentication.getPrincipal()
                              instanceof UserDetailsImpl principal)) {
                        return false;
                      }
                      var roles =
                          userRepository.findSessionAuthorities(principal.getUser().getId());
                      return roles.isEmpty()
                          || principal.getAuthorities().stream()
                              .anyMatch(authority -> !roles.contains(authority.getAuthority()));
                    })
                .denyAll());

    setAuthorizationRequests(
        http,
        getActuatorPermitAllPatterns(
            actuatorHealthLegacyConfig.isForwarding(),
            securityConfig.getActuator().isPrometheusPermitAll()));

    logger.debug("For APIs, we don't redirect to login page. Instead we return a 401");
    var pathPatternRequestMatcherBuilder = PathPatternRequestMatcher.withDefaults();
    http.exceptionHandling(
        exceptionHandling ->
            exceptionHandling.defaultAuthenticationEntryPointFor(
                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                pathPatternRequestMatcherBuilder.matcher("/api/*")));

    if (securityConfig.getUnauthRedirectTo() != null) {
      logger.debug(
          "Redirect to: {} instead of login page on authorization exceptions",
          securityConfig.getUnauthRedirectTo());
      http.exceptionHandling(
          exceptionHandling ->
              exceptionHandling.defaultAuthenticationEntryPointFor(
                  new LoginUrlAuthenticationEntryPoint(securityConfig.getUnauthRedirectTo()),
                  pathPatternRequestMatcherBuilder.matcher("/*")));
    }

    for (SecurityConfig.AuthenticationType authenticationType :
        securityConfig.getAuthenticationType()) {
      switch (authenticationType) {
        case OAUTH2:
          logger.debug("Configure OAuth2");
          http.oauth2Login(
              oauth2Login -> {
                oauth2Login.loginPage(LOGIN_PAGE);

                oauth2Login.authorizationEndpoint(
                    authorizationEndpointConfig ->
                        authorizationEndpointConfig.baseUri(
                            LOGIN_PAGE
                                + OAuth2AuthorizationRequestRedirectFilter
                                    .DEFAULT_AUTHORIZATION_REQUEST_BASE_URI));

                oauth2Login.userInfoEndpoint(
                    userInfoEndpoint -> {
                      userInfoEndpoint.userService(
                          new UserDetailImplOAuth2UserService(securityConfig, userService));

                      userInfoEndpoint.oidcUserService(
                          new UserDetailImplOidcUserService(securityConfig, userService));
                    });
              });
          break;
        case AD:
        case LDAP:
        case DATABASE:
          logger.debug("Configure form login for DATABASE, AD or LDAP");
          http.formLogin(
              formLogin ->
                  formLogin
                      .loginPage(LOGIN_PAGE)
                      .successHandler(new ShowPageAuthenticationSuccessHandler()));
          break;
      }
    }

    return http.build();
  }

  /**
   * Returns health entry points.
   *
   * <p>By default it is only the actuator but potentially include the legacy entry point. {@link
   * com.box.l10n.mojito.rest.rotation.ActuatorHealthLegacyWS}
   *
   * @param forwarding
   * @return
   */
  static List<String> getActuatorPermitAllPatterns(
      boolean forwarding, boolean allowPrometheusScrape) {
    List<String> patterns = new ArrayList<>();
    patterns.add("/actuator/health");

    if (forwarding) {
      patterns.add("/health");
    }
    if (allowPrometheusScrape) {
      patterns.add("/actuator/prometheus");
    }
    return patterns;
  }
}
