import { useQuery } from '@tanstack/react-query';

import {
  fetchRepositoryTranslationDefaults,
  type RepositoryTranslationDefaults,
  repositoryTranslationDefaultsQueryKey,
} from '../../api/ai-translate';
import { translationContextLabel } from '../settings/translation-context-options';
import { translationPromptLabel } from './translation-modes';

function describeDefaults(defaults: RepositoryTranslationDefaults) {
  const pair = `${translationPromptLabel(defaults.effectiveTranslateType)} with ${translationContextLabel(defaults.effectiveRelatedStringsType)}`;
  if (defaults.recommendationMode === 'MANUAL')
    return `Manual mode uses the repository’s saved settings: ${pair}.`;
  if (defaults.recommendationStatus === null) {
    return `Mojito will check the repository’s source strings when a translation starts with repository defaults. If the check is inconclusive, it will use ${pair}.`;
  }
  if (defaults.recommendationStatus === 'INCONCLUSIVE') {
    return `The last check found no clear recommendation. ${defaults.recommendationMode === 'AUTO_WITH_HINT' ? 'The repository’s hint applies' : 'Repository default'}: ${pair}.`;
  }
  return `The last check found a clear recommendation. Repository default: ${pair}.`;
}

export function RepositoryTranslationDefaultsField({ repositoryId }: { repositoryId: number }) {
  const query = useQuery({
    queryKey: repositoryTranslationDefaultsQueryKey(repositoryId),
    queryFn: () => fetchRepositoryTranslationDefaults(repositoryId),
  });
  return (
    <div className="review-create__hint" role="status" aria-label="Repository translation defaults">
      {query.data
        ? describeDefaults(query.data)
        : query.isError
          ? 'Repository translation defaults are unavailable.'
          : 'Loading repository translation defaults…'}
    </div>
  );
}
