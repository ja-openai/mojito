import { useQueryClient } from '@tanstack/react-query';
import { useRef } from 'react';
import { useNavigate } from 'react-router-dom';

import { type ApiRepository, fetchRepositories } from '../../api/repositories';
import { REPOSITORIES_QUERY_KEY } from '../../hooks/useRepositories';
import { useWorkbenchCollections } from '../workbench/useWorkbenchCollections';

export function useSourceChangeReview() {
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const { createCollection } = useWorkbenchCollections();
  const reviewCollectionId = useRef<string | null>(null);
  async function openReviewProject(
    sources: { tmTextUnitId: number; repositoryName: string }[],
    knownRepositories?: Pick<ApiRepository, 'id' | 'name'>[],
  ) {
    const repositories =
      knownRepositories ??
      (await queryClient.ensureQueryData({
        queryKey: REPOSITORIES_QUERY_KEY,
        queryFn: fetchRepositories,
      }));
    const entries = new Map(
      sources.map((source) => {
        const repository = repositories?.find((r) => r.name === source.repositoryName);
        if (!repository) throw new Error('Could not identify the prepared source repository.');
        return [
          source.tmTextUnitId,
          { tmTextUnitId: source.tmTextUnitId, repositoryId: repository.id },
        ] as const;
      }),
    );
    if (!reviewCollectionId.current) {
      reviewCollectionId.current = createCollection('Source changes', Array.from(entries.values()));
      if (!reviewCollectionId.current)
        throw new Error('Could not create the source changes collection.');
    }
    await navigate('/review-projects/new', {
      state: {
        collectionId: reviewCollectionId.current,
        collectionName: 'Source changes',
        repositoryIds: Array.from(new Set(Array.from(entries.values(), (e) => e.repositoryId))),
        tmTextUnitIds: Array.from(entries.keys()),
        sourceMode: 'TEXT_UNITS',
        statusFilter: 'ALL',
        defaultName: 'Review · Source changes',
      },
    });
  }
  return { openReviewProject, reviewCollectionId };
}
