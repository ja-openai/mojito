package com.box.l10n.mojito.service.tm;

import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Optimistic read/write fences for one source and locale, including absent translations. */
@Service
public class TMTextUnitRevisionService {
  private final JdbcTemplate jdbc;
  private final EntityManager entities;

  public TMTextUnitRevisionService(JdbcTemplate jdbc, EntityManager entities) {
    this.jdbc = jdbc;
    this.entities = entities;
  }

  /** Read the registered fence revision, or a preview snapshot without registering or writing. */
  @Transactional(readOnly = true)
  public long currentRevision(Long sourceId, Long localeId) {
    State state = (State) TransactionSynchronizationManager.getResource(this);
    if (state != null) {
      Long captured = state.revisions.get(new Key(sourceId, localeId));
      if (captured != null) return captured;
    }
    var found =
        jdbc.queryForList(
            "select revision from tm_text_unit_revision where source_id = ? and locale_id = ?",
            Long.class,
            sourceId,
            localeId);
    return found.isEmpty() ? 0L : found.getFirst();
  }

  /**
   * Register before reading the current target or policy. Returns true only for the first read in
   * this transaction, allowing callers to refresh preloaded entities without discarding their own
   * subsequent writes. Preview/read-only operations must not call this method.
   */
  @Transactional(propagation = Propagation.MANDATORY)
  public boolean watch(Long sourceId, Long localeId) {
    if (sourceId == null || sourceId <= 0 || localeId == null || localeId <= 0) {
      throw new IllegalArgumentException("Invalid translation revision key");
    }
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || !TransactionSynchronizationManager.isSynchronizationActive()
        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
      throw new IllegalStateException("Translation revisions require a writable transaction");
    }
    State state = (State) TransactionSynchronizationManager.getResource(this);
    if (state == null) {
      state = new State();
      TransactionSynchronizationManager.bindResource(this, state);
      TransactionSynchronizationManager.registerSynchronization(state);
    }
    if (state.fencing) {
      throw new IllegalStateException("Translation access after final revision validation");
    }
    Key key = new Key(sourceId, localeId);
    if (state.revisions.containsKey(key)) return false;
    var revisions =
        jdbc.queryForList(
            "select revision from tm_text_unit_revision where source_id = ? and locale_id = ?",
            Long.class,
            sourceId,
            localeId);
    long revision;
    if (revisions.isEmpty()) {
      // A racing first registration loses the unique insert and rolls back its whole transaction.
      // This guard never creates a current translation or changes missing/deleted semantics.
      try {
        jdbc.update(
            "insert into tm_text_unit_revision (source_id, locale_id, revision) values (?, ?, 0)",
            sourceId,
            localeId);
      } catch (DuplicateKeyException race) {
        throw new ObjectOptimisticLockingFailureException(
            "Translation revision", sourceId + ":" + localeId, race);
      }
      revision = 0L;
    } else {
      revision = revisions.getFirst();
    }
    state.revisions.put(key, revision);
    return true;
  }

  private record Key(Long sourceId, Long localeId) implements Comparable<Key> {
    @Override
    public int compareTo(Key other) {
      int source = sourceId.compareTo(other.sourceId);
      return source == 0 ? localeId.compareTo(other.localeId) : source;
    }
  }

  private final class State implements TransactionSynchronization {
    private final Map<Key, Long> revisions = new TreeMap<>();
    private boolean fencing;

    @Override
    public void suspend() {
      TransactionSynchronizationManager.unbindResource(TMTextUnitRevisionService.this);
    }

    @Override
    public void resume() {
      TransactionSynchronizationManager.bindResource(TMTextUnitRevisionService.this, this);
    }

    @Override
    public void beforeCommit(boolean readOnly) {
      fencing = true;
      // Flush target/policy writes before the final fences. JDBC uses the same transaction-bound
      // connection as JPA; any failed fence rolls back those writes and successful earlier fences.
      entities.flush();
      for (var entry : revisions.entrySet()) {
        Key key = entry.getKey();
        int changed =
            jdbc.update(
                "update tm_text_unit_revision set revision = revision + 1"
                    + " where source_id = ? and locale_id = ? and revision = ?",
                key.sourceId(),
                key.localeId(),
                entry.getValue());
        if (changed != 1) {
          throw new ObjectOptimisticLockingFailureException(
              "Translation revision", key.sourceId() + ":" + key.localeId());
        }
      }
    }

    @Override
    public void afterCompletion(int status) {
      if (TransactionSynchronizationManager.getResource(TMTextUnitRevisionService.this) == this) {
        TransactionSynchronizationManager.unbindResource(TMTextUnitRevisionService.this);
      }
    }
  }
}
