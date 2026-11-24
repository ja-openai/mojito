package com.box.l10n.mojito.rest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.persistence.OptimisticLockException;
import org.junit.Test;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

public class OptimisticConflictAdviceTest {
  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(new ConflictingController())
          .setControllerAdvice(new OptimisticConflictAdvice())
          .build();

  @Test
  public void springOptimisticFailureReturns409WithSafeRetryMessage() throws Exception {
    assertConflict("/test/optimistic/spring");
  }

  @Test
  public void jpaOptimisticFailureReturns409WithSafeRetryMessage() throws Exception {
    assertConflict("/test/optimistic/jpa");
  }

  private void assertConflict(String path) throws Exception {
    var response =
        mvc.perform(post(path))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.status").value(409))
            .andExpect(jsonPath("$.error").value("Conflict"))
            .andExpect(
                jsonPath("$.message").value("The data changed while saving. Refresh and retry."))
            .andReturn()
            .getResponse();
    assertThat(response.getContentAsString())
        .doesNotContain("example-row", "Database details", "OptimisticLock");
  }

  @RestController
  static class ConflictingController {
    @PostMapping("/test/optimistic/spring")
    public void springConflict() {
      throw new ObjectOptimisticLockingFailureException("example-row", 1L);
    }

    @PostMapping("/test/optimistic/jpa")
    public void jpaConflict() {
      throw new OptimisticLockException("Database details must not be returned");
    }
  }
}
