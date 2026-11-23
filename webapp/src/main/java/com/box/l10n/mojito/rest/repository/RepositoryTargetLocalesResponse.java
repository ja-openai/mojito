package com.box.l10n.mojito.rest.repository;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

public record RepositoryTargetLocalesResponse(
    String sourceLocaleTag,
    List<String> targetLocaleTags,
    List<String> globalLocaleTags,
    @JsonInclude(JsonInclude.Include.ALWAYS) List<String> overrideLocaleTags) {}
