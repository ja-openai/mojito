package com.box.l10n.mojito.security;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import com.box.l10n.mojito.rest.WSTestBase;
import com.box.l10n.mojito.rest.client.AssetClient;
import com.box.l10n.mojito.rest.client.UserClient;
import com.box.l10n.mojito.rest.entity.LocalizedAssetBody;
import com.box.l10n.mojito.service.asset.AssetRepository;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.pollableTask.PollableTaskService;
import com.box.l10n.mojito.service.repository.RepositoryService;
import com.box.l10n.mojito.service.security.user.AuthorityRepository;
import com.box.l10n.mojito.service.security.user.UserRepository;
import com.box.l10n.mojito.service.security.user.UserService;
import com.box.l10n.mojito.service.tm.TMService;
import com.box.l10n.mojito.service.tm.TMTextUnitRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.Before;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.test.context.TestSecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

@TestPropertySource(
    properties = {
      "l10n.security.authenticationType=JWT,HEADER,DATABASE",
      "spring.security.oauth2.resourceserver.jwt.issuer-uri=https://identity.example.com",
      "spring.security.oauth2.resourceserver.jwt.audience=sample-app",
      "spring.datasource.url=jdbc:hsqldb:mem:repository-token-workflows"
    })
public class RepositoryTokenWorkflowTest extends WSTestBase {
  @Autowired WebApplicationContext context;
  @Autowired UserClient userClient;
  @Autowired UserService userService;
  @Autowired UserRepository userRepository;
  @Autowired AuthorityRepository authorityRepository;
  @Autowired JdbcTemplate jdbcTemplate;
  @Autowired RepositoryService repositoryService;
  @Autowired AssetRepository assetRepository;
  @Autowired LocaleService localeService;
  @Autowired PollableTaskService pollableTaskService;
  @Autowired AssetClient assetClient;
  @Autowired TMService tmService;
  @Autowired TMTextUnitRepository tmTextUnitRepository;
  @MockitoBean JwtDecoder jwtDecoder;
  final ObjectMapper json = new ObjectMapper();
  final String clientId = "sample-service-" + UUID.randomUUID();
  MockMvc mvc;
  Repository allowed;
  Repository denied;
  long french;
  static final String SOURCE = "label=Hello";
  static final String TOKEN = "sample-token";

  @Before
  public void setup() throws Exception {
    allowed = repositoryService.createRepository("allowed-" + UUID.randomUUID());
    denied = repositoryService.createRepository("denied-" + UUID.randomUUID());
    repositoryService.addRepositoryLocale(allowed, "fr-FR");
    french = localeService.findByBcp47Tag("fr-FR").getId();
    userService.createUserWithRole(clientId, "unused", Role.ROLE_USER_PUSH_PULL_BY_REPO);
    grant(clientId, new RepositoryAccess(false, Set.of(allowed.getId())));
    when(jwtDecoder.decode(TOKEN)).thenReturn(serviceJwt().build());
    TestSecurityContextHolder.clearContext();
    mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
  }

  Jwt.Builder serviceJwt() {
    return Jwt.withTokenValue(TOKEN)
        .header("alg", "RS256")
        .expiresAt(Instant.now().plusSeconds(600))
        .issuer("https://identity.example.com")
        .audience(List.of("sample-app"))
        .claim("type", "app")
        .claim("common_name", clientId);
  }

  private void grant(String username, RepositoryAccess grant) throws Exception {
    userClient.updateUserByUsername(username, null, null, null, null, null, grant);
  }

  JsonNode ok(MockHttpServletRequestBuilder request) throws Exception {
    String content =
        mvc.perform(request.header("Authorization", "Bearer " + TOKEN))
            .andExpect(status().isOk())
            .andReturn()
            .getResponse()
            .getContentAsString();
    return content.isEmpty() ? json.nullNode() : json.readTree(content);
  }

  void forbidden(MockHttpServletRequestBuilder request) throws Exception {
    mvc.perform(request.header("Authorization", "Bearer " + TOKEN))
        .andExpect(status().isForbidden());
  }

  MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Object value)
      throws Exception {
    return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(value));
  }

  MockHttpServletRequestBuilder push(Repository repo) throws Exception {
    return body(
        post("/api/assets"),
        Map.of("repositoryId", repo.getId(), "path", "sample.properties", "content", SOURCE));
  }

  void completed(long taskId) throws Exception {
    pollableTaskService.waitForPollableTask(taskId, 15000L, 50L);
    assertThat(ok(get("/api/pollableTasks/" + taskId)).path("allFinished").asBoolean()).isTrue();
  }

  String output(long taskId) {
    return "/api/pollableTasks/" + taskId + "/output";
  }

  @Test
  public void storedGrantWithAnUnknownFieldStillEnforcesItsDenyList() throws Exception {
    String grant =
        """
        {"accessToAll":false,"allowList":[],"denyList":[%d],"description":"Example grant"}
        """
            .formatted(denied.getId());
    jdbcTemplate.update(
        "update user set repository_access = ? where username = ?", grant, clientId);

    forbidden(get("/api/repositories").param("name", denied.getName()));
    assertThat(
            ok(get("/api/repositories").param("name", allowed.getName())).get(0).get("id").asLong())
        .isEqualTo(allowed.getId());
  }

  @Test
  public void mixedStoredGrantCannotBroadenAnAllowList() throws Exception {
    var outside = repositoryService.createRepository("outside-" + UUID.randomUUID());
    String grant =
        """
        {"accessToAll":true,"allowList":[%d,%d],"denyList":[%d]}
        """
            .formatted(allowed.getId(), denied.getId(), denied.getId());
    jdbcTemplate.update(
        "update user set repository_access = ? where username = ?", grant, clientId);
    ok(get("/api/repositories").param("name", allowed.getName()));
    forbidden(get("/api/repositories").param("name", denied.getName()));
    forbidden(get("/api/repositories").param("name", outside.getName()));
  }

  @Test
  public void scopedPullProgressIsOptionalAndReflectsTheStatusFilter() throws Exception {
    String source = "{\"title\":\"Hello\",\"action\":\"Continue\"}";
    var options = List.of("mojito.converter=portable");
    JsonNode uploaded =
        ok(
            body(
                post("/api/assets"),
                Map.of(
                    "repositoryId",
                    allowed.getId(),
                    "path",
                    "sample.json",
                    "content",
                    source,
                    "filterOptions",
                    options)));
    completed(uploaded.at("/pollableTask/id").asLong());
    long asset = uploaded.get("addedAssetId").asLong();
    for (var unit : tmTextUnitRepository.findByAssetId(asset)) {
      if ("Hello".equals(unit.getContent())) {
        tmService.addTMTextUnitCurrentVariant(unit.getId(), french, "Bonjour", null);
      } else {
        tmService.addTMTextUnitCurrentVariant(
            unit.getId(), french, "Continuer", null, TMTextUnitVariant.Status.REVIEW_NEEDED);
      }
    }

    String localized = "/api/assets/" + asset + "/localized";
    String direct = localized + "/" + french;
    var request =
        json.createObjectNode()
            .put("content", source)
            .put("inheritanceMode", "REMOVE_UNTRANSLATED")
            .put("status", "ACCEPTED");
    request.set("filterOptions", json.valueToTree(options));
    JsonNode original = ok(body(post(direct), request));
    assertThat(original.has("progress")).isFalse();
    assertThat(original.has("includeProgress")).isFalse();

    request.put("includeProgress", true);
    JsonNode accepted = ok(body(post(direct), request));
    assertThat(accepted.get("content")).isEqualTo(original.get("content"));
    assertThat(json.readTree(accepted.get("content").asText()))
        .isEqualTo(json.readTree("{\"title\":\"Bonjour\"}"));
    assertThat(accepted.get("progress"))
        .isEqualTo(
            json.readTree("{\"total\":2,\"translated\":2,\"accepted\":1,\"complete\":false}"));

    LocalizedAssetBody clientRequest = json.treeToValue(request, LocalizedAssetBody.class);
    clientRequest.setAssetId(asset);
    clientRequest.setLocaleId(french);
    var clientResult = assetClient.getLocalizedAssetForContent(clientRequest);
    assertThat(json.<JsonNode>valueToTree(clientResult.getProgress()))
        .isEqualTo(accepted.get("progress"));

    request.put("status", "ACCEPTED_OR_NEEDS_REVIEW");
    JsonNode drafts = ok(body(post(direct), request));
    assertThat(json.readTree(drafts.get("content").asText()).get("action").asText())
        .isEqualTo("Continuer");
    assertThat(drafts.get("progress"))
        .isEqualTo(
            json.readTree("{\"total\":2,\"translated\":2,\"accepted\":1,\"complete\":true}"));

    var revised = request.deepCopy().put("content", "{\"title\":\"Welcome back\"}");
    assertThat(ok(body(post(direct), revised)).get("progress"))
        .isEqualTo(
            json.readTree("{\"total\":1,\"translated\":0,\"accepted\":0,\"complete\":false}"));
    assertThat(ok(body(post(direct), revised.put("content", "{}"))).get("progress"))
        .isEqualTo(
            json.readTree("{\"total\":0,\"translated\":0,\"accepted\":0,\"complete\":false}"));

    long single = ok(body(post(localized), request.put("localeId", french))).get("id").asLong();
    completed(single);
    assertThat(ok(get(output(single))).get("progress")).isEqualTo(drafts.get("progress"));

    long parent =
        ok(body(
                post(localized + "/parallel"),
                Map.of(
                    "sourceContent",
                    source,
                    "filterOptions",
                    options,
                    "localeInfos",
                    List.of(Map.of("localeId", french)),
                    "status",
                    "ACCEPTED",
                    "includeProgress",
                    true)))
            .get("id")
            .asLong();
    completed(parent);
    long child = ok(get(output(parent))).at("/generateLocalizedAssetJobIds/fr-FR").asLong();
    completed(child);
    assertThat(ok(get(output(child))).get("progress")).isEqualTo(accepted.get("progress"));
  }

  @Test
  public void cliPushPullAndParallelDownloadsCheckTheSubmissionRepository() throws Exception {
    assertThat(
            ok(get("/api/repositories").param("name", allowed.getName())).get(0).get("id").asLong())
        .isEqualTo(allowed.getId());
    forbidden(get("/api/repositories").param("name", denied.getName()));
    forbidden(get("/api/repositories"));
    forbidden(get("/api/repositories/" + denied.getId() + "/branches"));
    forbidden(get("/api/assets").param("repositoryId", denied.getId().toString()));
    forbidden(get("/api/assets/ids").param("repositoryId", denied.getId().toString()));
    forbidden(push(denied));
    assertThat(assetRepository.findByPathAndRepositoryId("sample.properties", denied.getId()))
        .isNull();

    JsonNode pushed = ok(push(allowed));
    long asset = pushed.get("addedAssetId").asLong();
    long upload = pushed.at("/pollableTask/id").asLong();
    completed(upload);
    forbidden(get(output(upload)));
    String localized = "/api/assets/" + asset + "/localized";
    var imported =
        assetClient.importLocalizedAssetForContent(
            asset, french, "label=Bonjour", null, null, List.of());
    pollableTaskService.waitForPollableTask(imported.getPollableTask().getId(), 15000L);
    forbidden(get("/api/pollableTasks/" + imported.getPollableTask().getId()));

    assertThat(
            ok(body(post(localized + "/" + french), Map.of("content", SOURCE)))
                .get("content")
                .asText())
        .contains("Bonjour");
    long single =
        ok(body(post(localized), Map.of("content", SOURCE, "localeId", french))).get("id").asLong();
    completed(single);
    assertThat(ok(get(output(single))).get("content").asText()).contains("Bonjour");
    long parent =
        ok(body(
                post(localized + "/parallel"),
                Map.of(
                    "sourceContent", SOURCE, "localeInfos", List.of(Map.of("localeId", french)))))
            .get("id")
            .asLong();
    completed(parent);
    long child = ok(get(output(parent))).at("/generateLocalizedAssetJobIds/fr-FR").asLong();
    completed(child);

    assertThat(ok(get(output(child))).get("content").asText()).contains("Bonjour");
    forbidden(get("/api/pollableTasks/" + single + "/input"));
    forbidden(body(post(localized + "/" + french + "/import"), Map.of("content", "label=Changed")));
    forbidden(body(post(localized), Map.of("localeId", french, "pullRunName", "usage")));
    forbidden(post("/api/textunits/search").contentType(MediaType.APPLICATION_JSON).content("{}"));
    forbidden(get("/api/textunits"));

    long branch =
        ok(get("/api/repositories/" + allowed.getId() + "/branches")).get(0).get("id").asLong();
    assertThat(
            ok(get("/api/assets/ids")
                    .param("repositoryId", allowed.getId().toString())
                    .param("branchId", Long.toString(branch)))
                .get(0)
                .asLong())
        .isEqualTo(asset);
    assertThat(
            ok(get("/api/assets")
                    .param("repositoryId", allowed.getId().toString())
                    .param("path", "sample.properties"))
                .get(0)
                .get("id")
                .asLong())
        .isEqualTo(asset);
    grant(clientId, new RepositoryAccess(false, Set.of(denied.getId())));
    forbidden(body(post(localized + "/" + french), Map.of("content", SOURCE)));
    forbidden(body(post(localized), Map.of("content", SOURCE, "localeId", french)));
    forbidden(
        body(
            post(localized + "/parallel"),
            Map.of("sourceContent", SOURCE, "localeInfos", List.of())));
    for (long task : List.of(upload, single, parent, child)) {
      ok(get("/api/pollableTasks/" + task));
      forbidden(get(output(task)));
    }
    JsonNode other = ok(push(denied));
    long otherAsset = other.get("addedAssetId").asLong();
    completed(other.at("/pollableTask/id").asLong());
    grant(clientId, new RepositoryAccess(false, Set.of(allowed.getId())));
    forbidden(
        body(
            delete("/api/assets").param("branchId", Long.toString(branch)),
            List.of(asset, otherAsset)));
    assertThat(assetRepository.findById(asset).orElseThrow().getDeleted()).isFalse();
    assertThat(assetRepository.findById(otherAsset).orElseThrow().getDeleted()).isFalse();
    long cleanup =
        ok(body(delete("/api/assets").param("branchId", Long.toString(branch)), List.of(asset)))
            .get("id")
            .asLong();
    completed(cleanup);
    assertThat(assetRepository.findById(asset).orElseThrow().getDeleted()).isTrue();
  }

  @Test
  public void virtualSourcesCanChangeAndLocalizedUnitsCanOnlyBeRead() throws Exception {
    forbidden(
        body(
            post("/api/virtualAssets"), Map.of("repositoryId", denied.getId(), "path", "catalog")));
    long asset =
        ok(body(
                post("/api/virtualAssets"),
                Map.of("repositoryId", allowed.getId(), "path", "catalog")))
            .get("id")
            .asLong();
    String units = "/api/virtualAssets/" + asset + "/textUnits";
    var entries = List.of(Map.of("name", "heading", "content", "Welcome"));
    completed(ok(body(post(units), entries)).get("id").asLong());
    assertThat(ok(get(units)).get(0).get("content").asText()).isEqualTo("Welcome");
    completed(ok(body(put(units), entries)).get("id").asLong());
    String localized = "/api/virtualAssets/" + asset + "/locale/" + french + "/textUnits";
    assertThat(ok(get(localized)).size()).isEqualTo(1);
    forbidden(body(post(localized), entries));
    grant(clientId, new RepositoryAccess(false, Set.of(denied.getId())));
    forbidden(body(post(units), entries));
    forbidden(body(put(units), entries));
    forbidden(body(delete(units), entries.getFirst()));
    forbidden(get(units));
    forbidden(get(localized));
    grant(clientId, new RepositoryAccess(false, Set.of(allowed.getId())));
    ok(body(delete(units), entries.getFirst()));
    assertThat(ok(get(units)).size()).isZero();
  }

  @Test
  public void twoServiceAccountsWithTheSameGrantCannotReadEachOthersExports() throws Exception {
    JsonNode pushed = ok(push(allowed));
    completed(pushed.at("/pollableTask/id").asLong());
    long task =
        ok(body(
                post("/api/assets/" + pushed.get("addedAssetId").asLong() + "/localized"),
                Map.of("localeId", french, "content", SOURCE)))
            .get("id")
            .asLong();
    completed(task);
    String other = "other-service-" + UUID.randomUUID();
    userService.createUserWithRole(other, "unused", Role.ROLE_USER_PUSH_PULL_BY_REPO);
    grant(other, new RepositoryAccess(false, Set.of(allowed.getId())));
    when(jwtDecoder.decode(TOKEN)).thenReturn(serviceJwt().claim("common_name", other).build());
    ok(get("/api/repositories").param("name", allowed.getName()));
    forbidden(get("/api/pollableTasks/" + task));
    forbidden(get(output(task)));
  }

  @Test
  public void sourcePushRejectsUserAssignmentAndTrackingBeforeCreation() throws Exception {
    for (var option :
        Map.<String, Object>of(
                "branchCreatedByUsername",
                "someone",
                "branchNotifiers",
                List.of("someone"),
                "pushRunName",
                "batch")
            .entrySet()) {
      forbidden(
          body(
              post("/api/assets"),
              Map.of(
                  "repositoryId",
                  allowed.getId(),
                  "path",
                  "sample.properties",
                  "content",
                  SOURCE,
                  option.getKey(),
                  option.getValue())));
    }
    assertThat(assetRepository.findByPathAndRepositoryId("sample.properties", allowed.getId()))
        .isNull();
  }

  @Test
  public void humanJwtRetainsForwardedHeaderPrecedence() throws Exception {
    Jwt human =
        Jwt.withTokenValue(TOKEN)
            .header("alg", "RS256")
            .issuer("https://identity.example.com")
            .subject("ordinary-reader")
            .build();
    when(jwtDecoder.decode(TOKEN)).thenReturn(human);
    assertThat(
            ok(get("/api/users/me").header("x-forwarded-user", "admin")).get("username").asText())
        .isEqualTo("admin");
  }

  @Test
  public void requiresRegisteredServiceCredentialAndCurrentRole() throws Exception {
    forbidden(get("/api/repositories").header("x-forwarded-user", "admin"));
    mvc.perform(
            get("/api/assets")
                .param("repositoryId", allowed.getId().toString())
                .header("x-forwarded-user", clientId))
        .andExpect(status().isForbidden());
    for (Jwt jwt :
        List.of(
            serviceJwt().audience(List.of("other-app")).build(),
            serviceJwt().subject("interactive-user").build(),
            serviceJwt().claim("type", "other").build())) {
      when(jwtDecoder.decode(TOKEN)).thenReturn(jwt);
      mvc.perform(
              get("/api/assets")
                  .param("repositoryId", allowed.getId().toString())
                  .header("Authorization", "Bearer " + TOKEN))
          .andExpect(status().isUnauthorized());
    }
    when(jwtDecoder.decode(TOKEN)).thenReturn(serviceJwt().build());
    grant(clientId, new RepositoryAccess(false, Set.of()));
    forbidden(
        get("/api/assets")
            .param("repositoryId", allowed.getId().toString())
            .header("x-forwarded-user", "admin"));
  }

  @Test
  public void nullGrantDeniesRepositoriesAndKeepsTheScopedIdentityReserved() throws Exception {
    long id = userRepository.findByUsername(clientId).getId();
    grant(clientId, null);
    assertThat(
            jdbcTemplate.queryForObject(
                "select count(*) from user where id = ? and repository_access is null",
                Long.class,
                id))
        .isEqualTo(1L);
    forbidden(get("/api/repositories").param("name", allowed.getName()));
    forbidden(push(allowed));
    forbidden(get("/api/users/admin"));
    assertThat(userRepository.findSessionAuthorities(id)).isEmpty();
    mvc.perform(
            body(patch("/api/users/" + id), Map.of("username", "renamed-" + UUID.randomUUID()))
                .header("x-forwarded-user", "admin"))
        .andExpect(status().isBadRequest());
    mvc.perform(delete("/api/users/" + id).header("x-forwarded-user", "admin"))
        .andExpect(status().isOk());
    assertThat(userRepository.findByUsername(clientId).getEnabled()).isFalse();
    mvc.perform(
            body(
                    patch("/api/users/" + id),
                    Map.of(
                        "authorities",
                        List.of(Map.of("authority", Role.ROLE_ADMIN)),
                        "enabled",
                        true))
                .header("x-forwarded-user", "admin"))
        .andExpect(status().isBadRequest());
    assertServiceUnauthorized();
  }

  @Test
  public void clearingScopeRestoresAdminOnTheNextServiceRequest() throws Exception {
    long id = userRepository.findByUsername(clientId).getId();
    forbidden(get("/api/users/admin"));
    mvc.perform(
            body(patch("/api/users/" + id), Map.of("givenName", "Alex"))
                .header("x-forwarded-user", "admin"))
        .andExpect(status().isOk());
    ok(get("/api/repositories").param("name", allowed.getName()));
    forbidden(get("/api/repositories").param("name", denied.getName()));
    mvc.perform(clearScope(id, Role.ROLE_ADMIN).header("x-forwarded-user", "admin"))
        .andExpect(status().isOk());
    assertRestoredAdmin(id);

    mvc.perform(
            body(patch("/api/users/" + id), Map.of("enabled", false))
                .header("x-forwarded-user", "admin"))
        .andExpect(status().isOk());
    assertServiceUnauthorized();
  }

  @Test
  public void sameServiceJwtUsesTheStoredRoleEvenWithAForwardedUsername() throws Exception {
    long id = userRepository.findByUsername(clientId).getId();
    mvc.perform(clearScope(id, Role.ROLE_USER).header("x-forwarded-user", "admin"))
        .andExpect(status().isOk());
    var profile = ok(get("/api/users/me").header("x-forwarded-user", "admin"));
    assertThat(profile.path("username").asText()).isEqualTo(clientId);
    assertThat(profile.path("role").asText()).isEqualTo(Role.ROLE_USER.name());
    forbidden(get("/api/users/admin").header("x-forwarded-user", "admin"));
    assertThat(userRepository.findByUsername(TOKEN)).isNull();
  }

  @Test
  public void invalidServiceCredentialsCannotFallBackAfterRollback() throws Exception {
    long id = userRepository.findByUsername(clientId).getId();
    mvc.perform(clearScope(id, Role.ROLE_ADMIN).header("x-forwarded-user", "admin"))
        .andExpect(status().isOk());
    String unknown = "unknown-" + UUID.randomUUID();
    for (Jwt jwt :
        List.of(
            serviceJwt().issuer("https://other.example.com").build(),
            serviceJwt().audience(List.of("other-app")).build(),
            serviceJwt().claim("type", "other").build(),
            serviceJwt().subject("interactive-user").build(),
            serviceJwt().claim("email", "reader@example.com").build(),
            serviceJwt().claim("preferred_username", "reader").build(),
            serviceJwt().claim("common_name", unknown).build())) {
      when(jwtDecoder.decode(TOKEN)).thenReturn(jwt);
      assertServiceUnauthorized();
      mvc.perform(
              get("/api/users/me")
                  .header("Authorization", "Bearer " + TOKEN)
                  .header("x-forwarded-user", "admin"))
          .andExpect(status().isUnauthorized());
    }
    assertThat(userRepository.findByUsername(unknown)).isNull();
  }

  @Test
  public void jwtWithoutAUsernameCannotCreateAnAccountFromTheToken() throws Exception {
    when(jwtDecoder.decode(TOKEN)).thenReturn(serviceJwt().claim("common_name", "").build());
    assertServiceUnauthorized();
    assertThat(userRepository.findByUsername(TOKEN)).isNull();
  }

  @Test
  public void clearingAnOldGrantRepairsAnAlreadyRestoredAdmin() throws Exception {
    long id = setLegacyRoleWithGrant(Role.ROLE_ADMIN);
    assertServiceUnauthorized();
    mvc.perform(clearScope(id, Role.ROLE_ADMIN).header("x-forwarded-user", "admin"))
        .andExpect(status().isOk());
    assertRestoredAdmin(id);
  }

  @Test
  public void managerCannotClearAnOrdinaryUsersOldGrant() throws Exception {
    long id = setLegacyRoleWithGrant(Role.ROLE_USER);
    String manager = "manager-" + UUID.randomUUID();
    userService.createUserWithRole(manager, "unused", Role.ROLE_PM);
    mvc.perform(clearScope(id, Role.ROLE_USER).header("x-forwarded-user", manager))
        .andExpect(status().isForbidden());
    mvc.perform(
            body(patch("/api/users/" + id), Map.of("enabled", false))
                .header("x-forwarded-user", manager))
        .andExpect(status().isForbidden());
    mvc.perform(delete("/api/users/" + id).header("x-forwarded-user", manager))
        .andExpect(status().isForbidden());
    var unchanged = userRepository.findByUsername(clientId);
    assertThat(unchanged.getRepositoryAccess()).isNotNull();
    assertThat(unchanged.getEnabled()).isTrue();
    assertServiceUnauthorized();
  }

  private long setLegacyRoleWithGrant(Role role) {
    var user = userRepository.findByUsername(clientId);
    var authority = user.getAuthorities().iterator().next();
    authority.setAuthority(role.name());
    authorityRepository.save(authority);
    return user.getId();
  }

  private MockHttpServletRequestBuilder clearScope(long id, Role role) throws Exception {
    return body(
        patch("/api/users/" + id),
        Map.of(
            "repositoryAccess",
            NullNode.getInstance(),
            "authorities",
            List.of(Map.of("authority", role))));
  }

  private void assertRestoredAdmin(long id) throws Exception {
    JsonNode profile = ok(get("/api/users/me"));
    assertThat(profile.path("username").asText()).isEqualTo(clientId);
    assertThat(profile.path("role").asText()).isEqualTo(Role.ROLE_ADMIN.name());
    ok(get("/api/users/admin"));
    var restored = userRepository.findByUsername(clientId);
    assertThat(restored.getId()).isEqualTo(id);
    assertThat(restored.getRepositoryAccess()).isNull();
  }

  private void assertServiceUnauthorized() throws Exception {
    mvc.perform(get("/api/users/me").header("Authorization", "Bearer " + TOKEN))
        .andExpect(status().isUnauthorized());
  }

  @Test
  public void convertingAnAccountRejectsItsExistingInteractiveSession() throws Exception {
    String name = "legacy-" + UUID.randomUUID();
    var user = userService.createUserWithRole(name, "unused", Role.ROLE_ADMIN);
    var principal = new UserDetailsImpl(user);
    var session = new MockHttpSession();
    var authentication =
        UsernamePasswordAuthenticationToken.authenticated(
            principal, null, principal.getAuthorities());
    var context = SecurityContextHolder.createEmptyContext();
    context.setAuthentication(authentication);
    session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY, context);
    mvc.perform(get("/api/users/session").session(session)).andExpect(status().isOk());
    userClient.updateUserByUsername(
        name,
        null,
        com.box.l10n.mojito.rest.entity.Role.ROLE_USER_PUSH_PULL_BY_REPO,
        null,
        null,
        null,
        new RepositoryAccess(false, Set.of(allowed.getId())));
    mvc.perform(get("/api/users/session").session(session)).andExpect(status().isForbidden());
    mvc.perform(clearScope(user.getId(), Role.ROLE_USER).header("x-forwarded-user", "admin"))
        .andExpect(status().isOk());
    mvc.perform(get("/api/users/admin").session(session)).andExpect(status().isForbidden());
  }

  @Test
  public void onlyAdminsCanAssignValidGrantsAndRetiredNamesRemainReserved() throws Exception {
    long userId = userRepository.findByUsername(clientId).getId();
    String path = "/api/users/" + userId;
    String manager = "manager-" + UUID.randomUUID();
    userService.createUserWithRole(manager, "unused", Role.ROLE_PM);
    mvc.perform(
            body(patch(path), Map.of("repositoryAccess", new RepositoryAccess(true, Set.of())))
                .header("x-forwarded-user", manager))
        .andExpect(status().isForbidden());
    mvc.perform(
            body(
                    patch(path),
                    Map.of("repositoryAccess", new RepositoryAccess(false, Set.of(Long.MAX_VALUE))))
                .header("x-forwarded-user", "admin"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            body(
                    patch(path),
                    Map.of(
                        "repositoryAccess",
                        new RepositoryAccess(false, Set.of(), Set.of(Long.MAX_VALUE))))
                .header("x-forwarded-user", "admin"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            body(patch(path), Map.of("username", "renamed-" + UUID.randomUUID()))
                .header("x-forwarded-user", "admin"))
        .andExpect(status().isBadRequest());
    ok(get("/api/repositories").param("name", allowed.getName()));
    forbidden(get("/api/repositories").param("name", denied.getName()));
    mvc.perform(delete(path).header("x-forwarded-user", "admin")).andExpect(status().isOk());
    mvc.perform(clearScope(userId, Role.ROLE_ADMIN).header("x-forwarded-user", "admin"))
        .andExpect(status().isBadRequest());
    mvc.perform(
            body(
                    patch(path),
                    Map.of(
                        "enabled", true,
                        "repositoryAccess", NullNode.getInstance(),
                        "authorities", List.of(Map.of("authority", Role.ROLE_ADMIN))))
                .header("x-forwarded-user", "admin"))
        .andExpect(status().isBadRequest());
    var retired = userRepository.findByUsername(clientId);
    assertThat(retired.getId()).isEqualTo(userId);
    assertThat(retired.getEnabled()).isFalse();
    assertThat(retired.getRepositoryAccess()).isNotNull();
    mvc.perform(
            get("/api/repositories")
                .param("name", allowed.getName())
                .header("Authorization", "Bearer " + TOKEN))
        .andExpect(status().isUnauthorized());
  }

  @Test
  public void denyListAppliesToPushAndPullAndIncludesFutureRepositories() throws Exception {
    grant(clientId, new RepositoryAccess(false, Set.of(), Set.of(denied.getId())));
    forbidden(push(denied));
    var future = repositoryService.createRepository("future-" + UUID.randomUUID());
    ok(get("/api/repositories").param("name", future.getName()));
    JsonNode pushed = ok(push(allowed));
    completed(pushed.at("/pollableTask/id").asLong());
    String localized = "/api/assets/" + pushed.get("addedAssetId").asLong() + "/localized";
    long translation =
        ok(body(post(localized), Map.of("content", SOURCE, "localeId", french))).get("id").asLong();
    completed(translation);
    ok(get(output(translation)));
    grant(clientId, new RepositoryAccess(false, Set.of(), Set.of(allowed.getId())));
    forbidden(body(post(localized), Map.of("content", SOURCE, "localeId", french)));
    forbidden(get(output(translation)));
    forbidden(get("/api/translation-incidents"));
  }

  @Test
  public void allRepositoriesStillOnlyGrantsPushAndPull() throws Exception {
    grant(clientId, new RepositoryAccess(true, Set.of()));
    completed(ok(push(allowed)).at("/pollableTask/id").asLong());
    completed(ok(push(denied)).at("/pollableTask/id").asLong());
    ok(get("/api/repositories").param("name", denied.getName()));
    forbidden(get("/api/repositories"));
    forbidden(get("/api/translation-incidents"));
    forbidden(get("/api/admin/async-job-queue"));
    forbidden(get("/api/mcp"));
    forbidden(
        body(
            post("/api/mcp"),
            Map.of(
                "jsonrpc",
                "2.0",
                "id",
                1,
                "method",
                "tools/call",
                "params",
                Map.of("name", "task.inspect", "arguments", Map.of("taskId", 1)))));
  }
}
