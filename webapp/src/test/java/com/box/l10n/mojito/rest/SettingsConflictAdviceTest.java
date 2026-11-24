package com.box.l10n.mojito.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.rest.repository.RepositoryGenerationWS;
import com.box.l10n.mojito.service.repository.RepositoryGenerationService;
import jakarta.servlet.ServletException;
import java.sql.SQLException;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

public class SettingsConflictAdviceTest {
  private static final String PATH = "/api/repositories/7/generation-excluded-locales/override";

  @Test
  public void springDuplicateKeyIsAConflictWithoutDatabaseDetails() throws Exception {
    assertConflict(new DuplicateKeyException("private database details"));
  }

  @Test
  public void mysqlDuplicateDuringJpaFlushIsAConflict() throws Exception {
    assertConflict(
        new ConstraintViolationException(
            "private database details",
            new SQLException("duplicate", "23000", 1062),
            "example_key"));
  }

  @Test
  public void wrappedJpaCommitDuplicateUsesSettingsConflictHandling() throws Exception {
    var duplicate =
        new ConstraintViolationException(
            "private database details",
            new SQLException("duplicate", "23000", 1062),
            "example_key");
    assertConflict(
        new org.springframework.transaction.TransactionSystemException(
            "Commit failed",
            new jakarta.persistence.RollbackException("Transaction rolled back", duplicate)));
  }

  @Test
  public void standardDuplicateSqlStateIsAConflict() throws Exception {
    assertConflict(
        new DataIntegrityViolationException(
            "private database details", new SQLException("duplicate", "23505")));
  }

  @Test
  public void foreignKeyAndNotNullFailuresAreNotMisreportedAsConflicts() throws Exception {
    for (var sql :
        new SQLException[] {
          new SQLException("foreign key", "23000", 1452),
          new SQLException("not null", "23000", 1048),
          new SQLException("foreign key", "23503"),
          new SQLException("not null", "23502")
        }) {
      var failure = new DataIntegrityViolationException("invalid settings storage", sql);
      var error = assertThrows(ServletException.class, () -> request(mvc(failure)));
      assertThat(error.getCause()).isSameAs(failure);
    }
  }

  @Test
  public void unrelatedControllersKeepTheirExistingFailureHandling() {
    var mvc =
        MockMvcBuilders.standaloneSetup(new UnrelatedController())
            .setControllerAdvice(new SettingsConflictAdvice(), new OptimisticConflictAdvice())
            .build();
    var failure = assertThrows(ServletException.class, () -> mvc.perform(post("/test/unrelated")));
    assertThat(failure.getCause()).isInstanceOf(DuplicateKeyException.class);
  }

  private void assertConflict(RuntimeException failure) throws Exception {
    var response =
        request(mvc(failure))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409))
            .andExpect(
                jsonPath("$.message")
                    .value("A matching setting already exists. Refresh and retry."))
            .andReturn()
            .getResponse();
    assertThat(response.getContentAsString()).doesNotContain("private", "example_key", "duplicate");
  }

  private MockMvc mvc(RuntimeException failure) throws Exception {
    var generation = mock(RepositoryGenerationService.class);
    when(generation.updateOverride(eq(7L), any())).thenThrow(failure);
    return MockMvcBuilders.standaloneSetup(new RepositoryGenerationWS(generation))
        .setControllerAdvice(new SettingsConflictAdvice(), new OptimisticConflictAdvice())
        .build();
  }

  private org.springframework.test.web.servlet.ResultActions request(MockMvc mvc) throws Exception {
    return mvc.perform(
        put(PATH).contentType(MediaType.APPLICATION_JSON).content("{\"overrideLocaleTags\":[]}"));
  }

  @RestController
  static class UnrelatedController {
    @PostMapping("/test/unrelated")
    public void write() {
      throw new DuplicateKeyException("unrelated failure");
    }
  }
}
