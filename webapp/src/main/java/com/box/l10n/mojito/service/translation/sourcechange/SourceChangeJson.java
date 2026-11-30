package com.box.l10n.mojito.service.translation.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import org.apache.commons.codec.digest.DigestUtils;
import org.springframework.stereotype.Component;

/** Canonical record serialization used for immutable request fingerprints and receipts. */
@Component
public class SourceChangeJson {
  private final ObjectMapper mapper;

  public SourceChangeJson(ObjectMapper mapper) {
    this.mapper = mapper;
  }

  public String write(Object value) {
    return mapper.writeValueAsStringUnchecked(value);
  }

  public <T> T read(String json, Class<T> type) {
    return mapper.readValueUnchecked(json, type);
  }

  public String hash(Object value) {
    return DigestUtils.sha256Hex(write(value));
  }
}
