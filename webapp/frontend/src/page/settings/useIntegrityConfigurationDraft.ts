import { type QueryClient, useQueryClient } from '@tanstack/react-query';
import { useCallback, useSyncExternalStore } from 'react';

import type { IntegrityCheckerConfigurationUpdate } from '../../api/integrity-checker-configurations';

const prefix = ['integrity-configuration-draft'] as const;
const unloadGuards = new WeakSet<QueryClient>();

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
  unloadGuards.add(client);
  window.addEventListener('beforeunload', beforeUnload);
}

/** Keep unsaved configuration edits when navigating away and returning in the same app. */
export function useIntegrityConfigurationDraft(key: string) {
  const client = useQueryClient();
  const queryKey = [...prefix, key];
  const subscribe = useCallback(
    (notify: () => void) => client.getQueryCache().subscribe(notify),
    [client],
  );
  const draft = useSyncExternalStore(
    subscribe,
    () => client.getQueryData<IntegrityCheckerConfigurationUpdate>(queryKey) ?? null,
  );

  function setDraft(value: IntegrityCheckerConfigurationUpdate | null) {
    if (value === null) {
      client.removeQueries({ queryKey, exact: true });
    } else {
      client.setQueryDefaults(prefix, { gcTime: Infinity });
      client.setQueryData(queryKey, value);
      protectDrafts(client);
    }
  }
  return { draft, setDraft };
}
