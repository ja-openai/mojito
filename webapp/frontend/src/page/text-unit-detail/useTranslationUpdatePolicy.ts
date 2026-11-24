import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useState } from 'react';

import {
  fetchTranslationUpdatePolicy,
  saveTranslationUpdatePolicy,
  type TranslationUpdatePolicy,
} from '../../api/text-units';

export function useTranslationUpdatePolicy(tmTextUnitId: number | null, localeId: number | null) {
  const queryClient = useQueryClient();
  const owner = `${tmTextUnitId}:${localeId}`;
  const queryKey = ['translation-update-policy', tmTextUnitId, localeId];
  const [choice, setChoice] = useState<{
    owner: string;
    policy: TranslationUpdatePolicy;
  } | null>(null);
  const query = useQuery({
    queryKey,
    enabled: tmTextUnitId !== null && localeId !== null,
    staleTime: 0,
    refetchOnMount: 'always',
    queryFn: () => fetchTranslationUpdatePolicy(tmTextUnitId!, localeId!),
  });
  const mutation = useMutation({
    mutationFn: saveTranslationUpdatePolicy,
    onSuccess: (saved) => {
      queryClient.setQueryData(
        ['translation-update-policy', saved.tmTextUnitId, saved.localeId],
        saved,
      );
      setChoice((previous) =>
        previous?.owner === `${saved.tmTextUnitId}:${saved.localeId}` ? null : previous,
      );
    },
    onError: (_error, request) => {
      // A rejected update can mean another editor changed the policy. Refresh that
      // translation only; an outstanding request may belong to a previous page.
      void queryClient.invalidateQueries({
        queryKey: ['translation-update-policy', request.tmTextUnitId, request.localeId],
      });
    },
  });
  const saved = query.data?.updatePolicy;
  const selected = choice?.owner === owner ? choice.policy : saved;
  const mutationBelongsHere =
    mutation.variables?.tmTextUnitId === tmTextUnitId && mutation.variables?.localeId === localeId;

  return {
    saved,
    selected,
    isReady: query.isSuccess,
    isLoading: query.isPending,
    isSaving: mutationBelongsHere && mutation.isPending,
    error:
      query.error?.message ??
      (mutationBelongsHere && mutation.isError ? mutation.error.message : null),
    onChange: (policy: TranslationUpdatePolicy) => {
      if (!mutation.isPending) mutation.reset();
      setChoice({ owner, policy });
    },
    save: () => {
      if (
        tmTextUnitId === null ||
        localeId === null ||
        !saved ||
        !selected ||
        saved === selected ||
        (mutationBelongsHere && mutation.isPending)
      ) {
        return;
      }
      mutation.mutate({
        tmTextUnitId,
        localeId,
        expectedUpdatePolicy: saved,
        updatePolicy: selected,
      });
    },
    retry: () => {
      if (!mutation.isPending) mutation.reset();
      void query.refetch();
    },
  };
}
