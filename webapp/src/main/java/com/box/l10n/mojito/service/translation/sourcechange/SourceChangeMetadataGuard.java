package com.box.l10n.mojito.service.translation.sourcechange;

import com.box.l10n.mojito.entity.Asset;
import com.box.l10n.mojito.entity.AssetExtraction;
import com.box.l10n.mojito.entity.Repository;
import com.box.l10n.mojito.entity.RepositoryLocale;
import com.box.l10n.mojito.entity.TMTextUnit;
import jakarta.persistence.EntityManager;
import java.util.Map;
import java.util.TreeMap;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Final conditional writes protect metadata read by preparation; ordinary locale writes do not use
 * this guard.
 */
@Service
public class SourceChangeMetadataGuard {
  private final JdbcTemplate jdbc;
  private final EntityManager entities;

  public SourceChangeMetadataGuard(JdbcTemplate jdbc, EntityManager entities) {
    this.jdbc = jdbc;
    this.entities = entities;
  }

  public void watch(TMTextUnit unit) {
    watch("tm_text_unit", unit.getId(), unit.getRowVersion());
  }

  public void watch(Asset asset) {
    watch("asset", asset.getId(), asset.getRowVersion());
  }

  public void watch(AssetExtraction extraction) {
    watch("asset_extraction", extraction.getId(), extraction.getVersion());
  }

  public void watch(Repository repository) {
    watch("repository", repository.getId(), repository.getRowVersion());
  }

  public void watch(RepositoryLocale locale) {
    watch("repository_locale", locale.getId(), locale.getRowVersion());
  }

  private void watch(String table, Long id, long revision) {
    if (id == null
        || !TransactionSynchronizationManager.isActualTransactionActive()
        || !TransactionSynchronizationManager.isSynchronizationActive()
        || TransactionSynchronizationManager.isCurrentTransactionReadOnly()) {
      throw new IllegalStateException(
          "Metadata validation requires a persisted row and writable transaction");
    }
    State state = (State) TransactionSynchronizationManager.getResource(this);
    if (state == null) {
      state = new State();
      TransactionSynchronizationManager.bindResource(this, state);
      TransactionSynchronizationManager.registerSynchronization(state);
    }
    if (state.fencing)
      throw new IllegalStateException("Metadata access after final revision validation");
    Long previous = state.revisions.putIfAbsent(new Key(table, id), revision);
    if (previous != null && previous != revision) {
      throw new ObjectOptimisticLockingFailureException(table, id);
    }
  }

  private record Key(String table, Long id) implements Comparable<Key> {
    @Override
    public int compareTo(Key other) {
      int tableOrder = table.compareTo(other.table);
      return tableOrder == 0 ? id.compareTo(other.id) : tableOrder;
    }
  }

  private final class State implements TransactionSynchronization {
    private final Map<Key, Long> revisions = new TreeMap<>();
    private boolean fencing;

    @Override
    public void suspend() {
      TransactionSynchronizationManager.unbindResource(SourceChangeMetadataGuard.this);
    }

    @Override
    public void resume() {
      TransactionSynchronizationManager.bindResource(SourceChangeMetadataGuard.this, this);
    }

    @Override
    public void beforeCommit(boolean readOnly) {
      fencing = true;
      entities.flush();
      for (var entry : revisions.entrySet()) {
        Key key = entry.getKey();
        String version = key.table().equals("asset_extraction") ? "version" : "row_version";
        // Table names come only from the fixed overloads above, never from request data.
        int changed =
            jdbc.update(
                "update "
                    + key.table()
                    + " set "
                    + version
                    + " = "
                    + version
                    + " + 1 where id = ? and "
                    + version
                    + " = ?",
                key.id(),
                entry.getValue());
        if (changed != 1) throw new ObjectOptimisticLockingFailureException(key.table(), key.id());
      }
    }

    @Override
    public void afterCompletion(int status) {
      if (TransactionSynchronizationManager.getResource(SourceChangeMetadataGuard.this) == this) {
        TransactionSynchronizationManager.unbindResource(SourceChangeMetadataGuard.this);
      }
    }
  }
}
