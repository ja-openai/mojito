export const VISIBLE_TEXT_EDITOR_ENABLED_KEY = 'visibleTextEditor.enabled.v1';

function getStorage(): Storage | null {
  if (typeof window === 'undefined') {
    return null;
  }
  try {
    return window.localStorage;
  } catch {
    return null;
  }
}

export function getVisibleTextEditorEnabledKey(username: string): string {
  return `${VISIBLE_TEXT_EDITOR_ENABLED_KEY}.${encodeURIComponent(username.trim())}`;
}

export function loadVisibleTextEditorEnabled(username: string): boolean {
  const storage = getStorage();
  if (!storage) {
    return false;
  }
  return storage.getItem(getVisibleTextEditorEnabledKey(username)) === 'true';
}
