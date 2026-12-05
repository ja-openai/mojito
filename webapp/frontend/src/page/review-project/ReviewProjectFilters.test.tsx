import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import { Profiler, useLayoutEffect } from 'react';
import {
  MemoryRouter,
  type NavigateFunction,
  Route,
  Routes,
  useLocation,
  useNavigate,
} from 'react-router-dom';
import { beforeAll, describe, expect, it, vi } from 'vitest';

import type * as GlossariesApi from '../../api/glossaries';
import type { ApiReviewProjectTextUnit } from '../../api/review-projects';
import { REVIEW_PROJECT_DETAIL_QUERY_KEY } from '../../hooks/useReviewProjectDetail';
import { UserContext } from '../../hooks/useUser';
import { userPreferencesQueryKey } from '../../hooks/useUserPreferences';
import { buildCarryoverProject, carryoverFixtures } from './review-project-carryover.fixtures';
import { ReviewProjectPage } from './ReviewProjectPage';

vi.mock('../../api/glossaries', async (importActual) => ({
  ...(await importActual<typeof GlossariesApi>()),
  matchGlossaryTerms: vi.fn().mockResolvedValue({ matchedTerms: [] }),
}));
vi.mock('../../api/ai-review', () => ({
  formatAiReviewError: () => ({ message: 'Fixture AI error', detail: null }),
  requestAiReview: vi.fn(),
}));
// Keep filtering, selection, and URL synchronization real; JSDOM has no viewport.
vi.mock('../../components/virtual/useVirtualRows', () => ({
  useVirtualRows: ({
    count,
    getItemKey,
  }: {
    count: number;
    getItemKey: (index: number) => number;
  }) => ({
    scrollRef: { current: null },
    items: Array.from({ length: count }, (_, index) => ({
      index,
      key: getItemKey(index),
      start: index * 100,
      end: (index + 1) * 100,
      size: 100,
      lane: 0,
    })),
    totalSize: count * 100,
    scrollToIndex: vi.fn(),
    measureElement: vi.fn(),
  }),
}));

beforeAll(() => {
  Object.defineProperty(HTMLElement.prototype, 'scrollTo', { configurable: true, value: vi.fn() });
});

function mountFilters(
  initialState: 'all' | 'PENDING',
  {
    hasDecidedRow = true,
    rows,
  }: { hasDecidedRow?: boolean; rows?: ApiReviewProjectTextUnit[] } = {},
) {
  const project = buildCarryoverProject(carryoverFixtures[0]);
  const pending = project.reviewProjectTextUnits[0];
  pending.id = 101;
  pending.tmTextUnit = { ...pending.tmTextUnit!, id: 201 };
  const decided = project.reviewProjectTextUnits[1];
  decided.reviewProjectTextUnitDecision = {
    ...decided.reviewProjectTextUnitDecision!,
    decisionState: hasDecidedRow ? 'DECIDED' : 'PENDING',
    decisionTmTextUnitVariant: hasDecidedRow ? decided.currentTmTextUnitVariant : null,
  };
  if (rows) {
    project.reviewProjectTextUnits = rows;
    project.textUnitCount = rows.length;
  }
  const queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false, staleTime: Infinity } },
  });
  queryClient.setQueryData([...REVIEW_PROJECT_DETAIL_QUERY_KEY, project.id], project);
  queryClient.setQueryData(userPreferencesQueryKey('fixture-reviewer'), {
    initialized: true,
    worksetSize: null,
    preferredLocales: [],
    shortcutHelp: null,
    visibleTextEditorEnabled: false,
    reviewProjectSearchEnabled: false,
    defaultReviewTeamIds: [],
    aiReviewProfile: 'version_b',
    aiReviewAutomaticDisabled: false,
  });

  const locations: string[] = [];
  const visibleStates: string[] = [];
  let navigate!: NavigateFunction;
  function LocationProbe() {
    const location = useLocation();
    navigate = useNavigate();
    useLayoutEffect(() => {
      locations.push(location.search);
    }, [location]);
    return <output data-testid="filter-location">{location.search}</output>;
  }
  const result = render(
    <QueryClientProvider client={queryClient}>
      <UserContext.Provider
        value={{
          username: 'fixture-reviewer',
          role: 'ROLE_TRANSLATOR',
          canTranslateAllLocales: true,
          userLocales: [],
        }}
      >
        <MemoryRouter
          initialEntries={[
            `/review-projects/${project.id}?tu=201&marker=keep${initialState === 'all' ? '' : `&state=${initialState}`}`,
          ]}
        >
          <LocationProbe />
          <Profiler
            id="review-filter"
            onRender={() => {
              const activeState = document.querySelector(
                '[role="menu"] .filter-chip__section:first-child .is-active',
              )?.textContent;
              if (activeState && visibleStates[visibleStates.length - 1] !== activeState) {
                visibleStates.push(activeState);
              }
            }}
          >
            <Routes>
              <Route path="/review-projects/:projectId" element={<ReviewProjectPage />} />
            </Routes>
          </Profiler>
        </MemoryRouter>
      </UserContext.Provider>
    </QueryClientProvider>,
  );
  return {
    ...result,
    decided,
    project,
    locations,
    visibleStates,
    navigate: (to: string | number) => {
      if (typeof to === 'number') void navigate(to);
      else void navigate(to);
    },
  };
}

