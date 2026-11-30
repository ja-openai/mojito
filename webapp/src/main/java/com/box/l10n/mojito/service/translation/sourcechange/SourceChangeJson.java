package com.box.l10n.mojito.service.translation.sourcechange;

import com.box.l10n.mojito.json.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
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
    try {
      return HexFormat.of()
          .formatHex(
              MessageDigest.getInstance("SHA-256")
                  .digest(write(value).getBytes(StandardCharsets.UTF_8)));
    } catch (NoSuchAlgorithmException impossible) {
      throw new IllegalStateException(impossible);
    }
  }
}
