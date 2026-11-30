package com.box.l10n.mojito.service.review;

import com.box.l10n.mojito.entity.review.ReviewProjectNotificationOutbox;
import java.time.ZonedDateTime;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.rest.core.annotation.RepositoryRestResource;

@RepositoryRestResource(exported = false)
public interface ReviewProjectNotificationOutboxRepository
    extends JpaRepository<ReviewProjectNotificationOutbox, Long> {
  @Query(
      "select n.id from ReviewProjectNotificationOutbox n where n.sentDate is null and n.availableAt <= :now order by n.availableAt, n.id")
  List<Long> findReady(@Param("now") ZonedDateTime now, Pageable pageable);

  @Modifying
  @Query(
      "update ReviewProjectNotificationOutbox n set n.leaseToken = :token, n.availableAt = :until, n.attempts = n.attempts + 1 where n.id = :id and n.sentDate is null and n.availableAt <= :now")
  int claim(
      @Param("id") Long id,
      @Param("token") String token,
      @Param("now") ZonedDateTime now,
      @Param("until") ZonedDateTime until);

  @Modifying
  @Query(
      "update ReviewProjectNotificationOutbox n set n.sentDate = :now, n.leaseToken = null, n.lastError = null where n.id = :id and n.sentDate is null and n.leaseToken = :token")
  int complete(@Param("id") Long id, @Param("token") String token, @Param("now") ZonedDateTime now);

  @Modifying
  @Query(
      "update ReviewProjectNotificationOutbox n set n.availableAt = :next, n.leaseToken = null, n.lastError = :error where n.id = :id and n.sentDate is null and n.leaseToken = :token")
  int retry(
      @Param("id") Long id,
      @Param("token") String token,
      @Param("next") ZonedDateTime next,
      @Param("error") String error);
}
