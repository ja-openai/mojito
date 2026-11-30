package com.box.l10n.mojito.service.translation.sourcechange;

import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeModels.*;
import static com.box.l10n.mojito.service.translation.sourcechange.SourceChangeService.*;

import com.box.l10n.mojito.entity.security.user.User;
import com.box.l10n.mojito.json.ObjectMapper;
import com.box.l10n.mojito.rest.textunit.TextUnitSearchBody;
import com.box.l10n.mojito.rest.textunit.TextUnitSearchRequestMapper;
import com.box.l10n.mojito.service.tm.search.TextUnitSearcher;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.springframework.stereotype.Service;

/** Read-only, source-keyset pagination of the exact Workbench search, with literal proposals. */
@Service
public class SourceChangeSearchService {
  private static final int MAX_SEARCH_CHARACTERS = 100_000;
  private static final int MAX_SELECTORS = 10_000;
  private final SourceChangeService bundles;
  private final TextUnitSearcher searcher;
  private final SourceChangeJson json;
  private final ObjectMapper strictMapper;

  public SourceChangeSearchService(
      SourceChangeService bundles, TextUnitSearcher searcher, SourceChangeJson json) {
    this.bundles = bundles;
    this.searcher = searcher;
    this.json = json;
    strictMapper = new ObjectMapper();
    strictMapper.enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES);
    strictMapper.enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES);
    strictMapper.disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT);
    strictMapper.disable(MapperFeature.ALLOW_COERCION_OF_SCALARS);
  }

  public User requireCurrentAdmin() {
    return bundles.requireCurrentAdmin();
  }

  public SearchExportResult searchExport(SearchExportRequest request) {
    User operator = requireCurrentAdmin();
    if (request == null || request.search() == null || !request.search().isObject())
      throw invalid("search must be the current Workbench search object");
    if (request.find() == null
        || request.find().isEmpty()
        || request.find().length() > MAX_TEXT_CHARACTERS
        || request.replacement() == null
        || request.replacement().length() > MAX_TEXT_CHARACTERS)
      throw invalid("find must be nonempty and replacement must be present within the text limit");
    if (request.find().equals(request.replacement()))
      throw invalid("find and replacement must differ");
    validateLocales(request.locales());
    TextUnitSearchBody body = parseSearch((ObjectNode) request.search());
    String fingerprint =
        json.hash(new Scope(body, request.find(), request.replacement(), request.locales()));
    Cursor cursor = readCursor(request.cursor());
    if (request.cursor() != null && cursor == null) throw invalid("Invalid search cursor");
    String importId =
        cursor == null
            ? request.importId() == null ? UUID.randomUUID().toString() : request.importId()
            : cursor.importId();
    validateImportId(importId);
    if (request.importId() != null && !request.importId().equals(importId))
      throw invalid("Cursor importId differs");
    if (cursor != null
        && (!Objects.equals(cursor.ownerId(), operator.getId())
            || !Objects.equals(cursor.fingerprint(), fingerprint)
            || cursor.afterId() < 0
            || cursor.maximumId() < cursor.afterId()))
      throw invalid("Cursor does not match this search and replacement");
    var parameters = TextUnitSearchRequestMapper.toParameters(body);
    // Workbench explicitly searches the root locale when requested; preserve that behavior.
    parameters.setRootLocaleExcluded(false);
    Long maximum =
        cursor == null
            ? searcher.maxMatchingSourceId(parameters)
            : Long.valueOf(cursor.maximumId());
    if (maximum == null) return empty(importId);
    long after = cursor == null ? 0 : cursor.afterId();
    List<Long> candidates = searcher.searchSourceIds(parameters, after, maximum, MAX_STRINGS + 1);
    boolean more = candidates.size() > MAX_STRINGS;
    List<Long> pageIds = candidates.subList(0, Math.min(candidates.size(), MAX_STRINGS));
    if (pageIds.isEmpty()) return empty(importId);
    ImportRequest exported =
        bundles.export(new ExportRequest(List.copyOf(pageIds), request.locales()));
    var changed = new ArrayList<SourceBundle>();
    for (SourceBundle source : exported.strings()) {
      String replacement = replace(source.source(), request.find(), request.replacement());
      if (replacement.equals(source.source())) continue;
      changed.add(
          new SourceBundle(
              source.itemId(),
              source.tmTextUnitId(),
              source.assetId(),
              source.assetPath(),
              source.repositoryName(),
              source.name(),
              source.source(),
              source.comment(),
              source.pluralForm(),
              source.pluralFormOther(),
              replacement,
              source.translations()));
    }
    var bundle = new ImportRequest(importId, true, List.copyOf(changed), null);
    if (!changed.isEmpty()) SourceChangeService.validate(bundle);
    String next =
        more
            ? writeCursor(
                new Cursor(importId, operator.getId(), fingerprint, pageIds.getLast(), maximum))
            : null;
    return new SearchExportResult(bundle, next, pageIds.size(), pageIds.size() - changed.size());
  }

  private TextUnitSearchBody parseSearch(ObjectNode input) {
    if (input.toString().length() > MAX_SEARCH_CHARACTERS)
      throw invalid("Search exceeds character limit");
    ObjectNode normalized = input.deepCopy();
    // Display-page settings are intentionally excluded from the complete search scope.
    normalized.remove(List.of("offset", "limit", "orderedByTextUnitId"));
    TextUnitSearchBody body;
    try {
      body = strictMapper.convertValue(normalized, TextUnitSearchBody.class);
    } catch (IllegalArgumentException failure) {
      throw invalid("Invalid or unsupported Workbench search filter");
    }
    body.setLimit(null);
    body.setOffset(null);
    body.setOrderedByTextUnitId(false);
    if (empty(body.getRepositoryIds())
        && empty(body.getRepositoryNames())
        && empty(body.getTmTextUnitIds()))
      throw invalid("Search requires repositoryIds, repositoryNames or tmTextUnitIds");
    ids(body.getRepositoryIds());
    ids(body.getTmTextUnitIds());
    strings(body.getRepositoryNames());
    strings(body.getLocaleTags());
    if (body.getBranchId() != null) positive(body.getBranchId(), "branchId");
    if (body.getSearchType() == null) throw invalid("searchType cannot be null");
    if (body.getTextSearch() != null) {
      var text = body.getTextSearch();
      if (text.getOperator() == null
          || text.getPredicates() == null
          || text.getPredicates().size() > 100) throw invalid("Invalid compound search");
      for (var predicate : text.getPredicates()) {
        if (predicate == null
            || predicate.getField() == null
            || predicate.getSearchType() == null
            || predicate.getValue() == null) throw invalid("Invalid search predicate");
      }
    }
    return body;
  }

  private static boolean empty(List<?> values) {
    return values == null || values.isEmpty();
  }

  private static void ids(List<Long> values) {
    if (values == null) return;
    if (values.size() > MAX_SELECTORS) throw invalid("Too many search selectors");
    for (Long value : values) positive(value, "Search ID");
  }

  private static void strings(List<String> values) {
    if (values == null) return;
    if (values.size() > MAX_SELECTORS) throw invalid("Too many search selectors");
    if (values.stream().anyMatch(value -> value == null || value.isBlank()))
      throw invalid("Search selectors must not be blank");
  }

  private static void validateImportId(String importId) {
    if (importId == null) throw invalid("importId must be a canonical UUID");
    try {
      if (!UUID.fromString(importId).toString().equals(importId))
        throw invalid("importId must be a canonical UUID");
    } catch (IllegalArgumentException failure) {
      throw invalid("importId must be a canonical UUID");
    }
  }

  private Cursor readCursor(String value) {
    if (value == null) return null;
    if (value.isBlank() || value.length() > 4096) throw invalid("Invalid search cursor");
    try {
      return json.read(
          new String(Base64.getUrlDecoder().decode(value), StandardCharsets.UTF_8), Cursor.class);
    } catch (RuntimeException failure) {
      throw invalid("Invalid search cursor");
    }
  }

  private String writeCursor(Cursor value) {
    return Base64.getUrlEncoder()
        .withoutPadding()
        .encodeToString(json.write(value).getBytes(StandardCharsets.UTF_8));
  }

  private SearchExportResult empty(String importId) {
    return new SearchExportResult(new ImportRequest(importId, true, List.of(), null), null, 0, 0);
  }

  private static String replace(String source, String find, String replacement) {
    long size = source.length();
    for (int index = source.indexOf(find);
        index >= 0;
        index = source.indexOf(find, index + find.length())) {
      size += (long) replacement.length() - find.length();
      if (size > MAX_TEXT_CHARACTERS)
        throw invalid("Replacement would exceed the source text limit");
    }
    return source.replace(find, replacement);
  }

  private record Scope(
      TextUnitSearchBody search, String find, String replacement, List<String> locales) {}

  private record Cursor(
      String importId, Long ownerId, String fingerprint, long afterId, long maximumId) {}
}
