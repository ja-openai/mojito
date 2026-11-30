import { type QueryClient, useQueryClient } from '@tanstack/react-query';
import { useCallback, useSyncExternalStore } from 'react';

import type { IntegrityCheckerConfigurationUpdate } from '../../api/integrity-checker-configurations';

const prefix = ['integrity-configuration-draft'] as const;
const unloadGuards = new WeakMap<QueryClient, () => void>();

function protectDrafts(client: QueryClient) {
  if (unloadGuards.has(client)) return;
  const cache = client.getQueryCache();
  const hasDrafts = () =>
    cache.findAll({ queryKey: prefix }).some((query) => query.state.data != null);
  const beforeUnload = (event: BeforeUnloadEvent) => {
    if (!hasDrafts()) return;
    event.preventDefault();
    event.returnValue = '';
  };
  const dispose = () => {
    window.removeEventListener('beforeunload', beforeUnload);
    unsubscribe();
    unloadGuards.delete(client);
  };
  const unsubscribe = cache.subscribe(() => {
    if (!hasDrafts()) dispose();
  });
  unloadGuards.set(client, dispose);
  window.addEventListener('beforeunload', beforeUnload);
}

/** Keep unsaved configuration edits when navigating away and returning in the same app. */
export function useIntegrityConfigurationDraft(key: string) {
  const client = useQueryClient();
  const read = useCallback(
    () => client.getQueryData<IntegrityCheckerConfigurationUpdate>([...prefix, key]) ?? null,
    [client, key],
  );
  const subscribe = useCallback(
    (notify: () => void) =>
      client.getQueryCache().subscribe((event) => {
        const queryKey = event.query.queryKey as readonly unknown[];
        if (queryKey.length === 2 && queryKey[0] === prefix[0] && queryKey[1] === key) notify();
      }),
    [client, key],
  );
  const draft = useSyncExternalStore(subscribe, read, read);
  const setDraft = useCallback(
    (value: IntegrityCheckerConfigurationUpdate | null) => {
      if (value === null) {
        client.removeQueries({ queryKey: [...prefix, key], exact: true });
        return;
      }
      client.setQueryDefaults(prefix, { gcTime: Infinity });
      client.setQueryData([...prefix, key], value);
      protectDrafts(client);
    },
    [client, key],
  );
  return { draft, setDraft };
}
