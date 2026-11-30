import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { act, fireEvent, render, screen, waitFor, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { type ComponentProps, StrictMode } from 'react';
import { MemoryRouter, Route, Routes, useLocation } from 'react-router-dom';
import { afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';

import type * as AiReviewApi from '../../api/ai-review';
import type * as GlossariesApi from '../../api/glossaries';
import type * as ReviewFeedbackApi from '../../api/review-feedback';
import type * as TextUnitsApi from '../../api/text-units';
import type { ApiUserPreferences } from '../../api/userPreferences';
import { userPreferencesQueryKey } from '../../hooks/useUserPreferences';
import { installProseMirrorDomMock } from '../../test/proseMirrorDom';
import { buildWorkbenchDetailHash } from '../workbench/workbench-detail-link';
import type { WorkbenchReturnState } from '../workbench/workbench-types';
import { TextUnitDetailPage } from './TextUnitDetailPage';

const searchTextUnitsMock = vi.hoisted(() => vi.fn());
const fetchTextUnitHistoryMock = vi.hoisted(() => vi.fn());
const fetchAiTranslateTextUnitAttemptsMock = vi.hoisted(() => vi.fn());
const fetchGitBlameWithUsagesMock = vi.hoisted(() => vi.fn());
const fetchGlossariesMock = vi.hoisted(() => vi.fn());
const fetchGlossaryTermsMock = vi.hoisted(() => vi.fn());
const matchGlossaryTermsMock = vi.hoisted(() => vi.fn());
const requestAiReviewMock = vi.hoisted(() => vi.fn());
const saveTextUnitMock = vi.hoisted(() => vi.fn());
const fetchTranslationUpdatePolicyMock = vi.hoisted(() => vi.fn());
const saveTranslationUpdatePolicyMock = vi.hoisted(() => vi.fn());
const checkTextUnitIntegrityMock = vi.hoisted(() => vi.fn());
const editorPreference = vi.hoisted(() => ({ enabled: true }));
const fetchRepositoriesMock = vi.hoisted(() => vi.fn());
const fetchUserPreferencesMock = vi.hoisted(() => vi.fn());
const saveUserPreferencesMock = vi.hoisted(() => vi.fn());
const currentUserRole = vi.hoisted(() => ({ role: 'ROLE_TRANSLATOR', username: 'translator' }));
const fetchTextUnitFeedbackBaselineMock = vi.hoisted(() => vi.fn());
vi.mock('../../api/review-feedback', async (importActual) => ({
  ...(await importActual<typeof ReviewFeedbackApi>()),
  fetchTextUnitFeedbackBaseline: fetchTextUnitFeedbackBaselineMock,
}));
vi.mock('../../api/userPreferences', () => ({
  fetchUserPreferences: fetchUserPreferencesMock,
  saveUserPreferences: saveUserPreferencesMock,
}));

vi.mock('../../api/repositories', () => ({ fetchRepositories: fetchRepositoriesMock }));

vi.mock('../../hooks/useUser', () => ({
  useUser: () => ({
    username: currentUserRole.username,
    role: currentUserRole.role,
    canTranslateAllLocales: true,
    userLocales: [],
  }),
}));

vi.mock('../../hooks/useVisibleTextEditorEnabled', () => ({
  useVisibleTextEditorEnabled: () => editorPreference.enabled,
}));

vi.mock('../../api/text-units', async (importActual) => {
  const actual = await importActual<typeof TextUnitsApi>();
  return {
    ...actual,
    fetchAiTranslateTextUnitAttempts: fetchAiTranslateTextUnitAttemptsMock,
    fetchGitBlameWithUsages: fetchGitBlameWithUsagesMock,
    fetchTextUnitHistory: fetchTextUnitHistoryMock,
    searchTextUnits: searchTextUnitsMock,
    saveTextUnit: saveTextUnitMock,
    fetchTranslationUpdatePolicy: fetchTranslationUpdatePolicyMock,
    saveTranslationUpdatePolicy: saveTranslationUpdatePolicyMock,
    checkTextUnitIntegrity: checkTextUnitIntegrityMock,
  };
});

vi.mock('../../api/glossaries', async (importActual) => {
  const actual = await importActual<typeof GlossariesApi>();
  return {
    ...actual,
    fetchGlossaries: fetchGlossariesMock,
    fetchGlossaryTerms: fetchGlossaryTermsMock,
    matchGlossaryTerms: matchGlossaryTermsMock,
  };
});

vi.mock('../../api/ai-review', async (importActual) => {
  const actual = await importActual<typeof AiReviewApi>();
  return {
    ...actual,
    requestAiReview: requestAiReviewMock,
  };
});

beforeAll(() => {
  Object.defineProperty(HTMLElement.prototype, 'scrollTo', {
    configurable: true,
    value: vi.fn(),
  });
});

const preferences: ApiUserPreferences = {
  initialized: true,
  aiReviewProfile: 'version_b',
  aiReviewReasoningEffort: 'low',
  aiReviewPreset: 'balanced',
  aiReviewAutomaticDisabled: false,
  worksetSize: null,
  preferredLocales: [],
  shortcutHelp: null,
  visibleTextEditorEnabled: false,
  reviewProjectSearchEnabled: false,
  defaultReviewTeamIds: [],
};

function WorkbenchDestination() {
  const location = useLocation();
  const { pathname, search } = location;
  const state: unknown = location.state;
  return (
    <>
      <h1>Workbench dashboard</h1>
      <output data-testid="workbench-destination">
        {JSON.stringify({ pathname, search, state })}
      </output>
    </>
  );
}

function ContentDestination() {
  const location = useLocation();
  return <output data-testid="content-destination">{location.pathname + location.search}</output>;
}

function renderTextUnitDetailPage(
  path:
    | string
    | {
        pathname: string;
        search?: string;
        hash?: string;
        state?: unknown;
      } = '/text-units/3?locale=pt-PT',
  previousPath?: string,
  accountPreferences: ApiUserPreferences | null = preferences,
) {
  const queryClient = new QueryClient({
    defaultOptions: {
      queries: { retry: false },
      mutations: { retry: false },
    },
  });

  if (accountPreferences) {
    queryClient.setQueryData(userPreferencesQueryKey('translator'), accountPreferences);
  }

  return {
    queryClient,
    ...render(
      <QueryClientProvider client={queryClient}>
        <MemoryRouter initialEntries={previousPath ? [previousPath, path] : [path]}>
          <Routes>
            <Route path="/text-units/:tmTextUnitId" element={<TextUnitDetailPage />} />
            <Route path="/workbench" element={<WorkbenchDestination />} />
            <Route path="/content" element={<ContentDestination />} />
          </Routes>
        </MemoryRouter>
      </QueryClientProvider>,
    ),
  };
}

const embeddedClients = new Set<QueryClient>();
afterEach(() => {
  embeddedClients.forEach((client) => client.clear());
  embeddedClients.clear();
});

function renderEmbeddedEditor(
  queryClient = new QueryClient({
    defaultOptions: { queries: { retry: false }, mutations: { retry: false } },
  }),
  tmTextUnitId = 3,
  localeTag = 'pt-PT',
  onSaved = vi.fn(),
  options: Partial<
    NonNullable<NonNullable<ComponentProps<typeof TextUnitDetailPage>>['embedded']>
  > = {},
  strictMode = false,
) {
  embeddedClients.add(queryClient);
  queryClient.setQueryData(userPreferencesQueryKey(currentUserRole.username), preferences);
  const onClose = vi.fn();
  const editor = (nextOptions = options) => (
    <QueryClientProvider client={queryClient}>
      <MemoryRouter initialEntries={['/content']}>
        <TextUnitDetailPage
          embedded={{ tmTextUnitId, localeTag, onClose, onSaved, ...nextOptions }}
        />
      </MemoryRouter>
    </QueryClientProvider>
  );
  const rendered = render(editor(), strictMode ? { wrapper: StrictMode } : undefined);
  return {
    queryClient,
    onSaved,
    onClose,
    ...rendered,
    updateOptions: (nextOptions: typeof options) => rendered.rerender(editor(nextOptions)),
  };
}

const mf2Source = `.input {$status :string}
.input {$count :integer select=exact}
.match $status $count
active 0 {{The queue is empty.}}
active * {{Queued jobs: {$count}.}}
* * {{Jobs: {$count}.}}`;
const mf2Target = mf2Source.replace('The queue is empty.', 'La file est vide.');

function mockMf2TextUnit(messageFormat: string | null | undefined) {
  searchTextUnitsMock.mockResolvedValue([
    {
      tmTextUnitId: 3,
      tmTextUnitVariantId: 30,
      tmTextUnitCurrentVariantId: 30,
      localeId: 17,
      name: 'mf2.status.count',
      source: mf2Source,
      target: mf2Target,
      messageFormat,
      targetLocale: 'fr',
      used: true,
      status: 'APPROVED',
      includedInLocalizedFile: true,
    },
  ]);
}

describe('TextUnitDetailPage', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    currentUserRole.role = 'ROLE_TRANSLATOR';
    currentUserRole.username = 'translator';
    requestAiReviewMock.mockReset();
    fetchUserPreferencesMock.mockReset();
    fetchUserPreferencesMock.mockResolvedValue(preferences);
    saveUserPreferencesMock.mockReset();
    window.localStorage.clear();
    editorPreference.enabled = true;
    fetchRepositoriesMock.mockResolvedValue([
      { id: 1, name: 'mobile' },
      { id: 2, name: 'web' },
    ]);
    checkTextUnitIntegrityMock.mockResolvedValue({ checkResult: true });
    fetchTextUnitFeedbackBaselineMock.mockReset().mockResolvedValue({
      target: 'Pagar {price} agora',
      ai: false,
      kind: 'CURRENT_TRANSLATION',
    });
    saveTextUnitMock.mockImplementation((request: TextUnitsApi.SaveTextUnitRequest) =>
      Promise.resolve(request),
    );
    fetchTranslationUpdatePolicyMock
      .mockReset()
      .mockImplementation((tmTextUnitId: number, localeId: number) =>
        Promise.resolve({ tmTextUnitId, localeId, updatePolicy: 'NORMAL' }),
      );
    saveTranslationUpdatePolicyMock
      .mockReset()
      .mockImplementation((request: TextUnitsApi.SaveTranslationUpdatePolicyRequest) =>
        Promise.resolve({
          tmTextUnitId: request.tmTextUnitId,
          localeId: request.localeId,
          updatePolicy: request.updatePolicy,
        }),
      );
    searchTextUnitsMock.mockResolvedValue([
      {
        tmTextUnitId: 3,
        tmTextUnitVariantId: 30,
        tmTextUnitCurrentVariantId: 30,
        localeId: 17,
        name: 'checkout.pay',
        source: 'Pay {price} now',
        comment: 'Checkout payment copy',
        target: 'Pagar {price} agora',
        targetLocale: 'pt-PT',
        targetComment: null,
        assetPath: 'checkout.json',
        used: true,
        repositoryName: 'web',
        status: 'APPROVED',
        includedInLocalizedFile: true,
      },
    ]);
    fetchTextUnitHistoryMock.mockResolvedValue([]);
    fetchAiTranslateTextUnitAttemptsMock.mockResolvedValue([]);
    fetchGitBlameWithUsagesMock.mockResolvedValue([]);
    fetchGlossariesMock.mockResolvedValue({ glossaries: [] });
    fetchGlossaryTermsMock.mockResolvedValue({ terms: [] });
    matchGlossaryTermsMock.mockResolvedValue({ matchedTerms: [] });
    requestAiReviewMock.mockResolvedValue({
      message: { role: 'assistant', content: 'No issues found.' },
      suggestions: [],
      review: null,
    });
  });

  it.each(['ROLE_TRANSLATOR', 'ROLE_PM'])('does not offer source changes for %s', async (role) => {
    currentUserRole.role = role;
    renderTextUnitDetailPage();
    await screen.findByRole('textbox', { name: 'Translation' });
    expect(screen.queryByRole('button', { name: 'Prepare source change' })).not.toBeInTheDocument();
  });

  it('offers source changes to administrators after existing translation edits are resolved', async () => {
    currentUserRole.role = 'ROLE_ADMIN';
    editorPreference.enabled = false;
    renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toBeEnabled());
    expect(screen.getByRole('button', { name: 'Prepare source change' })).toBeEnabled();
    fireEvent.change(editor, { target: { value: 'Novo valor {price}' } });
    expect(screen.getByRole('button', { name: 'Prepare source change' })).toBeDisabled();
  });

  it('locks edits and status changes while retaining a way to unlock the translation', async () => {
    editorPreference.enabled = false;
    fetchTranslationUpdatePolicyMock.mockResolvedValue({
      tmTextUnitId: 3,
      localeId: 17,
      updatePolicy: 'READ_ONLY',
    });
    renderTextUnitDetailPage();
    await waitFor(() => expect(screen.getByLabelText('Update policy')).toHaveValue('READ_ONLY'));
    expect(screen.getByRole('textbox', { name: 'Translation' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Translation status' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Delete' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(screen.getByLabelText('Update policy')).toBeEnabled();

    fireEvent.change(screen.getByLabelText('Update policy'), { target: { value: 'NORMAL' } });
    expect(saveTranslationUpdatePolicyMock).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Apply policy' }));
    await waitFor(() => expect(screen.getByRole('textbox', { name: 'Translation' })).toBeEnabled());
    expect(saveTranslationUpdatePolicyMock).toHaveBeenCalledWith(
      {
        tmTextUnitId: 3,
        localeId: 17,
        expectedUpdatePolicy: 'READ_ONLY',
        updatePolicy: 'NORMAL',
      },
      expect.anything(),
    );
    expect(saveTextUnitMock).not.toHaveBeenCalled();
  });

  it('saves policy separately without discarding an unsaved translation or its status', async () => {
    editorPreference.enabled = false;
    renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toBeEnabled());
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    fireEvent.change(screen.getByLabelText('Update policy'), { target: { value: 'PRESERVE' } });
    fireEvent.click(screen.getByRole('button', { name: 'Apply policy' }));
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Apply policy' })).toBeDisabled(),
    );
    expect(editor).toHaveValue('Pague {price} agora');
    expect(editor).toBeEnabled();
    expect(screen.getByRole('button', { name: 'Translation status' })).toHaveTextContent(
      'Accepted',
    );
    expect(saveTextUnitMock).not.toHaveBeenCalled();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(saveTextUnitMock).toHaveBeenCalled());
    expect(saveTextUnitMock.mock.calls[0][0]).toMatchObject({ target: 'Pague {price} agora' });
  });

  it('retains the draft and reloads the current policy when another editor wins a policy update', async () => {
    editorPreference.enabled = false;
    renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toBeEnabled());
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    fetchTranslationUpdatePolicyMock.mockResolvedValue({
      tmTextUnitId: 3,
      localeId: 17,
      updatePolicy: 'READ_ONLY',
    });
    saveTranslationUpdatePolicyMock.mockRejectedValueOnce(
      new Error('Update policy changed. Reload it.'),
    );
    fireEvent.change(screen.getByLabelText('Update policy'), { target: { value: 'PRESERVE' } });
    fireEvent.click(screen.getByRole('button', { name: 'Apply policy' }));
    expect(await screen.findByText('Update policy changed. Reload it.')).toBeInTheDocument();
    await waitFor(() => expect(editor).toBeDisabled());
    expect(editor).toHaveValue('Pague {price} agora');
    expect(saveTranslationUpdatePolicyMock).toHaveBeenCalledTimes(1);
    expect(saveTextUnitMock).not.toHaveBeenCalled();
  });

  it('does not apply a late policy save to the next locale or discard its policy choice', async () => {
    editorPreference.enabled = false;
    const baseUnit = ((await searchTextUnitsMock()) as TextUnitsApi.ApiTextUnit[])[0];
    searchTextUnitsMock.mockImplementation((request: TextUnitsApi.TextUnitSearchRequest) =>
      Promise.resolve([
        {
          ...baseUnit,
          targetLocale: request.localeTags[0],
          localeId: request.localeTags[0] === 'fr' ? 18 : 17,
        },
      ]),
    );
    let finishSave!: (result: TextUnitsApi.ApiTranslationUpdatePolicy) => void;
    saveTranslationUpdatePolicyMock.mockImplementation(
      () =>
        new Promise((resolve) => {
          finishSave = resolve;
        }),
    );
    const rendered = renderEmbeddedEditor();
    await waitFor(() => expect(screen.getByLabelText('Update policy')).toHaveValue('NORMAL'));
    fireEvent.change(screen.getByLabelText('Update policy'), { target: { value: 'PRESERVE' } });
    fireEvent.click(screen.getByRole('button', { name: 'Apply policy' }));
    await waitFor(() => expect(saveTranslationUpdatePolicyMock).toHaveBeenCalledTimes(1));
    rendered.updateOptions({ localeTag: 'fr' });
    await waitFor(() => expect(fetchTranslationUpdatePolicyMock).toHaveBeenCalledWith(3, 18));
    await waitFor(() => expect(screen.getByLabelText('Update policy')).toHaveValue('NORMAL'));
    fireEvent.change(screen.getByLabelText('Update policy'), { target: { value: 'READ_ONLY' } });
    await act(async () => {
      finishSave({ tmTextUnitId: 3, localeId: 17, updatePolicy: 'PRESERVE' });
      await Promise.resolve();
    });
    expect(screen.getByLabelText('Update policy')).toHaveValue('READ_ONLY');
    expect(screen.getByRole('textbox', { name: 'Translation' })).toBeEnabled();
    expect(rendered.queryClient.getQueryData(['translation-update-policy', 3, 18])).toMatchObject({
      updatePolicy: 'NORMAL',
    });
  });

  it('edits compactly, keeps drafts through details and Escape, and focuses without scrolling', async () => {
    editorPreference.enabled = false;
    const onShowDetails = vi.fn();
    const onShowCompact = vi.fn();
    const focus = vi.spyOn(HTMLElement.prototype, 'focus');
    const first = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
      presentation: 'compact',
      onShowDetails,
    });
    const field = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
    expect(focus).toHaveBeenCalledWith({ preventScroll: true });
    expect(screen.queryByRole('button', { name: 'Delete' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'AI Chat Review' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: /^History/ })).not.toBeInTheDocument();
    fireEvent.change(field, { target: { value: 'Pague {price} agora' } });
    (field as HTMLTextAreaElement).setSelectionRange(6, 13, 'backward');
    fireEvent.click(screen.getByRole('button', { name: 'Open side panel' }));
    expect(onShowDetails).toHaveBeenCalledOnce();
    first.updateOptions({ presentation: 'full', onShowCompact });
    expect(screen.getByRole('textbox', { name: 'Translation' })).toBe(field);
    expect(field).toHaveValue('Pague {price} agora');
    expect(field).toHaveProperty('selectionStart', 6);
    expect(field).toHaveProperty('selectionEnd', 13);
    expect(field).toHaveProperty('selectionDirection', 'backward');
    fireEvent.click(screen.getByRole('button', { name: 'Edit inline' }));
    expect(onShowCompact).toHaveBeenCalledOnce();
    first.updateOptions({ presentation: 'compact' });
    expect(screen.getByRole('textbox', { name: 'Translation' })).toBe(field);
    expect(field).toHaveProperty('selectionStart', 6);
    expect(field).toHaveProperty('selectionEnd', 13);
    expect(field).toHaveProperty('selectionDirection', 'backward');
    fireEvent.keyDown(screen.getByRole('textbox', { name: 'Translation' }), { key: 'Escape' });
    expect(first.onClose).toHaveBeenCalledOnce();
    first.unmount();
    renderEmbeddedEditor(first.queryClient, 3, 'pt-PT', undefined, { presentation: 'compact' });
    expect(await screen.findByRole('textbox', { name: 'Translation' })).toHaveValue(
      'Pague {price} agora',
    );
    focus.mockRestore();
  });

  it('keeps AI conversation, pending reply and input when switching editor placement', async () => {
    editorPreference.enabled = false;
    const editor = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
      presentation: 'compact',
    });
    const field = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
    expect(requestAiReviewMock).not.toHaveBeenCalled();

    editor.updateOptions({ presentation: 'full' });
    await screen.findByText('No issues found.');
    expect(requestAiReviewMock).toHaveBeenCalledOnce();
    fireEvent.change(field, { target: { value: 'Pague {price} agora' } });
    const prompt = 'Make it more welcoming.';
    fireEvent.change(
      screen.getByPlaceholderText('Chat with AI: rephrase, adjust the tone, or ask a question…'),
      { target: { value: prompt } },
    );
    let finishReply!: (response: unknown) => void;
    requestAiReviewMock.mockImplementationOnce(
      () => new Promise((resolve) => (finishReply = resolve)),
    );
    fireEvent.click(screen.getByRole('button', { name: 'Ask' }));
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledTimes(2));
    const signal = (requestAiReviewMock.mock.calls[1][1] as { signal: AbortSignal }).signal;

    editor.updateOptions({ presentation: 'compact' });
    expect(screen.queryByRole('button', { name: 'AI Chat Review' })).not.toBeInTheDocument();
    expect(signal.aborted).toBe(false);
    await act(async () => {
      finishReply({
        message: { role: 'assistant', content: 'Try a warmer opening.' },
        suggestions: [],
        review: null,
      });
      await Promise.resolve();
    });
    editor.updateOptions({ presentation: 'full' });
    expect(await screen.findByText('Try a warmer opening.')).toBeVisible();
    expect(screen.getByText(prompt)).toBeVisible();
    expect(screen.getByText('No issues found.')).toBeVisible();
    const chatInput = screen.getByPlaceholderText(
      'Chat with AI: rephrase, adjust the tone, or ask a question…',
    );
    fireEvent.change(chatInput, { target: { value: 'Keep it concise.' } });

    editor.updateOptions({ presentation: 'compact' });
    editor.updateOptions({ presentation: 'full' });

    expect(screen.getByRole('textbox', { name: 'Translation' })).toBe(field);
    expect(field).toHaveValue('Pague {price} agora');
    expect(
      screen.getByPlaceholderText('Chat with AI: rephrase, adjust the tone, or ask a question…'),
    ).toHaveValue('Keep it concise.');
    expect(requestAiReviewMock).toHaveBeenCalledTimes(2);
  });

  it.each(['close', 'save and next'] as const)(
    'restores a cached passage after %s with StrictMode effect replay',
    async (action) => {
      editorPreference.enabled = false;
      const onNext = vi.fn();
      const first = renderEmbeddedEditor(
        undefined,
        3,
        'pt-PT',
        undefined,
        { presentation: 'compact', onNext },
        true,
      );
      const field = await screen.findByRole('textbox', { name: 'Translation' });
      await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
      let expectedTarget = 'Pagar {price} agora';
      if (action === 'save and next') {
        expectedTarget = 'Pague {price} agora';
        const saved = {
          ...first.queryClient.getQueryData<TextUnitsApi.ApiTextUnit>([
            'text-unit-detail',
            3,
            'pt-PT',
          ]),
          target: expectedTarget,
          tmTextUnitVariantId: 31,
        };
        searchTextUnitsMock.mockResolvedValue([saved]);
        saveTextUnitMock.mockResolvedValue(saved);
        fireEvent.change(field, { target: { value: expectedTarget } });
        fireEvent.click(screen.getByRole('button', { name: 'Save & next' }));
        await waitFor(() => expect(onNext).toHaveBeenCalledOnce());
        await waitFor(() =>
          expect(
            first.queryClient.getQueryData<TextUnitsApi.ApiTextUnit>([
              'text-unit-detail',
              3,
              'pt-PT',
            ])?.target,
          ).toBe(expectedTarget),
        );
      }
      first.unmount();
      renderEmbeddedEditor(
        first.queryClient,
        3,
        'pt-PT',
        undefined,
        { presentation: 'compact', onNext },
        true,
      );
      await waitFor(() =>
        expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(expectedTarget),
      );
      expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
      onNext.mockClear();
      fireEvent.click(screen.getByRole('button', { name: 'Next' }));
      expect(onNext).toHaveBeenCalledOnce();
    },
  );

  it('defers hidden context requests until the compact editor opens Open side panel', async () => {
    editorPreference.enabled = false;
    const editor = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
      presentation: 'compact',
    });
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(
        'Pagar {price} agora',
      ),
    );
    expect(fetchGitBlameWithUsagesMock).not.toHaveBeenCalled();
    expect(fetchGlossariesMock).not.toHaveBeenCalled();
    expect(matchGlossaryTermsMock).not.toHaveBeenCalled();
    expect(fetchTextUnitHistoryMock).not.toHaveBeenCalled();
    expect(fetchAiTranslateTextUnitAttemptsMock).not.toHaveBeenCalled();

    editor.updateOptions({ presentation: 'full' });
    await waitFor(() => expect(fetchGitBlameWithUsagesMock).toHaveBeenCalledWith(3));
    expect(fetchGlossariesMock).toHaveBeenCalledOnce();
    expect(matchGlossaryTermsMock).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('button', { name: /^History/ }));
    await waitFor(() => expect(fetchTextUnitHistoryMock).toHaveBeenCalledWith(3, 'pt-PT'));
    expect(fetchAiTranslateTextUnitAttemptsMock).toHaveBeenCalledWith(3, 'pt-PT');

    editor.updateOptions({ presentation: 'compact' });
    await act(async () => {
      await editor.queryClient.invalidateQueries({ queryKey: ['text-unit-history'] });
      await editor.queryClient.invalidateQueries({ queryKey: ['text-unit-ai-translate-attempts'] });
    });
    expect(fetchTextUnitHistoryMock).toHaveBeenCalledOnce();
    expect(fetchAiTranslateTextUnitAttemptsMock).toHaveBeenCalledOnce();
  });

  it.each(['Save', 'Cancel'] as const)(
    'requires finishing a target comment with %s before advancing',
    async (action) => {
      editorPreference.enabled = false;
      const onNext = vi.fn();
      renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, { presentation: 'full', onNext });
      const field = await screen.findByRole('textbox', { name: 'Translation' });
      await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
      fireEvent.click(screen.getByRole('button', { name: 'Metadata' }));
      fireEvent.click(screen.getByRole('button', { name: 'Edit' }));
      const comment = screen.getByRole('textbox', { name: 'Target comment' });
      fireEvent.change(comment, { target: { value: 'Keep the checkout wording consistent.' } });

      const next = screen.getByRole('button', { name: 'Next' });
      expect(next).toBeDisabled();
      expect(next).toHaveAttribute('title', 'Save or cancel the target comment before moving on.');
      fireEvent.click(next);
      fireEvent.keyDown(field, { key: 'Enter', ctrlKey: true, shiftKey: true });
      expect(onNext).not.toHaveBeenCalled();
      expect(saveTextUnitMock).not.toHaveBeenCalled();
      expect(comment).toHaveValue('Keep the checkout wording consistent.');

      fireEvent.click(within(comment.parentElement!).getByRole('button', { name: action }));
      await waitFor(() => expect(next).toBeEnabled());
      if (action === 'Save') {
        expect(saveTextUnitMock).toHaveBeenCalledWith(
          expect.objectContaining({ targetComment: 'Keep the checkout wording consistent.' }),
        );
      } else expect(saveTextUnitMock).not.toHaveBeenCalled();
      fireEvent.click(next);
      expect(onNext).toHaveBeenCalledOnce();
    },
  );

  it.each(['ctrlKey', 'metaKey'] as const)(
    'saves compact drafts exactly once with %s + Enter',
    async (modifier) => {
      editorPreference.enabled = false;
      const onNext = vi.fn();
      const editor = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
        presentation: 'compact',
        onNext,
      });
      const field = await screen.findByRole('textbox', { name: 'Translation' });
      await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
      fireEvent.change(field, { target: { value: 'Pague {price} agora' } });
      fireEvent.keyDown(field, { key: 'Enter', [modifier]: true });
      fireEvent.keyDown(field, { key: 'Enter', [modifier]: true, repeat: true });
      await waitFor(() => expect(editor.onSaved).toHaveBeenCalledOnce());
      expect(saveTextUnitMock).toHaveBeenCalledOnce();
      expect(checkTextUnitIntegrityMock).toHaveBeenCalledOnce();
      expect(onNext).not.toHaveBeenCalled();
    },
  );

  it.each([
    ['button', 'compact'],
    ['button', 'full'],
    ['ctrlKey', 'compact'],
    ['metaKey', 'full'],
  ] as const)(
    'advances clean drafts and finishes Save & next across placement changes using %s in %s',
    async (trigger, presentation) => {
      editorPreference.enabled = false;
      const onNext = vi.fn();
      let finishSave!: (value: unknown) => void;
      saveTextUnitMock.mockImplementation(
        () =>
          new Promise((resolve) => {
            finishSave = resolve;
          }),
      );
      const editor = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
        presentation,
        onNext,
      });
      const field = await screen.findByRole('textbox', { name: 'Translation' });
      await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
      const advance = () =>
        trigger === 'button'
          ? fireEvent.click(screen.getByRole('button', { name: /^(Save & next|Next)$/ }))
          : fireEvent.keyDown(field, { key: 'Enter', [trigger]: true, shiftKey: true });
      advance();
      expect(onNext).toHaveBeenCalledOnce();
      expect(saveTextUnitMock).not.toHaveBeenCalled();
      onNext.mockClear();
      fireEvent.change(field, { target: { value: 'Pague {price} agora' } });
      advance();
      await waitFor(() => expect(saveTextUnitMock).toHaveBeenCalledOnce());
      expect(onNext).not.toHaveBeenCalled();
      advance();
      expect(saveTextUnitMock).toHaveBeenCalledOnce();
      editor.updateOptions({
        presentation: presentation === 'compact' ? 'full' : 'compact',
        onNext,
      });
      expect(screen.getByRole('textbox', { name: 'Translation' })).toBe(field);
      await act(async () => {
        finishSave({ target: 'Pague {price} agora' });
        await Promise.resolve();
      });
      await waitFor(() => expect(onNext).toHaveBeenCalledOnce());
      expect(editor.onSaved).toHaveBeenCalledOnce();
    },
  );

  it.each(['ctrlKey', 'metaKey'] as const)(
    'does not fall back to saving with %s + Shift + Enter at the last passage',
    async (modifier) => {
      editorPreference.enabled = false;
      const editor = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
        presentation: 'compact',
      });
      const field = await screen.findByRole('textbox', { name: 'Translation' });
      await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
      fireEvent.change(field, { target: { value: 'Pague {price} agora' } });

      fireEvent.keyDown(field, { key: 'Enter', [modifier]: true, shiftKey: true });

      expect(screen.getByRole('button', { name: 'Save & next' })).toBeDisabled();
      expect(checkTextUnitIntegrityMock).not.toHaveBeenCalled();
      expect(saveTextUnitMock).not.toHaveBeenCalled();
      expect(editor.onSaved).not.toHaveBeenCalled();
      expect(field).toHaveValue('Pague {price} agora');
    },
  );

  it.each(['close', 'occurrence', 'unmount'] as const)(
    'does not advance a completed save after %s',
    async (action) => {
      editorPreference.enabled = false;
      const onNext = vi.fn();
      let finishSave!: (value: unknown) => void;
      saveTextUnitMock.mockImplementation(
        () =>
          new Promise((resolve) => {
            finishSave = resolve;
          }),
      );
      const editor = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
        presentation: 'compact',
        onNext,
        navigationKey: 1,
      });
      const field = await screen.findByRole('textbox', { name: 'Translation' });
      await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
      fireEvent.change(field, { target: { value: 'Pague {price} agora' } });
      fireEvent.click(screen.getByRole('button', { name: 'Save & next' }));
      await waitFor(() => expect(saveTextUnitMock).toHaveBeenCalledOnce());
      if (action === 'close') fireEvent.click(screen.getByRole('button', { name: 'Close editor' }));
      else if (action === 'occurrence')
        editor.updateOptions({ presentation: 'compact', onNext, navigationKey: 2 });
      else editor.unmount();
      await act(async () => {
        finishSave({ target: 'Pague {price} agora' });
        await Promise.resolve();
      });
      await waitFor(() => expect(editor.onSaved).toHaveBeenCalledOnce());
      expect(onNext).not.toHaveBeenCalled();
    },
  );

  it.each(['bypass', 'retry'] as const)(
    'retains Save & next intent through integrity %s',
    async (action) => {
      editorPreference.enabled = false;
      currentUserRole.role = 'ROLE_ADMIN';
      if (action === 'bypass')
        checkTextUnitIntegrityMock.mockResolvedValueOnce({ checkResult: false });
      else
        checkTextUnitIntegrityMock.mockRejectedValueOnce(
          Object.assign(new Error('Unavailable'), { status: 400 }),
        );
      const onNext = vi.fn();
      renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, { presentation: 'compact', onNext });
      const field = await screen.findByRole('textbox', { name: 'Translation' });
      await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
      fireEvent.change(field, { target: { value: 'Pague {price} agora' } });
      fireEvent.click(screen.getByRole('button', { name: 'Save & next' }));
      const confirm = await screen.findByRole('button', {
        name: action === 'bypass' ? 'Save anyway' : 'Try again',
      });
      expect(onNext).not.toHaveBeenCalled();
      expect(saveTextUnitMock).not.toHaveBeenCalled();
      fireEvent.click(confirm);
      await waitFor(() => expect(onNext).toHaveBeenCalledOnce());
      expect(saveTextUnitMock).toHaveBeenCalledOnce();
    },
  );

  it.each(['button', 'ctrlKey', 'metaKey'] as const)(
    'retains a failed compact save without advancing using %s',
    async (trigger) => {
      editorPreference.enabled = false;
      const onNext = vi.fn();
      saveTextUnitMock.mockRejectedValueOnce(
        Object.assign(new Error('Translation changed'), { status: 409 }),
      );
      const editor = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
        presentation: 'compact',
        onNext,
      });
      const field = await screen.findByRole('textbox', { name: 'Translation' });
      await waitFor(() => expect(field).toHaveValue('Pagar {price} agora'));
      fireEvent.change(field, { target: { value: 'Pague {price} agora' } });
      searchTextUnitsMock.mockResolvedValue([
        {
          tmTextUnitId: 3,
          tmTextUnitVariantId: 31,
          localeId: 17,
          source: 'Pay {price} now',
          target: 'Server correction',
          targetLocale: 'pt-PT',
          status: 'APPROVED',
          includedInLocalizedFile: true,
        },
      ]);
      if (trigger === 'button')
        fireEvent.click(screen.getByRole('button', { name: 'Save & next' }));
      else fireEvent.keyDown(field, { key: 'Enter', [trigger]: true, shiftKey: true });
      await screen.findByText('Translation changed');
      expect(saveTextUnitMock).toHaveBeenCalledWith(
        expect.objectContaining({ expectedVariantId: 30 }),
      );
      expect(onNext).not.toHaveBeenCalled();
      expect(field).toHaveValue('Pague {price} agora');
      await screen.findByText(/This translation changed while you had a draft/);
      editor.unmount();
      const reopened = renderEmbeddedEditor(editor.queryClient, 3, 'pt-PT', undefined, {
        presentation: 'compact',
      });
      expect(await screen.findByRole('textbox', { name: 'Translation' })).toHaveValue(
        'Pague {price} agora',
      );
      reopened.updateOptions({ presentation: 'full' });
      fireEvent.click(screen.getByRole('button', { name: 'Reset' }));
      await waitFor(() =>
        expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(
          'Server correction',
        ),
      );
    },
  );

  it('requires an absent current variant when saving the first translation', async () => {
    editorPreference.enabled = false;
    searchTextUnitsMock.mockResolvedValue([
      {
        tmTextUnitId: 3,
        tmTextUnitVariantId: null,
        localeId: 17,
        source: 'Pay now',
        target: null,
        targetLocale: 'pt-PT',
        status: 'TRANSLATION_NEEDED',
        includedInLocalizedFile: true,
      },
    ]);
    const editor = renderEmbeddedEditor(undefined, 3, 'pt-PT', undefined, {
      presentation: 'compact',
    });
    const field = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(field).toBeEnabled());
    fireEvent.change(field, { target: { value: 'Pague agora' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(editor.onSaved).toHaveBeenCalledOnce());
    expect(saveTextUnitMock).toHaveBeenCalledWith(
      expect.objectContaining({ expectedVariantId: null, target: 'Pague agora' }),
    );
  });

  it('retains embedded translation and feedback drafts with their original variant after closing', async () => {
    editorPreference.enabled = false;
    fetchTextUnitFeedbackBaselineMock.mockResolvedValue({
      target: 'Pagar {price} agora',
      ai: true,
      kind: 'AI_TRANSLATE',
    });
    const first = renderEmbeddedEditor();
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(
        'Pagar {price} agora',
      ),
    );
    fireEvent.change(screen.getByRole('textbox', { name: 'Translation' }), {
      target: { value: 'Pague {price} agora' },
    });
    const widget = await screen.findByRole('region', { name: 'AI translation feedback' });
    fireEvent.click(within(widget).getByRole('button', { name: 'Tone/style' }));
    fireEvent.change(within(widget).getByRole('textbox', { name: 'AI feedback note' }), {
      target: { value: 'Keep this reviewer note.' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Close editor' }));
    expect(first.onClose).toHaveBeenCalledOnce();
    expect(screen.queryByRole('dialog', { name: 'Discard changes?' })).not.toBeInTheDocument();
    first.unmount();
    const unload = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(unload);
    expect(unload.defaultPrevented).toBe(true);

    const reopened = renderEmbeddedEditor(first.queryClient);
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(
        'Pague {price} agora',
      ),
    );
    expect(screen.getByRole('textbox', { name: 'AI feedback note' })).toHaveValue(
      'Keep this reviewer note.',
    );
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(reopened.onSaved).toHaveBeenCalledOnce());
    expect(saveTextUnitMock).toHaveBeenCalledWith(
      expect.objectContaining({
        target: 'Pague {price} agora',
        reviewedVariantId: 30,
        reviewFeedback: expect.objectContaining({
          reason: 'TONE_STYLE',
          note: 'Keep this reviewer note.',
        }) as unknown,
      }),
    );
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled());
    reopened.unmount();
    expect(
      first.queryClient.getQueryCache().findAll({ queryKey: ['text-unit-detail-draft'] }),
    ).toHaveLength(0);
    const afterSave = new Event('beforeunload', { cancelable: true });
    window.dispatchEvent(afterSave);
    expect(afterSave.defaultPrevented).toBe(false);
  });

  it('keeps embedded drafts isolated by text unit, locale and account', async () => {
    editorPreference.enabled = false;
    const first = renderEmbeddedEditor();
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(
        'Pagar {price} agora',
      ),
    );
    fireEvent.change(screen.getByRole('textbox', { name: 'Translation' }), {
      target: { value: 'My private draft' },
    });
    first.unmount();
    for (const [id, locale, username] of [
      [4, 'pt-PT', 'translator'],
      [3, 'fr', 'translator'],
      [3, 'pt-PT', 'other-user'],
    ] as const) {
      currentUserRole.username = username;
      const other = renderEmbeddedEditor(first.queryClient, id, locale);
      await waitFor(() =>
        expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(
          'Pagar {price} agora',
        ),
      );
      other.unmount();
    }
    currentUserRole.username = 'translator';
    renderEmbeddedEditor(first.queryClient);
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue('My private draft'),
    );
  });

  it('keeps a stale embedded draft and requires Reset before saving a changed server version', async () => {
    editorPreference.enabled = false;
    const first = renderEmbeddedEditor();
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(
        'Pagar {price} agora',
      ),
    );
    fireEvent.change(screen.getByRole('textbox', { name: 'Translation' }), {
      target: { value: 'My original draft' },
    });
    first.unmount();
    first.queryClient.setQueryData(['text-unit-detail', 3, 'pt-PT'], {
      tmTextUnitId: 3,
      tmTextUnitVariantId: 31,
      localeId: 17,
      source: 'New source',
      target: 'Server correction',
      targetLocale: 'pt-PT',
      status: 'APPROVED',
      includedInLocalizedFile: true,
    });
    renderEmbeddedEditor(first.queryClient);
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue('My original draft'),
    );
    expect(screen.getByText(/This translation changed while you had a draft/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(
      first.queryClient.getQueryData(['text-unit-detail-draft', 'translator:3:pt-PT']),
    ).toEqual(expect.objectContaining({ baselineVariantId: 30, source: 'Pay {price} now' }));
    fireEvent.click(screen.getByRole('button', { name: 'Reset' }));
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue('Server correction'),
    );
    expect(
      screen.queryByText(/This translation changed while you had a draft/),
    ).not.toBeInTheDocument();
  });

  it('finishes an embedded save safely after the editor closes and reopens', async () => {
    editorPreference.enabled = false;
    let resolveSave!: (value: TextUnitsApi.ApiTextUnit) => void;
    saveTextUnitMock.mockImplementation(
      () =>
        new Promise((resolve) => {
          resolveSave = resolve;
        }),
    );
    const first = renderEmbeddedEditor();
    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue(
        'Pagar {price} agora',
      ),
    );
    fireEvent.change(screen.getByRole('textbox', { name: 'Translation' }), {
      target: { value: 'Saved while away' },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(saveTextUnitMock).toHaveBeenCalledOnce());
    first.unmount();
    const reopened = renderEmbeddedEditor(first.queryClient);
    expect(screen.getByRole('button', { name: 'Saving…' })).toBeDisabled();
    const saved = {
      tmTextUnitId: 3,
      tmTextUnitVariantId: 31,
      localeId: 17,
      source: 'Pay {price} now',
      target: 'Saved while away',
      targetLocale: 'pt-PT',
      status: 'APPROVED',
      includedInLocalizedFile: true,
    };
    searchTextUnitsMock.mockResolvedValue([saved]);
    await act(async () => {
      resolveSave(saved as TextUnitsApi.ApiTextUnit);
      await Promise.resolve();
    });
    await waitFor(() => expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled());
    expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveValue('Saved while away');
    expect(first.onSaved).toHaveBeenCalledOnce();
    expect(reopened.onSaved).not.toHaveBeenCalled();
    reopened.unmount();
    expect(
      first.queryClient.getQueryCache().findAll({ queryKey: ['text-unit-detail-draft'] }),
    ).toHaveLength(0);
  });

  it('captures optional feedback on the translation save without requesting another AI review', async () => {
    editorPreference.enabled = false;
    fetchTextUnitFeedbackBaselineMock.mockResolvedValue({
      target: 'Pagar {price} agora',
      ai: true,
      kind: 'AI_TRANSLATE',
    });
    renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledOnce());
    expect(
      screen.queryByRole('region', { name: 'AI translation feedback' }),
    ).not.toBeInTheDocument();

    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    const widget = await screen.findByRole('region', { name: 'AI translation feedback' });
    fireEvent.click(within(widget).getByRole('button', { name: 'Tone/style' }));
    fireEvent.change(within(widget).getByRole('textbox', { name: 'AI feedback note' }), {
      target: { value: 'Use the imperative for this action.' },
    });
    expect(requestAiReviewMock).toHaveBeenCalledOnce();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(saveTextUnitMock).toHaveBeenCalledWith(
        expect.objectContaining({
          tmTextUnitId: 3,
          localeId: 17,
          target: 'Pague {price} agora',
          reviewedVariantId: 30,
          feedbackOperationId: expect.any(String) as unknown,
          reviewFeedback: {
            reason: 'TONE_STYLE',
            note: 'Use the imperative for this action.',
            chatUsed: false,
            aiSuggestionUsed: false,
          },
        }),
      ),
    );
  });

  it('retains feedback after a failed save and reuses its exact operation when retried', async () => {
    editorPreference.enabled = false;
    fetchTextUnitFeedbackBaselineMock.mockResolvedValue({
      target: 'Pagar {price} agora',
      ai: true,
      kind: 'AI_TRANSLATE',
    });
    saveTextUnitMock.mockRejectedValueOnce(new Error('Save failed'));
    renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    const note = await screen.findByRole('textbox', { name: 'AI feedback note' });
    fireEvent.change(note, { target: { value: 'Keep the action direct.' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    expect(await screen.findByText('Save failed')).toBeVisible();
    expect(note).toHaveValue('Keep the action direct.');
    expect(editor).toHaveValue('Pague {price} agora');
    const firstRequest = saveTextUnitMock.mock.calls[0][0] as TextUnitsApi.SaveTextUnitRequest;
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(saveTextUnitMock).toHaveBeenCalledTimes(2));
    expect(saveTextUnitMock.mock.calls[1][0]).toEqual(firstRequest);
  });

  it('protects feedback-only drafts on Back and clears them with Reset', async () => {
    editorPreference.enabled = false;
    fetchTextUnitFeedbackBaselineMock.mockResolvedValue({
      target: 'Pagar {price} agora',
      ai: true,
      kind: 'AI_TRANSLATE',
    });
    renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    const note = await screen.findByRole('textbox', { name: 'AI feedback note' });
    fireEvent.change(note, { target: { value: 'The original is appropriate here.' } });
    fireEvent.change(editor, { target: { value: 'Pagar {price} agora' } });
    expect(screen.getByRole('region', { name: 'AI translation feedback' })).toBeVisible();
    expect(note).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Back to workbench' }));
    expect(await screen.findByRole('alertdialog')).toHaveTextContent('Discard unsaved changes?');
    fireEvent.click(screen.getByRole('button', { name: 'Keep editing' }));
    expect(note).toHaveValue('The original is appropriate here.');
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    expect(note).toBeEnabled();
    expect(note).toHaveValue('The original is appropriate here.');
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    fireEvent.click(screen.getByRole('button', { name: 'Reset' }));
    expect(screen.getByRole('textbox', { name: 'AI feedback note' })).toBe(note);
    expect(note).toHaveValue('');
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Back to workbench' }));
    expect(await screen.findByTestId('workbench-destination')).toBeInTheDocument();
    expect(screen.queryByRole('alertdialog')).not.toBeInTheDocument();
  });

  it('returns to the full content preview URL after guarding unsaved translation changes', async () => {
    editorPreference.enabled = false;
    const from = '/content?repoId=1&branchId=5&locale=pt-PT&assetId=11&q=guide';
    renderTextUnitDetailPage({
      pathname: '/text-units/3',
      search: '?locale=pt-PT',
      state: { from },
    });
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    const back = screen.getByRole('button', { name: 'Back to content' });
    expect(back).toHaveAttribute('title', 'Back to content');
    fireEvent.click(back);
    expect(await screen.findByRole('alertdialog')).toHaveTextContent('Discard unsaved changes?');
    expect(screen.queryByTestId('content-destination')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Keep editing' }));
    expect(editor).toHaveValue('Pague {price} agora');
    fireEvent.click(back);
    fireEvent.click(
      within(await screen.findByRole('alertdialog')).getByRole('button', {
        name: 'Discard changes',
      }),
    );
    expect(await screen.findByTestId('content-destination')).toHaveTextContent(from);
  });

  it('freezes the feedback baseline when a refreshed current translation arrives during editing', async () => {
    editorPreference.enabled = false;
    fetchTextUnitFeedbackBaselineMock.mockResolvedValue({
      target: 'Pagar {price} agora',
      ai: true,
      kind: 'AI_TRANSLATE',
    });
    const { queryClient } = renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    const note = await screen.findByRole('textbox', { name: 'AI feedback note' });
    fireEvent.change(note, { target: { value: 'The edited version uses the imperative.' } });
    act(() => {
      queryClient.setQueryData<TextUnitsApi.ApiTextUnit>(
        ['text-unit-detail', 3, 'pt-PT'],
        (current) =>
          current ? { ...current, tmTextUnitVariantId: 31, target: 'Novo texto {price}' } : current,
      );
    });
    expect(editor).toHaveValue('Pague {price} agora');
    expect(note).toHaveValue('The edited version uses the imperative.');
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() =>
      expect(saveTextUnitMock).toHaveBeenCalledWith(
        expect.objectContaining({
          reviewedVariantId: 30,
          target: 'Pague {price} agora',
        }),
      ),
    );
  });

  it('holds feedback and navigation while integrity validation is in progress', async () => {
    editorPreference.enabled = false;
    fetchTextUnitFeedbackBaselineMock.mockResolvedValue({
      target: 'Pagar {price} agora',
      ai: true,
      kind: 'AI_TRANSLATE',
    });
    let finishValidation!: (result: { checkResult: boolean }) => void;
    checkTextUnitIntegrityMock.mockReturnValue(
      new Promise<{ checkResult: boolean }>((resolve) => {
        finishValidation = resolve;
      }),
    );
    renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    const note = await screen.findByRole('textbox', { name: 'AI feedback note' });
    fireEvent.change(note, { target: { value: 'Use the imperative.' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(checkTextUnitIntegrityMock).toHaveBeenCalledOnce());
    expect(editor).toBeDisabled();
    expect(note).toBeDisabled();
    fireEvent.click(screen.getByRole('button', { name: 'Back to workbench' }));
    expect(screen.queryByRole('heading', { name: 'Workbench dashboard' })).not.toBeInTheDocument();
    act(() => finishValidation({ checkResult: true }));
    await waitFor(() =>
      expect(saveTextUnitMock).toHaveBeenCalledWith(
        expect.objectContaining({
          reviewFeedback: expect.objectContaining({ note: 'Use the imperative.' }) as unknown,
        }),
      ),
    );
  });

  it('ignores an integrity result after the Details editor has been unmounted', async () => {
    editorPreference.enabled = false;
    let finishValidation!: (result: { checkResult: boolean }) => void;
    const validation = new Promise<{ checkResult: boolean }>((resolve) => {
      finishValidation = resolve;
    });
    checkTextUnitIntegrityMock.mockReturnValue(validation);
    const { unmount } = renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));
    await waitFor(() => expect(checkTextUnitIntegrityMock).toHaveBeenCalledOnce());
    unmount();
    await act(async () => {
      finishValidation({ checkResult: true });
      await validation;
    });
    expect(saveTextUnitMock).not.toHaveBeenCalled();
  });

  it('falls back from saved Ultra for manual review, follow-up and retry without rewriting preferences', async () => {
    editorPreference.enabled = false;
    const { queryClient } = renderTextUnitDetailPage('/text-units/3?locale=pt-PT', undefined, {
      ...preferences,
      aiReviewPreset: 'ultra',
      aiReviewAutomaticDisabled: true,
      aiReviewStyle: 'corrections_only',
    });
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    expect(screen.getByRole('button', { name: 'Review speed: Balanced' })).toHaveAttribute(
      'aria-disabled',
      'false',
    );
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    fireEvent.change(editor, { target: { value: 'Pagar {price} hoje' } });
    expect(requestAiReviewMock).not.toHaveBeenCalled();
    const reviewButton = screen.getByRole('button', { name: 'Review' });
    expect(reviewButton.closest('form')).toContainElement(
      screen.getByPlaceholderText('Chat with AI: rephrase, adjust the tone, or ask a question…'),
    );
    expect(screen.queryByRole('button', { name: 'Ask' })).not.toBeInTheDocument();
    fireEvent.click(reviewButton);
    await screen.findByText('No issues found.');
    expect(requestAiReviewMock.mock.calls[0][0]).toMatchObject({
      presetId: 'balanced',
      requestType: 'manual',
      reviewStyle: 'corrections_only',
      surface: 'text_unit_detail',
      target: 'Pagar {price} hoje',
    });
    expect(queryClient.getQueryData(userPreferencesQueryKey('translator'))).toMatchObject({
      aiReviewPreset: 'ultra',
      aiReviewAutomaticDisabled: true,
      aiReviewStyle: 'corrections_only',
    });
    expect(saveUserPreferencesMock).not.toHaveBeenCalled();
    expect(screen.queryByRole('button', { name: 'Review' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Ask' })).toBeDisabled();
    requestAiReviewMock.mockRejectedValueOnce(new Error('Temporary review failure'));
    fireEvent.change(
      screen.getByPlaceholderText('Chat with AI: rephrase, adjust the tone, or ask a question…'),
      {
        target: { value: 'Explain the terminology.' },
      },
    );
    fireEvent.click(screen.getByRole('button', { name: 'Ask' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledTimes(3));
    expect(requestAiReviewMock.mock.calls[1][0]).toMatchObject({
      presetId: 'balanced',
      requestType: 'follow_up',
      reviewStyle: 'corrections_only',
      surface: 'text_unit_detail',
    });
    expect(requestAiReviewMock.mock.calls[2][0]).toMatchObject({
      presetId: 'balanced',
      requestType: 'retry',
      reviewStyle: 'corrections_only',
      surface: 'text_unit_detail',
      target: 'Pagar {price} hoje',
    });
    for (const [request] of requestAiReviewMock.mock.calls) {
      expect(request).not.toHaveProperty('profileId');
      expect(request).not.toHaveProperty('reasoningEffort');
      expect(request).not.toHaveProperty('modelName');
    }
  });

  it('waits for a saved style before refreshing automatic review and discards the previous style result', async () => {
    let finishOldReview!: (value: AiReviewApi.AiReviewResponse) => void;
    let finishSave!: (value: ApiUserPreferences) => void;
    requestAiReviewMock.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishOldReview = resolve;
        }),
    );
    saveUserPreferencesMock.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishSave = resolve;
        }),
    );
    renderTextUnitDetailPage('/text-units/3?locale=pt-PT', undefined, {
      ...preferences,
      aiReviewStyle: 'corrections_only',
    });
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledTimes(1));
    const oldSignal = (requestAiReviewMock.mock.calls[0][1] as { signal: AbortSignal }).signal;
    expect(requestAiReviewMock.mock.calls[0][0]).toMatchObject({ reviewStyle: 'corrections_only' });

    fireEvent.click(screen.getByRole('button', { name: 'Review speed: Balanced' }));
    const style = screen.getByRole('combobox', { name: 'Review style' });
    fireEvent.change(style, { target: { value: 'corrections_and_alternatives' } });
    await waitFor(() => expect(saveUserPreferencesMock).toHaveBeenCalledTimes(1));
    expect(saveUserPreferencesMock.mock.calls[0][0]).toEqual({
      aiReviewStyle: 'corrections_and_alternatives',
    });
    expect(requestAiReviewMock).toHaveBeenCalledTimes(1);
    expect(oldSignal.aborted).toBe(false);
    await act(async () => {
      finishSave({ ...preferences, aiReviewStyle: 'corrections_and_alternatives' });
      await Promise.resolve();
    });
    await screen.findByText('No issues found.');
    expect(style).toHaveValue('corrections_and_alternatives');
    expect(oldSignal.aborted).toBe(true);
    expect(requestAiReviewMock.mock.calls[1][0]).toMatchObject({
      presetId: 'balanced',
      reviewStyle: 'corrections_and_alternatives',
      requestType: 'automatic',
      surface: 'text_unit_detail',
    });
    await act(async () => {
      finishOldReview({
        message: { role: 'assistant', content: 'Old corrections-only answer' },
        suggestions: [],
      });
      await Promise.resolve();
    });
    expect(screen.queryByText('Old corrections-only answer')).not.toBeInTheDocument();
    expect(requestAiReviewMock).toHaveBeenCalledTimes(2);
  });

  it('changes style with automatic review off without starting a review, then uses it for one-off Review', async () => {
    renderTextUnitDetailPage('/text-units/3?locale=pt-PT', undefined, {
      ...preferences,
      aiReviewAutomaticDisabled: true,
    });
    const reviewButton = await screen.findByRole('button', { name: 'Review' });
    await waitFor(() => expect(reviewButton).toBeEnabled());
    fireEvent.click(reviewButton);
    await screen.findByText('No issues found.');
    expect(requestAiReviewMock.mock.calls[0][0]).toMatchObject({
      reviewStyle: 'corrections_and_alternatives',
    });
    saveUserPreferencesMock.mockResolvedValue({
      ...preferences,
      aiReviewAutomaticDisabled: true,
      aiReviewStyle: 'corrections_only',
    });
    fireEvent.click(screen.getByRole('button', { name: 'Review speed: Balanced' }));
    fireEvent.change(screen.getByRole('combobox', { name: 'Review style' }), {
      target: { value: 'corrections_only' },
    });
    await waitFor(() =>
      expect(screen.getByRole('combobox', { name: 'Review style' })).toHaveValue(
        'corrections_only',
      ),
    );
    expect(saveUserPreferencesMock.mock.calls[0][0]).toEqual({ aiReviewStyle: 'corrections_only' });
    expect(screen.getByRole('checkbox', { name: 'Automatic review' })).not.toBeChecked();
    expect(screen.queryByText('No issues found.')).not.toBeInTheDocument();
    expect(requestAiReviewMock).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: 'Review' }));
    await screen.findByText('No issues found.');
    expect(requestAiReviewMock.mock.calls[1][0]).toMatchObject({
      presetId: 'balanced',
      reviewStyle: 'corrections_only',
      requestType: 'manual',
      surface: 'text_unit_detail',
    });
    expect(screen.getByRole('checkbox', { name: 'Automatic review' })).not.toBeChecked();
    expect(requestAiReviewMock).toHaveBeenCalledTimes(2);
  });

  it('saves score visibility without cancelling or repeating the review or clearing its result', async () => {
    let finishReview!: (value: AiReviewApi.AiReviewResponse) => void;
    requestAiReviewMock.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishReview = resolve;
        }),
    );
    renderTextUnitDetailPage();
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledTimes(1));
    const signal = (requestAiReviewMock.mock.calls[0][1] as { signal: AbortSignal }).signal;
    fireEvent.click(screen.getByRole('button', { name: 'Review speed: Balanced' }));
    expect(screen.getByRole('combobox', { name: 'Review style' })).toHaveValue(
      'corrections_and_alternatives',
    );
    const scoreToggle = screen.getByRole('checkbox', { name: 'Show score' });
    expect(scoreToggle).toBeChecked();
    saveUserPreferencesMock.mockResolvedValue({ ...preferences, aiReviewShowScore: false });
    fireEvent.click(scoreToggle);
    await waitFor(() => expect(scoreToggle).not.toBeChecked());
    expect(saveUserPreferencesMock.mock.calls[0][0]).toEqual({ aiReviewShowScore: false });
    expect(signal.aborted).toBe(false);
    expect(requestAiReviewMock).toHaveBeenCalledTimes(1);
    await act(async () => {
      finishReview({
        message: { role: 'assistant', content: 'Current translation is valid.' },
        suggestions: [],
        review: { score: 2, explanation: 'Current translation is valid.', confidenceLevel: 94 },
      });
      await Promise.resolve();
    });
    await screen.findByText('Current translation is valid.');
    expect(screen.queryByLabelText('Model confidence: 94 out of 100')).not.toBeInTheDocument();
    saveUserPreferencesMock.mockResolvedValue({ ...preferences, aiReviewShowScore: true });
    fireEvent.click(scoreToggle);
    expect(await screen.findByLabelText('Model confidence: 94 out of 100')).toHaveTextContent(
      /^94$/,
    );
    expect(saveUserPreferencesMock.mock.calls[1][0]).toEqual({ aiReviewShowScore: true });
    expect(screen.getByText('Current translation is valid.')).toBeVisible();
    expect(requestAiReviewMock).toHaveBeenCalledTimes(1);
    expect(requestAiReviewMock.mock.calls[0][0]).not.toHaveProperty('showScore');
  });

  it('keeps the speed control beside the AI Chat Review title while the conversation is collapsed', async () => {
    renderTextUnitDetailPage();
    await screen.findByText('No issues found.');
    const titleButton = screen.getByRole('button', { name: 'AI Chat Review' });
    const speedButton = screen.getByRole('button', { name: 'Review speed: Balanced' });
    expect(titleButton.parentElement).toContainElement(speedButton);
    expect(titleButton).not.toContainElement(speedButton);
    expect(screen.queryByRole('combobox', { name: 'Model' })).not.toBeInTheDocument();
    fireEvent.click(titleButton);
    expect(
      screen.queryByPlaceholderText('Chat with AI: rephrase, adjust the tone, or ask a question…'),
    ).not.toBeInTheDocument();
    expect(speedButton).toBeVisible();
    fireEvent.click(speedButton);
    expect(screen.getByRole('slider', { name: 'Review speed' })).toBeVisible();
    expect(screen.queryByRole('button', { name: 'AI review settings' })).not.toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Automatic review' })).toBeChecked();
    expect(screen.queryByRole('combobox', { name: 'Model' })).not.toBeInTheDocument();
  });

  it('retries a failed preferences load from the speed popup before requesting review', async () => {
    fetchUserPreferencesMock.mockRejectedValueOnce(new Error('Settings unavailable'));
    renderTextUnitDetailPage('/text-units/3?locale=pt-PT', undefined, null);
    await waitFor(() => expect(fetchUserPreferencesMock).toHaveBeenCalledTimes(1));
    const speedButton = await screen.findByRole('button', { name: 'Review speed: Balanced' });
    await waitFor(() => expect(speedButton).toHaveAttribute('aria-disabled', 'false'));
    fireEvent.click(speedButton);
    const panel = screen.getByRole('dialog', { name: 'Review speed' });
    expect(await within(panel).findByRole('alert')).toHaveTextContent(
      'Could not load AI review settings.',
    );
    expect(within(panel).getByRole('slider', { name: 'Review speed' })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
    expect(requestAiReviewMock).not.toHaveBeenCalled();

    fireEvent.click(within(panel).getByRole('button', { name: 'Try again' }));
    await screen.findByText('No issues found.');
    expect(fetchUserPreferencesMock).toHaveBeenCalledTimes(2);
    expect(requestAiReviewMock.mock.calls[0][0]).toMatchObject({
      presetId: 'balanced',
      requestType: 'automatic',
    });
  });

  it('keeps the selected preset for Ask and retry after disabling automatic review', async () => {
    const { queryClient } = renderTextUnitDetailPage('/text-units/3?locale=pt-PT', undefined, {
      ...preferences,
      aiReviewPreset: 'deep',
    });
    await screen.findByText('No issues found.');
    saveUserPreferencesMock.mockResolvedValue({
      ...preferences,
      aiReviewPreset: 'deep',
      aiReviewAutomaticDisabled: true,
    });
    fireEvent.click(screen.getByRole('button', { name: 'Review speed: Balanced' }));
    fireEvent.click(screen.getByRole('checkbox', { name: 'Automatic review' }));
    await waitFor(() =>
      expect(screen.getByRole('checkbox', { name: 'Automatic review' })).not.toBeChecked(),
    );
    expect(saveUserPreferencesMock.mock.calls[0][0]).toEqual({ aiReviewAutomaticDisabled: true });
    expect(queryClient.getQueryData(userPreferencesQueryKey('translator'))).toMatchObject({
      aiReviewPreset: 'deep',
      aiReviewAutomaticDisabled: true,
    });
    expect(requestAiReviewMock).toHaveBeenCalledTimes(1);
    requestAiReviewMock.mockRejectedValueOnce(new Error('Temporary review failure'));
    fireEvent.change(
      screen.getByPlaceholderText('Chat with AI: rephrase, adjust the tone, or ask a question…'),
      { target: { value: 'Explain the terminology.' } },
    );
    fireEvent.click(screen.getByRole('button', { name: 'Ask' }));
    fireEvent.click(await screen.findByRole('button', { name: 'Retry' }));
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledTimes(3));
    expect(requestAiReviewMock.mock.calls[1][0]).toMatchObject({
      presetId: 'balanced',
      requestType: 'follow_up',
    });
    expect(requestAiReviewMock.mock.calls[2][0]).toMatchObject({
      presetId: 'balanced',
      requestType: 'retry',
    });
  });

  it('enables automatic review without changing the selected preset', async () => {
    renderTextUnitDetailPage('/text-units/3?locale=pt-PT', undefined, {
      ...preferences,
      aiReviewPreset: 'thorough',
      aiReviewAutomaticDisabled: true,
    });
    const speedButton = await screen.findByRole('button', { name: 'Review speed: Balanced' });
    expect(requestAiReviewMock).not.toHaveBeenCalled();
    saveUserPreferencesMock.mockResolvedValue({ ...preferences, aiReviewPreset: 'thorough' });
    fireEvent.click(speedButton);
    fireEvent.click(screen.getByRole('checkbox', { name: 'Automatic review' }));
    await screen.findByText('No issues found.');
    expect(saveUserPreferencesMock.mock.calls[0][0]).toEqual({ aiReviewAutomaticDisabled: false });
    expect(requestAiReviewMock).toHaveBeenCalledTimes(1);
    expect(requestAiReviewMock.mock.calls[0][0]).toMatchObject({
      presetId: 'balanced',
      requestType: 'automatic',
    });
  });

  it.each([
    ['version_a', 'high', 'fast', 'Fast'],
    ['version_b', 'medium', 'balanced', 'Balanced'],
    ['version_b', 'high', 'balanced', 'Balanced'],
    ['version_b', 'low', 'balanced', 'Balanced'],
  ] as const)(
    'uses the compatible preset for legacy %s/%s preferences',
    async (profile, effort, preset, label) => {
      renderTextUnitDetailPage('/text-units/3?locale=pt-PT', undefined, {
        ...preferences,
        aiReviewPreset: undefined,
        aiReviewProfile: profile,
        aiReviewReasoningEffort: effort,
      });

      await screen.findByText('No issues found.');

      expect(screen.getByRole('button', { name: `Review speed: ${label}` })).toHaveAttribute(
        'aria-disabled',
        'false',
      );
      expect(requestAiReviewMock.mock.calls[0][0]).toMatchObject({
        presetId: preset,
        requestType: 'automatic',
      });
      expect(saveUserPreferencesMock).not.toHaveBeenCalled();
    },
  );

  it('keeps automatic review off and discards the old manual response when speed changes', async () => {
    let finishOldReview!: (value: {
      message: { role: 'assistant'; content: string };
      suggestions: [];
    }) => void;
    requestAiReviewMock.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishOldReview = resolve;
        }),
    );
    saveUserPreferencesMock.mockResolvedValue({
      ...preferences,
      aiReviewPreset: 'fast',
      aiReviewAutomaticDisabled: true,
    });
    renderTextUnitDetailPage('/text-units/3?locale=pt-PT', undefined, {
      ...preferences,
      aiReviewAutomaticDisabled: true,
    });
    fireEvent.click(await screen.findByRole('button', { name: 'Review' }));
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledTimes(1));
    const oldSignal = (requestAiReviewMock.mock.calls[0][1] as { signal: AbortSignal }).signal;
    fireEvent.click(screen.getByRole('button', { name: 'Review speed: Balanced' }));
    const slider = screen.getByRole('slider', { name: 'Review speed' });
    fireEvent.change(slider, { target: { value: '1' } });
    fireEvent.pointerUp(slider);
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Review speed: Fast' })).toHaveAttribute(
        'aria-disabled',
        'false',
      ),
    );
    expect(saveUserPreferencesMock.mock.calls[0][0]).toEqual({ aiReviewPreset: 'fast' });
    expect(oldSignal.aborted).toBe(true);
    await act(async () => {
      finishOldReview({
        message: { role: 'assistant', content: 'Old preset answer' },
        suggestions: [],
      });
      await Promise.resolve();
    });
    expect(screen.queryByText('Old preset answer')).not.toBeInTheDocument();
    expect(screen.getByRole('checkbox', { name: 'Automatic review' })).not.toBeChecked();
    expect(requestAiReviewMock).toHaveBeenCalledTimes(1);
    fireEvent.click(screen.getByRole('button', { name: 'Review' }));
    await screen.findByText('No issues found.');
    expect(requestAiReviewMock).toHaveBeenCalledTimes(2);
    expect(requestAiReviewMock.mock.calls[1][0]).toMatchObject({
      presetId: 'fast',
      requestType: 'manual',
      surface: 'text_unit_detail',
    });
  });

  it('uses Ultra for automatic review and manual Ask', async () => {
    currentUserRole.role = 'ROLE_ADMIN';
    const saved = { ...preferences, aiReviewPreset: 'ultra' as const };
    const { queryClient } = renderTextUnitDetailPage(
      '/text-units/3?locale=pt-PT',
      undefined,
      saved,
    );
    await screen.findByText('No issues found.');
    expect(screen.getByRole('button', { name: 'Review speed: Ultra' })).toHaveTextContent('Ultra');
    expect(requestAiReviewMock.mock.calls[0][0]).toMatchObject({
      presetId: 'ultra',
      requestType: 'automatic',
    });
    fireEvent.change(
      screen.getByPlaceholderText('Chat with AI: rephrase, adjust the tone, or ask a question…'),
      { target: { value: 'Explain the terminology.' } },
    );
    fireEvent.click(screen.getByRole('button', { name: 'Ask' }));
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledTimes(2));
    expect(requestAiReviewMock.mock.calls[1][0]).toMatchObject({
      presetId: 'ultra',
      requestType: 'follow_up',
    });
    expect(queryClient.getQueryData(userPreferencesQueryKey('translator'))).toMatchObject({
      aiReviewPreset: 'ultra',
      aiReviewAutomaticDisabled: false,
    });
    expect(saveUserPreferencesMock).not.toHaveBeenCalled();
  });

  it('saves the selected speed before replacing an automatic review and ignores its old result', async () => {
    let finishOldReview!: (value: AiReviewApi.AiReviewResponse) => void;
    let finishSave!: (value: ApiUserPreferences) => void;
    requestAiReviewMock.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishOldReview = resolve;
        }),
    );
    saveUserPreferencesMock.mockImplementationOnce(
      () =>
        new Promise((resolve) => {
          finishSave = resolve;
        }),
    );
    const { queryClient } = renderTextUnitDetailPage();
    await waitFor(() => expect(requestAiReviewMock).toHaveBeenCalledTimes(1));
    const oldSignal = (requestAiReviewMock.mock.calls[0][1] as { signal: AbortSignal }).signal;
    expect(requestAiReviewMock.mock.calls[0][0]).toMatchObject({ presetId: 'balanced' });

    fireEvent.click(screen.getByRole('button', { name: 'Review speed: Balanced' }));
    const slider = screen.getByRole('slider', { name: 'Review speed' });
    fireEvent.change(slider, { target: { value: '1' } });
    fireEvent.keyUp(slider, { key: 'ArrowLeft' });
    await waitFor(() => expect(saveUserPreferencesMock).toHaveBeenCalledTimes(1));
    expect(saveUserPreferencesMock.mock.calls[0][0]).toEqual({ aiReviewPreset: 'fast' });
    expect(screen.getByRole('button', { name: 'Review speed: Balanced' })).toHaveAttribute(
      'aria-disabled',
      'true',
    );
    expect(queryClient.getQueryData(userPreferencesQueryKey('translator'))).toMatchObject({
      aiReviewPreset: 'balanced',
    });
    expect(oldSignal.aborted).toBe(false);
    expect(requestAiReviewMock).toHaveBeenCalledTimes(1);

    await act(async () => {
      finishSave({ ...preferences, aiReviewPreset: 'fast' });
      await Promise.resolve();
    });
    await screen.findByText('No issues found.');
    expect(screen.getByRole('button', { name: 'Review speed: Fast' })).toHaveAttribute(
      'aria-disabled',
      'false',
    );
    expect(queryClient.getQueryData(userPreferencesQueryKey('translator'))).toMatchObject({
      aiReviewPreset: 'fast',
    });
    expect(oldSignal.aborted).toBe(true);
    expect(requestAiReviewMock.mock.calls[1][0]).toMatchObject({
      presetId: 'fast',
      requestType: 'automatic',
      surface: 'text_unit_detail',
    });

    await act(async () => {
      finishOldReview({
        message: { role: 'assistant', content: 'Old balanced review' },
        suggestions: [],
      });
      await Promise.resolve();
    });
    expect(screen.queryByText('Old balanced review')).not.toBeInTheDocument();
    expect(screen.getByText('No issues found.')).toBeVisible();
    expect(requestAiReviewMock).toHaveBeenCalledTimes(2);
  });

  it('wires the protected editor into the target-locale detail route', async () => {
    const { container } = renderTextUnitDetailPage();

    expect(await screen.findByRole('textbox', { name: 'Translation' })).toHaveClass('ProseMirror');
    expect(screen.getByRole('button', { name: 'Characters' })).toBeVisible();
    expect(screen.getByRole('button', { name: 'Hidden characters: Auto' })).toBeInTheDocument();
    expect(
      screen.getByRole('button', {
        name: 'Placeholder editing is off. Edit placeholders',
      }),
    ).toBeInTheDocument();

    await waitFor(() => {
      const protectedToken = container.querySelector('.visible-text-editor__protected-token');
      expect(protectedToken).toHaveTextContent('price');
      expect(protectedToken).toHaveClass('visible-text-editor__protected-token--icu-placeholder');
    });

    expect(searchTextUnitsMock).toHaveBeenCalledWith(
      expect.objectContaining({
        localeTags: ['pt-PT'],
        searchAttribute: 'tmTextUnitIds',
        searchText: '3',
        searchType: 'exact',
      }),
    );
  });

  it('completes a source argument and sends its exact spelling through integrity validation', async () => {
    const restoreDom = installProseMirrorDomMock();
    const user = userEvent.setup();
    searchTextUnitsMock.mockResolvedValue([
      {
        tmTextUnitId: 3,
        tmTextUnitVariantId: 30,
        tmTextUnitCurrentVariantId: 30,
        localeId: 17,
        name: 'checkout.pay',
        source: 'Pay {price} now',
        target: '',
        targetLocale: 'pt-PT',
        used: true,
        status: 'APPROVED',
        includedInLocalizedFile: true,
      },
    ]);

    try {
      renderTextUnitDetailPage();
      const editor = await screen.findByRole('textbox', { name: 'Translation' });
      editor.focus();
      await user.keyboard('{{pr');

      await user.click(await screen.findByRole('option', { name: '{price} Source placeholder' }));
      await waitFor(() =>
        expect(editor.querySelector('.visible-text-editor__protected-token')).toHaveAttribute(
          'data-raw',
          '{price}',
        ),
      );
      expect(saveTextUnitMock).not.toHaveBeenCalled();

      await user.click(screen.getByRole('button', { name: 'Save' }));
      await waitFor(() =>
        expect(saveTextUnitMock).toHaveBeenCalledWith(
          expect.objectContaining({ tmTextUnitId: 3, target: '{price}' }),
        ),
      );
      expect(checkTextUnitIntegrityMock).toHaveBeenCalledWith(
        expect.objectContaining({ tmTextUnitId: 3, content: '{price}' }),
      );
    } finally {
      restoreDom();
    }
  });

  it('lazily enables shared Search and preserves the translation draft through collapse and disable', async () => {
    editorPreference.enabled = false;
    const { queryClient } = renderTextUnitDetailPage();
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue('Pagar {price} agora'));
    expect(screen.getByRole('button', { name: 'Characters' })).toBeVisible();
    expect(screen.queryByRole('button', { name: 'Search' })).not.toBeInTheDocument();
    expect(fetchRepositoriesMock).not.toHaveBeenCalled();

    fireEvent.change(editor, { target: { value: 'Pague {price} agora' } });
    act(() => {
      queryClient.setQueryData(userPreferencesQueryKey('translator'), {
        ...preferences,
        reviewProjectSearchEnabled: true,
      });
    });
    const searchToggle = await screen.findByRole('button', { name: 'Search', expanded: false });
    expect(screen.queryByRole('searchbox', { name: 'Search translation' })).not.toBeInTheDocument();
    expect(fetchRepositoriesMock).not.toHaveBeenCalled();

    fireEvent.click(searchToggle);
    expect(searchToggle).toHaveAttribute('aria-expanded', 'true');
    const searchRegion = screen.getByRole('region', { name: 'Translation search' });
    const searchPanel = within(searchRegion);
    const repositorySelect = searchPanel.getByRole('button', { name: 'Select repositories' });
    await waitFor(() => expect(fetchRepositoriesMock).toHaveBeenCalledTimes(1));
    await waitFor(() => expect(repositorySelect).toHaveTextContent('All repositories'));
    expect(searchPanel.getByRole('button', { name: 'Select search options' })).toHaveTextContent(
      'Translation · Contains',
    );
    const searchInput = searchPanel.getByLabelText('Search translation');
    expect(searchInput).toBeVisible();
    fireEvent.change(searchInput, { target: { value: '  pagamento  ' } });
    fireEvent.click(searchPanel.getByRole('button', { name: 'Add search condition' }));
    const compoundSearchInput = searchPanel.getAllByLabelText('Search translation')[0];
    expect(searchPanel.getAllByLabelText('Search translation')).toHaveLength(2);
    searchTextUnitsMock.mockResolvedValueOnce([
      {
        tmTextUnitId: 7,
        name: 'checkout.payment',
        source: 'Payment ready',
        target: 'Pagamento pronto',
        targetLocale: 'pt-PT',
        repositoryName: 'mobile',
        used: true,
        translationCreatedByUsername: 'reviewer.alice',
      },
    ]);
    fireEvent.submit(compoundSearchInput.closest('form')!);

    expect(await searchPanel.findByText('Saved by reviewer.alice')).toBeVisible();
    expect(searchTextUnitsMock).toHaveBeenLastCalledWith({
      repositoryIds: [1, 2],
      localeTags: ['pt-PT'],
      textSearch: {
        operator: 'AND',
        predicates: [{ field: 'target', searchType: 'contains', value: 'pagamento' }],
      },
      usedFilter: 'USED',
      limit: 51,
      offset: 0,
      orderedByTextUnitId: true,
    });
    fireEvent.click(searchToggle);
    expect(searchToggle).toHaveAttribute('aria-expanded', 'false');
    expect(searchRegion).toBeInTheDocument();
    expect(searchRegion).not.toBeVisible();
    expect(editor).toHaveValue('Pague {price} agora');
    fireEvent.click(searchToggle);
    expect(searchToggle).toHaveAttribute('aria-expanded', 'true');
    expect(searchRegion).toBeVisible();
    expect(searchPanel.getAllByLabelText('Search translation')[0]).toBe(compoundSearchInput);
    expect(compoundSearchInput).toBeVisible();
    expect(compoundSearchInput).toHaveValue('  pagamento  ');
    expect(searchPanel.getByText('Saved by reviewer.alice')).toBeVisible();
    expect(searchTextUnitsMock).toHaveBeenCalledTimes(2);

    act(() => {
      queryClient.setQueryData(userPreferencesQueryKey('translator'), preferences);
    });
    await waitFor(() => expect(searchToggle).not.toBeInTheDocument());
    expect(searchRegion).not.toBeInTheDocument();
    expect(editor).toBeInTheDocument();
    expect(editor).toBeVisible();
    expect(editor).toHaveValue('Pague {price} agora');
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    expect(saveTextUnitMock).not.toHaveBeenCalled();
  });

  it.each(['MF2', undefined])(
    'routes MF2 metadata %s to the guided editor and structured source preview',
    async (messageFormat) => {
      mockMf2TextUnit(messageFormat);

      const { container } = renderTextUnitDetailPage('/text-units/3?locale=fr');

      expect(
        await screen.findByRole('textbox', { name: 'Target status: active / count: 0' }),
      ).toHaveTextContent('La file est vide.');
      expect(screen.queryByRole('textbox', { name: 'Translation' })).not.toBeInTheDocument();
      expect(screen.getByText('Characters')).toBeVisible();
      expect(container.querySelector('.mf2-document-preview')).toHaveTextContent('.match');
      expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    },
  );

  it('keeps the MF2 editor, active form and selection when switching placement with assistance disabled', async () => {
    const restoreDom = installProseMirrorDomMock();
    editorPreference.enabled = false;
    mockMf2TextUnit('MF2');
    const editor = renderEmbeddedEditor(undefined, 3, 'fr', undefined, {
      presentation: 'compact',
    });
    expect(
      await screen.findByRole('textbox', { name: 'Target status: active / count: 0' }),
    ).toHaveTextContent('La file est vide.');
    fireEvent.click(
      screen.getByRole('button', {
        name: 'status: active / count: fallback Queued jobs: {$count}.',
      }),
    );
    const field = screen.getByRole('textbox', {
      name: 'Target status: active / count: fallback',
    });
    expect(field).toHaveTextContent('Queued jobs:');
    field.focus();
    const text = field.querySelector('p')?.firstChild;
    expect(text).toBeInstanceOf(Text);
    const selection = window.getSelection();
    const range = document.createRange();
    range.setStart(text!, 2);
    range.setEnd(text!, 6);
    selection?.removeAllRanges();
    selection?.addRange(range);
    fireEvent(document, new Event('selectionchange'));

    for (const presentation of ['full', 'compact'] as const) {
      editor.updateOptions({ presentation });
      expect(screen.getByRole('textbox', { name: 'Target status: active / count: fallback' })).toBe(
        field,
      );
      expect(selection?.anchorNode).toBe(text);
      expect(selection?.anchorOffset).toBe(2);
      expect(selection?.focusOffset).toBe(6);
    }
    expect(screen.queryByRole('textbox', { name: 'Translation' })).not.toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    editor.unmount();
    restoreDom();
  });

  it('honors explicit non-MF2 metadata even when the source resembles MF2', async () => {
    mockMf2TextUnit(null);

    const { container } = renderTextUnitDetailPage('/text-units/3?locale=fr');

    await waitFor(() =>
      expect(screen.getByRole('textbox', { name: 'Translation' })).toHaveTextContent(
        'La file est vide.',
      ),
    );
    expect(container.querySelector('.mf2-inline-editor')).not.toBeInTheDocument();
  });

  it('blocks invalid MF2 saves with assistance off and preserves the full valid document on save', async () => {
    editorPreference.enabled = false;
    mockMf2TextUnit('MF2');
    renderTextUnitDetailPage('/text-units/3?locale=fr');

    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    await waitFor(() => expect(editor).toHaveValue(mf2Target));
    expect(editor.tagName).toBe('TEXTAREA');

    fireEvent.change(editor, { target: { value: `${mf2Target}\n}}` } });
    expect(screen.getByRole('alert')).toHaveTextContent(/MF2 errors? before saving/);
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(checkTextUnitIntegrityMock).not.toHaveBeenCalled();
    expect(saveTextUnitMock).not.toHaveBeenCalled();

    fireEvent.change(editor, { target: { value: mf2Target.replace('active 0', 'active 1') } });
    expect(screen.getByRole('button', { name: 'Save' })).toBeDisabled();
    expect(saveTextUnitMock).not.toHaveBeenCalled();

    const nextTarget = mf2Target.replace('La file est vide.', 'Aucune tâche en attente.');
    fireEvent.change(editor, { target: { value: nextTarget } });
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    fireEvent.click(screen.getByRole('button', { name: 'Save' }));

    await waitFor(() =>
      expect(saveTextUnitMock).toHaveBeenCalledWith(
        expect.objectContaining({
          tmTextUnitId: 3,
          localeId: 17,
          target: nextTarget,
          status: 'APPROVED',
          includedInLocalizedFile: true,
        }),
      ),
    );
    expect(checkTextUnitIntegrityMock).toHaveBeenCalledWith({
      tmTextUnitId: 3,
      localeId: 17,
      content: nextTarget,
    });
  });

  it('blocks structurally changed AI suggestions and accepts equivalent MF2 spelling', async () => {
    editorPreference.enabled = false;
    mockMf2TextUnit('MF2');
    const safe = mf2Target
      .replace('select=exact', 'select=|exact|')
      .replace('La file est vide.', 'Aucune tâche en attente.');
    requestAiReviewMock.mockResolvedValue({
      message: { role: 'assistant', content: 'Suggestions' },
      suggestions: [
        { content: mf2Target.replace('active 0', 'active 1'), explanation: 'Changed a fixed key' },
        { content: safe, explanation: 'Equivalent syntax with improved prose' },
      ],
    });
    renderTextUnitDetailPage('/text-units/3?locale=fr');
    const editor = await screen.findByRole('textbox', { name: 'Translation' });
    const buttons = await screen.findAllByRole('button', { name: 'Use' });
    expect(buttons[0]).toBeDisabled();
    expect(buttons[0]).toHaveAccessibleDescription(/preserve fixed selector values/);
    fireEvent.click(buttons[0]);
    expect(editor).toHaveValue(mf2Target);
    expect(buttons[1]).toBeEnabled();
    fireEvent.click(buttons[1]);
    expect(editor).toHaveValue(safe);
    expect(screen.getByRole('button', { name: 'Save' })).toBeEnabled();
    expect(saveTextUnitMock).not.toHaveBeenCalled();
  });

  it('keeps the origin URL and return snapshot when Back has no originating history entry', async () => {
    const workbenchReturn = {
      searchRequest: { repositoryIds: [7], localeTags: ['pt-PT'], limit: 200 },
      resultSortField: 'tmTextUnitId',
      resultSortDirection: 'desc',
      rowId: '3-pt-PT',
      scrollTop: 1200,
    };
    renderTextUnitDetailPage({
      pathname: '/text-units/3',
      search: '?locale=pt-PT',
      state: { workbenchUrl: '/workbench?ws=origin-session', workbenchReturn },
    });
    fireEvent.click(screen.getByRole('button', { name: 'Back to workbench' }));
    expect(await screen.findByRole('heading', { name: 'Workbench dashboard' })).toBeVisible();
    expect(JSON.parse(screen.getByTestId('workbench-destination').textContent!)).toEqual({
      pathname: '/workbench',
      search: '?ws=origin-session',
      state: { workbenchReturn },
    });
  });

  it('opens a Workbench with the linked filters, sort, and text unit from a new-tab URL', async () => {
    window.sessionStorage.clear();
    const searchRequest: TextUnitsApi.TextUnitSearchRequest = {
      repositoryIds: [7, 8],
      localeTags: ['pt-PT', 'fr'],
      textSearch: {
        operator: 'OR',
        predicates: [
          { field: 'source', searchType: 'contains', value: 'Pay & save + café #1' },
          { field: 'comment', searchType: 'exact', value: 'Checkout' },
        ],
      },
      statusFilter: 'REVIEW_NEEDED',
      glossaryStatusFilter: 'CANDIDATE',
      usedFilter: 'UNUSED',
      doNotTranslateFilter: true,
      tmTextUnitCreatedBefore: '2026-09-01T23:59:00Z',
      tmTextUnitCreatedAfter: '2026-08-01T00:00:00Z',
      tmTextUnitVariantCreatedBefore: '2026-09-02T23:59:00Z',
      tmTextUnitVariantCreatedAfter: '2026-08-02T00:00:00Z',
      limit: 1000,
      offset: 0,
    };
    const hash = buildWorkbenchDetailHash(searchRequest, 'translation', 'desc');
    renderTextUnitDetailPage(`/text-units/3?locale=pt-PT${hash}`);

    const openButton = screen.getByRole('button', { name: 'Open in Workbench' });
    expect(openButton).toHaveTextContent('Open in Workbench');
    fireEvent.click(openButton);

    expect(await screen.findByRole('heading', { name: 'Workbench dashboard' })).toBeVisible();
    expect(JSON.parse(screen.getByTestId('workbench-destination').textContent!)).toEqual({
      pathname: '/workbench',
      search: '',
      state: {
        workbenchReturn: {
          searchRequest,
          resultSortField: 'translation',
          resultSortDirection: 'desc',
          rowId: '3:pt-PT',
          scrollTop: 0,
        },
      },
    });
  });

  it.each(['#workbench=%7Bbroken', '#workbench=%7B%22searchRequest%22%3Anull%7D'])(
    'keeps the standalone fallback for malformed Workbench context %s',
    async (hash) => {
      renderTextUnitDetailPage(`/text-units/3?locale=pt-PT${hash}`);

      expect(screen.queryByRole('button', { name: 'Open in Workbench' })).not.toBeInTheDocument();
      fireEvent.click(screen.getByRole('button', { name: 'Back to workbench' }));

      expect(await screen.findByRole('heading', { name: 'Workbench dashboard' })).toBeVisible();
      expect(JSON.parse(screen.getByTestId('workbench-destination').textContent!)).toEqual({
        pathname: '/workbench',
        search: '',
        state: null,
      });
    },
  );

  it.each([false, true])(
    'prefers the same-tab origin to URL context when originating history is available: %s',
    async (hasOriginHistory) => {
      const historyLength = vi
        .spyOn(window.history, 'length', 'get')
        .mockReturnValue(hasOriginHistory ? 2 : 1);
      const workbenchReturn: WorkbenchReturnState = {
        searchRequest: { repositoryIds: [7], localeTags: ['pt-PT'], limit: 200 },
        resultSortField: 'source',
        resultSortDirection: 'asc',
        rowId: '3:pt-PT',
        scrollTop: 1200,
        rowOffset: -25,
      };
      const workbenchUrl = '/workbench?ws=origin-session';

      try {
        renderTextUnitDetailPage(
          {
            pathname: '/text-units/3',
            search: '?locale=pt-PT',
            hash: buildWorkbenchDetailHash(
              { repositoryIds: [99], localeTags: ['fr'], limit: 10 },
              'translation',
              'desc',
            ),
            state: { from: '/workbench', workbenchUrl, workbenchReturn },
          },
          hasOriginHistory ? workbenchUrl : undefined,
        );

        expect(screen.queryByRole('button', { name: 'Open in Workbench' })).not.toBeInTheDocument();
        fireEvent.click(screen.getByRole('button', { name: 'Back to workbench' }));

        expect(await screen.findByRole('heading', { name: 'Workbench dashboard' })).toBeVisible();
        expect(JSON.parse(screen.getByTestId('workbench-destination').textContent!)).toEqual({
          pathname: '/workbench',
          search: '?ws=origin-session',
          state: hasOriginHistory ? null : { workbenchReturn },
        });
      } finally {
        historyLength.mockRestore();
      }
    },
  );

  it.each(['/text-units/3?locale=pt-PT', '/text-units/3?locale=pt-PT&from=workbench'])(
    'returns to Workbench in the current tab from %s',
    async (path) => {
      const closeSpy = vi.spyOn(window, 'close').mockImplementation(() => undefined);
      renderTextUnitDetailPage(path);

      try {
        fireEvent.click(screen.getByRole('button', { name: 'Back to workbench' }));
        expect(await screen.findByRole('heading', { name: 'Workbench dashboard' })).toBeVisible();
        expect(closeSpy).not.toHaveBeenCalled();
      } finally {
        closeSpy.mockRestore();
      }
    },
  );
});
