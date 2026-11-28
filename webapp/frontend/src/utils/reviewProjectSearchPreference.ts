export const REVIEW_PROJECT_SEARCH_ENABLED_KEY = 'reviewProjectSearch.enabled.v1';

export function getReviewProjectSearchEnabledKey(username: string): string {
  return `${REVIEW_PROJECT_SEARCH_ENABLED_KEY}.${encodeURIComponent(username.trim())}`;
}

export function loadReviewProjectSearchEnabled(username: string): boolean {
  if (typeof window === 'undefined') return false;
  try {
    return window.localStorage.getItem(getReviewProjectSearchEnabledKey(username)) === 'true';
  } catch {
    return false;
  }
}
