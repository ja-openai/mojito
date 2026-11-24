package com.box.l10n.mojito.service.repository;

import com.box.l10n.mojito.entity.GenerationExcludedLocaleTagsConverter;
import com.box.l10n.mojito.entity.Repository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityNotFoundException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Global locale storage and the optimistic epoch shared by settings and membership writers. */
@org.springframework.stereotype.Repository
public class TranslationLocaleSettingsStore {
  private final JdbcTemplate jdbc;
  private final EntityManager entities;
  private final GenerationExcludedLocaleTagsConverter converter =
      new GenerationExcludedLocaleTagsConverter();

  @Autowired
  public TranslationLocaleSettingsStore(JdbcTemplate jdbc, EntityManager entities) {
    this.jdbc = jdbc;
    this.entities = entities;
  }

  /** JDBC-only installations and fixtures need no persistence-context flush. */
  public TranslationLocaleSettingsStore(JdbcTemplate jdbc) {
    this(jdbc, null);
  }

  public List<String> getLocaleTags() {
    return converter.convertToEntityAttribute(
        jdbc.queryForObject(
            "select target_locale_tags_json from translation_locale_settings where id = 1",
            String.class));
  }

  /**
   * Register before any settings/member reads; nested writers share one final conditional write.
   */
  public List<String> watchLocaleTags() {
    watch();
    return getLocaleTags();
  }

  public void watch() {
    state();
  }

  public boolean isDetached(Object entity) {
    return entities != null && entity != null && !entities.contains(entity);
  }

  /**
   * Refresh request-cached state once, before modifying it; nested writers retain their own edits.
   */
  public void refreshForWrite(Object entity) {
    State state = state();
    if (entity == null
        || !state.refreshed.add(entity)
        || entities == null
        || !entities.contains(entity)) return;
    try {
      entities.refresh(entity);
    } catch (EntityNotFoundException missing) {
      throw new ObjectOptimisticLockingFailureException(entity.getClass(), null, missing);
    }
    if (entity instanceof Repository repository) {
      repository.getRepositoryLocales().forEach(this::refreshForWrite);
      repository.getAssetIntegrityCheckers().forEach(this::refreshForWrite);
      refreshForWrite(repository.getRepositoryStatistic());
    }
  }

  /** Do not refresh a row just created by this transaction when a nested writer sees it. */
  public void created(Object entity) {
    state().refreshed.add(entity);
  }

  public void saveLocaleTags(List<String> tags) {
    watch();
    if (jdbc.update(
            "update translation_locale_settings set target_locale_tags_json = ? where id = 1",
            converter.convertToDatabaseColumn(tags))
        != 1) throw new IllegalStateException("Global translation locale settings are missing");
  }

  private State state() {
    if (!TransactionSynchronizationManager.isActualTransactionActive()
        || !TransactionSynchronizationManager.isSynchronizationActive()
        || TransactionSynchronizationManager.isCurrentTransactionReadOnly())
      throw new IllegalStateException("Settings writes require a writable transaction");
    var state = (State) TransactionSynchronizationManager.getResource(this);
    if (state == null) {
      long revision =
          jdbc.queryForObject(
              "select row_version from translation_locale_settings where id = 1", Long.class);
      state = new State(revision);
      TransactionSynchronizationManager.bindResource(this, state);
      TransactionSynchronizationManager.registerSynchronization(state);
    }
    if (state.fencing)
      throw new IllegalStateException("Settings access after final revision validation");
    return state;
  }

  private final class State implements TransactionSynchronization {
    private final long revision;
    private final Set<Object> refreshed = Collections.newSetFromMap(new IdentityHashMap<>());
    private boolean fencing;

    State(long revision) {
      this.revision = revision;
    }

    @Override
    public void suspend() {
      TransactionSynchronizationManager.unbindResource(TranslationLocaleSettingsStore.this);
    }

    @Override
    public void resume() {
      TransactionSynchronizationManager.bindResource(TranslationLocaleSettingsStore.this, this);
    }

    @Override
    public void beforeCommit(boolean readOnly) {
      fencing = true;
      if (entities != null) entities.flush();
      if (jdbc.update(
              "update translation_locale_settings set row_version = row_version + 1 where id = 1 and row_version = ?",
              revision)
          != 1) throw new ObjectOptimisticLockingFailureException("Settings", 1L);
    }

    @Override
    public void afterCompletion(int status) {
      if (TransactionSynchronizationManager.getResource(TranslationLocaleSettingsStore.this)
          == this)
        TransactionSynchronizationManager.unbindResource(TranslationLocaleSettingsStore.this);
    }
  }
}
