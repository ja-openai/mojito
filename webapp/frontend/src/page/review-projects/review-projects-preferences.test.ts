import { beforeEach, describe, expect, it } from 'vitest';

import {
  loadDefaultReviewProjectTeamIds,
  normalizeDefaultReviewProjectTeamIds,
} from './review-projects-preferences';

describe('reviewProjectsPreferences', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('normalizes default review project team ids', () => {
    expect(normalizeDefaultReviewProjectTeamIds([2, 1, 2, 0, -1, 1.9, null, '3'])).toEqual([2, 1]);
  });

  it('loads and normalizes legacy default review project team ids per user', () => {
    window.localStorage.setItem('reviewProjects.defaultTeamIds.v1:pm@example.com', '[3,2,3]');

    expect(loadDefaultReviewProjectTeamIds('pm@example.com')).toEqual([3, 2]);
    expect(loadDefaultReviewProjectTeamIds('admin@example.com')).toEqual([]);
  });

  it('loads an empty legacy default review project team list', () => {
    window.localStorage.setItem('reviewProjects.defaultTeamIds.v1:pm@example.com', '[]');

    expect(loadDefaultReviewProjectTeamIds('pm@example.com')).toEqual([]);
  });
});
