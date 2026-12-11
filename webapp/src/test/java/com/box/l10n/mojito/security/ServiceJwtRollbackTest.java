package com.box.l10n.mojito.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.box.l10n.mojito.rest.WSTestBase;
import com.box.l10n.mojito.rest.client.UserClient;
import com.box.l10n.mojito.rest.security.UserProfile;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import org.junit.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.TestPropertySource;

@Import(ServiceJwtRollbackTest.LocalIssuer.class)
@TestPropertySource(
    properties = {
      "l10n.security.authenticationType=JWT,DATABASE",
      "spring.security.oauth2.resourceserver.jwt.issuer-uri=" + ServiceJwtRollbackTest.ISSUER,
      "spring.security.oauth2.resourceserver.jwt.audience=sample-app",
      "spring.datasource.url=jdbc:hsqldb:mem:service-jwt-rollback"
    })
public class ServiceJwtRollbackTest extends WSTestBase {
  static final String ISSUER = "https://cloudflareaccess.com.example.com";

  @TestConfiguration
  static class LocalIssuer {
    @Bean
    RSAKey signingKey() throws Exception {
      return new RSAKeyGenerator(2048).generate();
    }

    @Bean
    JwtDecoder jwtDecoder(RSAKey signingKey) throws Exception {
      var decoder = NimbusJwtDecoder.withPublicKey(signingKey.toRSAPublicKey()).build();
      decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(ISSUER));
      return decoder;
    }
  }

  @Autowired RSAKey signingKey;
  @Autowired UserClient userClient;
  @Autowired TestRestTemplate testRestTemplate;

  @Test
  public void sameSignedTokenFollowsAdminToScopedAndBack() throws Exception {
    String username = "catalog-service-" + UUID.randomUUID();
    var admin = com.box.l10n.mojito.rest.entity.Role.ROLE_ADMIN;
    userClient.createUser(username, "unused", admin, null, null, null);

    var claims =
        new JWTClaimsSet.Builder()
            .issuer(ISSUER)
            .audience("sample-app")
            .expirationTime(Date.from(Instant.now().plusSeconds(600)))
            .claim("type", "app")
            .claim("common_name", username)
            .build();
    var jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
    jwt.sign(new RSASSASigner(signingKey));
    var headers = new HttpHeaders();
    headers.setBearerAuth(jwt.serialize());
    var service = new HttpEntity<Void>(headers);
    assertAdmin(service, username);

    userClient.updateUserByUsername(
        username,
        null,
        com.box.l10n.mojito.rest.entity.Role.ROLE_USER_PUSH_PULL_BY_REPO,
        null,
        null,
        null);
    assertThat(
            testRestTemplate
                .exchange("/api/users/admin", HttpMethod.GET, service, String.class)
                .getStatusCode())
        .isEqualTo(HttpStatus.FORBIDDEN);

    userClient.updateUserByUsername(username, null, admin, null, null, null, null);
    assertAdmin(service, username);
  }

  private void assertAdmin(HttpEntity<Void> service, String username) {
    var profile =
        testRestTemplate
            .exchange("/api/users/me", HttpMethod.GET, service, UserProfile.class)
            .getBody();
    assertThat(profile.getUsername()).isEqualTo(username);
    assertThat(profile.getRole()).isEqualTo(Role.ROLE_ADMIN);
    assertThat(
            testRestTemplate
                .exchange("/api/users/admin", HttpMethod.GET, service, String.class)
                .getStatusCode())
        .isEqualTo(HttpStatus.OK);
  }
}
