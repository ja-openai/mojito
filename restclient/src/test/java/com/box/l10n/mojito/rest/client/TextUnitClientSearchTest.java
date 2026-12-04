package com.box.l10n.mojito.rest.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.content;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import com.box.l10n.mojito.rest.client.TextUnitClient.GlossaryStatusFilter;
import com.box.l10n.mojito.rest.client.TextUnitClient.SearchType;
import com.box.l10n.mojito.rest.client.TextUnitClient.StatusFilter;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextSearch;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextSearchField;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextSearchOperator;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextSearchPredicate;
import com.box.l10n.mojito.rest.client.TextUnitClient.TextUnitSearchBody;
import com.box.l10n.mojito.rest.resttemplate.AuthenticatedRestTemplate;
import com.box.l10n.mojito.rest.resttemplate.AuthenticatedRestTemplateTest;
import java.time.ZonedDateTime;
import java.util.List;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.junit4.SpringRunner;
import org.springframework.test.web.client.MockRestServiceServer;

@RunWith(SpringRunner.class)
@SpringBootTest(classes = {AuthenticatedRestTemplateTest.class, TextUnitClient.class})
public class TextUnitClientSearchTest {
  @Autowired TextUnitClient textUnitClient;
  @Autowired AuthenticatedRestTemplate authenticatedRestTemplate;

  @Test
  public void leavesAnUnspecifiedCompoundOperatorAndMatchTypeToWorkbench() {
    var server = MockRestServiceServer.bindTo(authenticatedRestTemplate.getRestTemplate()).build();
    var scope = new TextUnitSearchBody();
    scope.setTextSearch(
        new TextSearch(
            null, List.of(new TextSearchPredicate(TextSearchField.SOURCE, null, "New"))));
    server
        .expect(requestTo(endsWith("/api/textunits/search")))
        .andExpect(
            content()
                .json(
                    """
{"textSearch":{"predicates":[{"field":"source","value":"New"}]}}
"""))
        .andExpect(jsonPath("$.textSearch.operator").doesNotHaveJsonPath())
        .andExpect(jsonPath("$.textSearch.predicates[0].searchType").doesNotHaveJsonPath())
        .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON));
    assertThat(textUnitClient.searchTextUnits(scope)).isEmpty();
    server.verify();
  }

  @Test
  public void sendsWorkbenchSearchFiltersAndPreciseDateBounds() {
    var server = MockRestServiceServer.bindTo(authenticatedRestTemplate.getRestTemplate()).build();
    var scope = new TextUnitSearchBody();
    scope.setRepositoryIds(List.of(1L));
    scope.setAssetTextUnitUsages("main.tsx");
    scope.setGlossaryStatusFilter(GlossaryStatusFilter.APPROVED);
    scope.setStatusFilter(StatusFilter.NOT_ACCEPTED);
    scope.setOrderedByTextUnitId(true);
    scope.setTmTextUnitCreatedAfter(ZonedDateTime.parse("2025-01-02T01:02:03.123456Z"));
    scope.setTextSearch(
        new TextSearch(
            TextSearchOperator.OR,
            List.of(
                new TextSearchPredicate(TextSearchField.STRING_ID, SearchType.ILIKE, "menu%"),
                new TextSearchPredicate(TextSearchField.SOURCE, SearchType.EXACT, "New"))));
    server
        .expect(requestTo(endsWith("/api/textunits/search")))
        .andExpect(
            content()
                .json(
                    """
{"repositoryIds":[1],"assetTextUnitUsages":"main.tsx","orderedByTextUnitId":true,
 "glossaryStatusFilter":"APPROVED","statusFilter":"NOT_ACCEPTED","tmTextUnitCreatedAfter":"2025-01-02T01:02:03.123456Z",
 "textSearch":{"operator":"OR","predicates":[
   {"field":"stringId","searchType":"ILIKE","value":"menu%"},
   {"field":"source","searchType":"EXACT","value":"New"}]}}
"""))
        .andRespond(withSuccess("[{\"tmTextUnitId\":7}]", MediaType.APPLICATION_JSON));
    assertThat(textUnitClient.searchTextUnits(scope))
        .extracting(TextUnitClient.TextUnit::tmTextUnitId)
        .containsExactly(7L);
    server.verify();
  }
}
