package com.box.l10n.mojito.security;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.junit.Test;

public class RepositoryAccessTest {
  private final ObjectMapper json = new ObjectMapper();

  record OldGrant(boolean accessToAll, Set<Long> allowList) {}

  @Test
  public void existingGrantsKeepTheirWireFormatAndMeaning() throws Exception {
    var old = json.readTree("{\"accessToAll\":false,\"allowList\":[2]}");
    var grant = json.treeToValue(old, RepositoryAccess.class);
    assertEquals(new RepositoryAccess(false, Set.of(2L)), grant);
    assertTrue(grant.allows(2));
    assertFalse(grant.allows(3));
    assertEquals(old, json.readTree(json.writeValueAsString(grant)));
  }

  @Test
  public void olderReadersThatIgnoreTheDenyListSeeAnEmptyAllowList() throws Exception {
    var grant = new RepositoryAccess(false, Set.of(), Set.of(5L));
    String serialized = json.writeValueAsString(grant);
    assertEquals(grant, json.readValue(serialized, RepositoryAccess.class));
    OldGrant old =
        json.readerFor(OldGrant.class)
            .without(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .readValue(serialized);
    assertFalse(old.accessToAll());
    assertTrue(old.allowList().isEmpty());
  }

  @Test
  public void storedAllowListRestrictsAllAndDenialsWin() throws Exception {
    for (boolean all : new boolean[] {false, true}) {
      var grant =
          json.readValue(
              """
          {"accessToAll":%s,"allowList":[4,5],"denyList":[5,6]}
          """
                  .formatted(all),
              RepositoryAccess.class);
      assertTrue(grant.allows(4));
      assertFalse(grant.allows(5));
      assertFalse(grant.allows(6));
      assertFalse(grant.allows(7));
    }
    assertFalse(new RepositoryAccess(true, Set.of(4L)).allows(7L));
    assertTrue(new RepositoryAccess(true, null).allows(7L));
    assertFalse(new RepositoryAccess(false, Set.of()).allows(7L));
  }

  @Test
  public void rejectsInvalidIds() {
    assertThrows(
        IllegalArgumentException.class, () -> new RepositoryAccess(false, Set.of(), Set.of(0L)));
  }
}