async function chooseState(menu: HTMLElement, name: string) {
  await act(() => Promise.resolve(fireEvent.click(within(menu).getByRole('button', { name }))));
}

describe('Review Project filters', () => {
  it('keeps each file together in both Asset path sort orders', async () => {
    function row(id: number, filename: string, repositoryId?: number): ApiReviewProjectTextUnit {
      return {
        id,
        tmTextUnit: {
          id: 200 + id,
          name: id % 2 ? 'section2' : 'section02',
          content: `Passage ${id}`,
          asset: {
            assetPath: `mail/${filename}.html`,
            repository: { id: repositoryId },
          },
        },
        baselineTmTextUnitVariant: null,
        currentTmTextUnitVariant: null,
      };
    }
    // Rows added to an existing file can have IDs after those of another file.
    const rows = [
      row(9, 'notice10', 1),
      row(1, 'notice2', 2),
      row(2, 'notice02', 1),
      row(3, 'notice2', 1),
      row(4, 'notice2', 2),
      row(5, 'notice02', 1),
      row(6, 'notice2'),
      row(7, 'notice2', 1),
      row(8, 'notice2'),
      row(10, 'nótice2', 1),
      row(11, 'Notice2', 1),
      row(12, 'nótice2', 1),
    ];
    mountFilters('all', { rows });
    const list = within(screen.getByLabelText('Review list'));
    const orderedIds = () =>
      list.getAllByText(/^Passage \d+$/).map((node) => Number(node.textContent?.split(' ')[1]));
    const expectFileOrder = (otherIds: number[]) => {
      const ids = orderedIds();
      // Locales disagree on the position of ó, but the two rows belong to one file.
      const accentIndex = ids.indexOf(10);
      expect(ids.slice(accentIndex, accentIndex + 2)).toEqual([10, 12]);
      expect(ids.filter((id) => id !== 10 && id !== 12)).toEqual(otherIds);
    };
    const originalIds = rows.map(({ id }) => id);
    expect(orderedIds()).toEqual(originalIds);
    fireEvent.click(screen.getByRole('button', { name: 'Filter text units' }));
    const menu = screen.getByRole('menu');
    await chooseState(menu, 'Asset path');
    expectFileOrder([11, 2, 5, 3, 7, 1, 4, 6, 8, 9]);
    await chooseState(menu, 'Descending');
    expectFileOrder([9, 6, 8, 1, 4, 3, 7, 2, 5, 11]);
    await chooseState(menu, 'Location');
    expect(orderedIds()).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12]);
    await chooseState(menu, 'None');
    expect(orderedIds()).toEqual(originalIds);

    await chooseState(menu, 'Asset path');
    fireEvent.click(screen.getByRole('button', { name: 'Filter text units' }));
    fireEvent.click(list.getByText('Passage 3'));
    await waitFor(() => expect(screen.getByTestId('filter-location')).toHaveTextContent('tu=203'));
    fireEvent.keyDown(window, { key: 'ArrowDown' });
    await waitFor(() => expect(screen.getByTestId('filter-location')).toHaveTextContent('tu=207'));
  });

  it.each(['all', 'PENDING'] as const)(
    'keeps Decided selected when changing from %s moves the selected row',
    async (initialState) => {
      const harness = mountFilters(initialState);
      fireEvent.click(screen.getByRole('button', { name: 'Filter text units' }));
      const menu = screen.getByRole('menu');
      harness.locations.length = 0;
      await chooseState(menu, 'Decided');

      await waitFor(() => {
        expect(within(menu).getByRole('button', { name: 'Decided' })).toHaveClass('is-active');
        expect(screen.getByTestId('filter-location')).toHaveTextContent('state=DECIDED');
        expect(screen.getByTestId('filter-location')).toHaveTextContent(
          `tu=${harness.decided.tmTextUnit!.id}`,
        );
      });
      expect(screen.getByRole('menu')).toBe(menu);
      expect(harness.container.querySelectorAll('.review-project-row')).toHaveLength(1);
      expect(harness.visibleStates).toEqual([
        initialState === 'all' ? 'All states' : 'Pending',
        'Decided',
      ]);
      expect(
        harness.locations.every((search) => new URLSearchParams(search).get('state') === 'DECIDED'),
      ).toBe(true);
      expect(screen.getByTestId('filter-location')).toHaveTextContent('marker=keep');
    },
  );

  it('retains an empty State filter and can clear it without closing the menu', async () => {
    const harness = mountFilters('all', { hasDecidedRow: false });
    fireEvent.click(screen.getByRole('button', { name: 'Filter text units' }));
    const menu = screen.getByRole('menu');
    await chooseState(menu, 'Decided');
    expect(within(menu).getByRole('button', { name: 'Decided' })).toHaveClass('is-active');
    expect(harness.container.querySelectorAll('.review-project-row')).toHaveLength(0);
    expect(screen.getByTestId('filter-location')).toHaveTextContent('state=DECIDED');

    await chooseState(menu, 'All states');
    expect(screen.getByRole('menu')).toBe(menu);
    expect(within(menu).getByRole('button', { name: 'All states' })).toHaveClass('is-active');
    expect(harness.container.querySelectorAll('.review-project-row')).toHaveLength(2);
    expect(screen.getByTestId('filter-location')).not.toHaveTextContent('state=');
    expect(screen.getByTestId('filter-location')).toHaveTextContent('marker=keep');
    expect(harness.visibleStates).toEqual(['All states', 'Decided', 'All states']);
  });

  it('follows State and row changes from browser back and forward without reverting them', async () => {
    const harness = mountFilters('PENDING');
    fireEvent.click(screen.getByRole('button', { name: 'Filter text units' }));
    const menu = screen.getByRole('menu');
    const decidedId = harness.decided.tmTextUnit!.id;
    await act(() =>
      Promise.resolve(
        harness.navigate(`/review-projects/${harness.project.id}?tu=${decidedId}&state=DECIDED`),
      ),
    );
    expect(within(menu).getByRole('button', { name: 'Decided' })).toHaveClass('is-active');
    expect(screen.getByTestId('filter-location')).toHaveTextContent(`tu=${decidedId}`);

    await act(() => Promise.resolve(harness.navigate(-1)));
    expect(within(menu).getByRole('button', { name: 'Pending' })).toHaveClass('is-active');
    expect(screen.getByTestId('filter-location')).toHaveTextContent('tu=201');
    expect(screen.getByTestId('filter-location')).toHaveTextContent('marker=keep');

    await act(() => Promise.resolve(harness.navigate(1)));
    expect(within(menu).getByRole('button', { name: 'Decided' })).toHaveClass('is-active');
    expect(screen.getByTestId('filter-location')).toHaveTextContent(`tu=${decidedId}`);
    expect(screen.getByRole('menu')).toBe(menu);
    expect(harness.visibleStates).toEqual(['Pending', 'Decided', 'Pending', 'Decided']);
  });
});
