package com.box.l10n.mojito.rest.client;

import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.box.l10n.mojito.rest.entity.Role;
import com.box.l10n.mojito.rest.resttemplate.AuthenticatedRestTemplate;
import com.box.l10n.mojito.rest.resttemplate.AuthenticatedRestTemplateTest;
import com.box.l10n.mojito.security.RepositoryAccess;
import java.util.Set;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.context.junit4.SpringRunner;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.client.MockRestServiceServer;

@RunWith(SpringRunner.class)
@SpringBootTest(classes = {AuthenticatedRestTemplateTest.class, UserClient.class})
public class UserClientTest {
  @Autowired UserClient userClient;
  @Autowired AuthenticatedRestTemplate authenticatedRestTemplate;
  private MockRestServiceServer server;

  @Before
  public void expectLookup() {
    server = MockRestServiceServer.bindTo(authenticatedRestTemplate.getRestTemplate()).build();
    server
        .expect(method(HttpMethod.GET))
        .andExpect(queryParam("username", "catalog-service"))
        .andRespond(
            withSuccess(
                """
            {"content":[{"id":7,"username":"catalog-service","enabled":true,
              "canTranslateAllLocales":false,"commonName":"Catalog"}]}
            """,
                MediaType.APPLICATION_JSON));
  }

  @Test
  public void clearsScopeAndRestoresRoleInOnePatch() throws Exception {
    expectPatch(
        """
        {"authorities":[{"authority":"ROLE_ADMIN"}],"repositoryAccess":null}
        """);
    userClient.updateUserByUsername(
        "catalog-service", null, Role.ROLE_ADMIN, null, null, null, null);
    server.verify();
  }

  @Test
  public void grantCanBeResetWithoutChangingTheRole() throws Exception {
    expectPatch(
        """
        {"repositoryAccess":null}
        """);
    userClient.updateUserByUsername("catalog-service", null, null, null, null, null, null);
    server.verify();
  }

  @Test
  public void replacesGrantWithOnlyTheSpecifiedObject() throws Exception {
    expectPatch(
        """
        {"repositoryAccess":{"accessToAll":false,"allowList":[7]}}
        """);
    userClient.updateUserByUsername(
        "catalog-service", null, null, null, null, null, new RepositoryAccess(false, Set.of(7L)));
    server.verify();
  }

  @Test
  public void ordinaryUpdatesOmitTheGrantAndPreserveLegacyLocaleSettings() throws Exception {
    expectPatch(
        """
        {"commonName":"New name","canTranslateAllLocales":false,"userLocales":[]}
        """);
    userClient.updateUserByUsername("catalog-service", null, null, null, null, "New name");
    server.verify();
  }

  private void expectPatch(String body) {
    server
        .expect(requestTo(endsWith("/api/users/7")))
        .andExpect(method(HttpMethod.PATCH))
        .andExpect(content().json(body, JsonCompareMode.STRICT))
        .andRespond(withSuccess());
  }
}
