package com.box.l10n.mojito.rest.repository;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.box.l10n.mojito.entity.GlobalGenerationSettings;
import com.box.l10n.mojito.entity.Locale;
import com.box.l10n.mojito.service.locale.LocaleService;
import com.box.l10n.mojito.service.repository.GlobalGenerationService;
import com.box.l10n.mojito.service.repository.GlobalGenerationSettingsRepository;
import java.util.List;
import java.util.Optional;
import org.junit.Before;
import org.junit.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

public class GlobalGenerationWSTest {

  private static final String PATH = "/api/generation-excluded-locales";

  private final LocaleService locales = mock(LocaleService.class);
  private GlobalGenerationService service;
  private MockMvc mvc;

  @Before
  public void setUp() {
    var settings = mock(GlobalGenerationSettingsRepository.class);
    when(settings.findById(1L)).thenReturn(Optional.of(new GlobalGenerationSettings()));
    service = new GlobalGenerationService(settings, locales);
    when(locales.findByBcp47Tag("en")).thenReturn(locale("en"));
    when(locales.findByBcp47Tag("fr-FR")).thenReturn(locale("fr-FR"));
    when(locales.findByBcp47Tag("FR-fr")).thenReturn(locale("fr-FR"));
    when(locales.findByBcp47Tag("ja-JP")).thenReturn(locale("ja-JP"));
    mvc = MockMvcBuilders.standaloneSetup(new GlobalGenerationWS(service)).build();
  }

  @Test
  public void exclusionsDefaultToEmptyAndSavedTagsAreCanonicalizedAndDeduplicated()
      throws Exception {
    mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    mvc.perform(
            put(PATH)
                .contentType(MediaType.APPLICATION_JSON)
                .content("[\" FR-fr \",\"fr-FR\",\"ja-JP\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.length()").value(2))
        .andExpect(jsonPath("$[0]").value("fr-FR"))
        .andExpect(jsonPath("$[1]").value("ja-JP"));
    mvc.perform(get(PATH))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0]").value("fr-FR"))
        .andExpect(jsonPath("$[1]").value("ja-JP"));
    assertEquals(List.of("fr-FR", "ja-JP"), service.getExcludedLocaleTags());
  }

  @Test
  public void emptyListClearsGlobalExclusions() throws Exception {
    service.updateExcludedLocaleTags(List.of("fr-FR"));
    mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("[]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$").isEmpty());
    mvc.perform(get(PATH)).andExpect(status().isOk()).andExpect(jsonPath("$").isEmpty());
    assertEquals(List.of(), service.getExcludedLocaleTags());
  }

  @Test
  public void anyKnownLocaleCanBeExcludedWithoutRepositoryConfiguration() throws Exception {
    mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content("[\"en\"]"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$[0]").value("en"));
    assertEquals(List.of("en"), service.getExcludedLocaleTags());
  }

  @Test
  public void invalidInputsDoNotPartiallyReplaceExistingExclusions() throws Exception {
    service.updateExcludedLocaleTags(List.of("ja-JP"));
    for (String payload :
        List.of("null", "[null]", "[\" \"]", "[\"unknown\"]", "[\"fr-FR\",\"unknown\"]")) {
      mvc.perform(put(PATH).contentType(MediaType.APPLICATION_JSON).content(payload))
          .andExpect(status().isBadRequest());
      assertEquals(List.of("ja-JP"), service.getExcludedLocaleTags());
    }
    assertThrows(IllegalArgumentException.class, () -> service.updateExcludedLocaleTags(null));
    assertEquals(List.of("ja-JP"), service.getExcludedLocaleTags());
  }

  private Locale locale(String tag) {
    Locale locale = new Locale();
    locale.setBcp47Tag(tag);
    return locale;
  }
}
