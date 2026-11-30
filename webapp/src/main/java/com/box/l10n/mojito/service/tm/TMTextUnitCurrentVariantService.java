package com.box.l10n.mojito.service.tm;

import com.box.l10n.mojito.entity.TMTextUnitCurrentVariant;
import com.box.l10n.mojito.entity.TMTextUnitVariant;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
public class TMTextUnitCurrentVariantService {

  /** logger */
  static Logger logger = LoggerFactory.getLogger(TMTextUnitCurrentVariantService.class);

  @Autowired TMTextUnitCurrentVariantRepository tmTextUnitCurrentVariantRepository;

  @Autowired TMService tmService;

  @Autowired TMTextUnitUpdatePolicyService updatePolicies;

  /**
   * Removes a {@link TMTextUnitVariant} from being the current variant. In other words, removes the
   * translation.
   *
   * <p>We're updating the {@link TMTextUnitCurrentVariant#tmTextUnitVariant} with "null" value
   * instead of removing the full record to be able to very easily track translation deletion.
   *
   * <p>If the record was removed we'd have to look into envers table, which would be more
   * complicated. With this it is also easy to fetch delta of changes and apply them to a previous
   * state.
   *
   * @param textUnitId
   */
  @Transactional
  public boolean removeCurrentVariant(Long tmTextUnitCurrentVariantId) {
    TMTextUnitCurrentVariant tmtucv =
        tmTextUnitCurrentVariantRepository.findById(tmTextUnitCurrentVariantId).orElse(null);

    if (tmtucv == null) {
      logger.debug("No current variant, do nothing");
      return false;
    } else {
      tmtucv =
          updatePolicies.readCurrentForWrite(
              tmtucv.getTmTextUnit().getId(), tmtucv.getLocale().getId());
      if (tmtucv == null) return false;
      TMTextUnitUpdatePolicyService.requireEditable(tmtucv);
      logger.debug(
          "Update tmTextUnitCurrentVariant with id: {} to remove the current variant (\"remove\" current translation)",
          tmtucv.getId());
      tmtucv.setTmTextUnitVariant(null);
      tmTextUnitCurrentVariantRepository.save(tmtucv);
      return true;
    }
  }

  @Transactional
  public int removeCurrentVariants(List<Long> tmTextUnitCurrentVariantIds) {
    if (tmTextUnitCurrentVariantIds == null || tmTextUnitCurrentVariantIds.isEmpty()) {
      return 0;
    }

    int removedCount = 0;
    for (TMTextUnitCurrentVariant current : orderedCurrents(tmTextUnitCurrentVariantIds)) {
      if (removeCurrentVariant(current.getId())) {
        removedCount += 1;
      }
    }

    return removedCount;
  }

  @Transactional
  public int updateCurrentVariantStatuses(
      List<Long> tmTextUnitCurrentVariantIds,
      TMTextUnitVariant.Status status,
      boolean includedInLocalizedFile) {
    if (tmTextUnitCurrentVariantIds == null || tmTextUnitCurrentVariantIds.isEmpty()) {
      return 0;
    }

    int updatedCount = 0;
    for (TMTextUnitCurrentVariant initial : orderedCurrents(tmTextUnitCurrentVariantIds)) {
      TMTextUnitCurrentVariant currentVariant = initial;
      if (currentVariant == null || currentVariant.getTmTextUnitVariant() == null) {
        continue;
      }

      currentVariant =
          updatePolicies.readCurrentForWrite(
              currentVariant.getTmTextUnit().getId(), currentVariant.getLocale().getId());
      if (currentVariant == null || currentVariant.getTmTextUnitVariant() == null) continue;
      TMTextUnitUpdatePolicyService.requireEditable(currentVariant);
      TMTextUnitVariant variant = currentVariant.getTmTextUnitVariant();
      AddTMTextUnitCurrentVariantResult result =
          tmService.addTMTextUnitCurrentVariantWithResult(
              currentVariant.getTmTextUnit().getId(),
              currentVariant.getLocale().getId(),
              variant.getContent(),
              variant.getComment(),
              status,
              includedInLocalizedFile,
              null);
      if (result.isTmTextUnitCurrentVariantUpdated()) {
        updatedCount += 1;
      }
    }

    return updatedCount;
  }

  private List<TMTextUnitCurrentVariant> orderedCurrents(List<Long> ids) {
    return ids.stream()
        .filter(java.util.Objects::nonNull)
        .distinct()
        .map(id -> tmTextUnitCurrentVariantRepository.findById(id).orElse(null))
        .filter(java.util.Objects::nonNull)
        .sorted(
            java.util.Comparator.comparing(
                    (TMTextUnitCurrentVariant c) -> c.getTmTextUnit().getId())
                .thenComparing(c -> c.getLocale().getId()))
        .toList();
  }
}
