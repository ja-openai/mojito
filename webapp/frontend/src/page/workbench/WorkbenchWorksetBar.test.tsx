import { render, screen, within } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';

import type { WorkbenchCollection } from './workbench-types';
import { WorkbenchWorksetBar } from './WorkbenchWorksetBar';

const noop = vi.fn();

function renderWorksetBar({
  sourceOnly = false,
  onChangeSourceOnly = noop,
  hasSearched = true,
  canManageTranslations,
  isAdmin = canManageTranslations,
  onPrepareSourceChanges = noop,
  hasMoreResults = false,
  bulkActionRowCount = 2,
  onChangeMarksMode = noop,
  onChangeShowProtectedTokens = noop,
  onChangeShowDateMetadata = noop,
  showDateMetadata = false,
  showSavedBy = false,
  onChangeShowSavedBy = noop,
  showEditorDisplayOptions = true,
}: {
  sourceOnly?: boolean;
  onChangeSourceOnly?: (sourceOnly: boolean) => void;
  hasSearched?: boolean;
  canManageTranslations: boolean;
  isAdmin?: boolean;
  onPrepareSourceChanges?: () => void;
  hasMoreResults?: boolean;
  bulkActionRowCount?: number;
  onChangeMarksMode?: (mode: 'auto' | 'all' | 'off') => void;
  onChangeShowProtectedTokens?: (show: boolean) => void;
  onChangeShowDateMetadata?: (show: boolean) => void;
  showDateMetadata?: boolean;
  showSavedBy?: boolean;
  onChangeShowSavedBy?: (show: boolean) => void;
  showEditorDisplayOptions?: boolean;
}) {
  const collections: WorkbenchCollection[] = [];

  return render(
    <WorkbenchWorksetBar
      sourceOnly={sourceOnly}
      onChangeSourceOnly={onChangeSourceOnly}
      disabled={false}
      isAdmin={isAdmin}
      canManageTranslations={canManageTranslations}
      isSearchLoading={false}
      hasSearched={hasSearched}
      rowCount={3}
      hasMoreResults={hasMoreResults}
      worksetSize={100}
      onChangeWorksetSize={noop}
      resultSortField="source"
      onChangeResultSortField={noop}
      resultSortDirection="default"
      onChangeResultSortDirection={noop}
      editedCount={0}
      onRefreshWorkset={noop}
      onResetWorkbench={noop}
      bulkActionRowCount={bulkActionRowCount}
      isApplyingBulkAction={false}
      onRequestDeleteAll={noop}
      onRequestBulkStatusChange={noop}
      showEditorDisplayOptions={showEditorDisplayOptions}
      marksMode="auto"
      onChangeMarksMode={onChangeMarksMode}
      showProtectedTokens
      onChangeShowProtectedTokens={onChangeShowProtectedTokens}
      showDateMetadata={showDateMetadata}
      onChangeShowDateMetadata={onChangeShowDateMetadata}
      showSavedBy={showSavedBy}
      onChangeShowSavedBy={onChangeShowSavedBy}
      onOpenExportModal={noop}
      onOpenImportModal={noop}
      onPrepareSourceChanges={onPrepareSourceChanges}
      onOpenShareModal={noop}
      collections={collections}
      activeCollectionId={null}
      activeCollectionName={null}
      activeCollectionCount={0}
      onCreateCollection={() => null}
      onSelectCollection={noop}
      onRenameCollection={noop}
      onDeleteCollection={noop}
      onClearCollection={noop}
      onDeleteAllCollections={noop}
      onAddAllToCollection={noop}
      onOpenCollectionSearch={noop}
      onShareCollection={() => true}
      onCreateReviewProject={noop}
      onOpenAiTranslate={noop}
    />,
  );
}

describe('WorkbenchWorksetBar permissions', () => {
  it('offers source changes to administrators, including when more search pages exist', async () => {
    const onPrepareSourceChanges = vi.fn();
    renderWorksetBar({ canManageTranslations: true, onPrepareSourceChanges, hasMoreResults: true });
    const user = userEvent.setup();
    expect(
      screen.queryByRole('button', { name: 'Prepare source changes' }),
    ).not.toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: /Bulk: 2/ }));
    expect(screen.getByText('All matching sources')).toBeInTheDocument();
    await user.click(screen.getByRole('button', { name: 'Prepare source changes' }));
    expect(onPrepareSourceChanges).toHaveBeenCalledOnce();
  });

  it('allows source changes from Bulk with no loaded translations', async () => {
    const user = userEvent.setup();
    const onPrepareSourceChanges = vi.fn();
    renderWorksetBar({
      canManageTranslations: true,
      bulkActionRowCount: 0,
      onPrepareSourceChanges,
    });
    await user.click(screen.getByRole('button', { name: /Bulk: 0/ }));
    expect(screen.getByRole('button', { name: 'Change status' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Delete loaded translations' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Prepare source changes' }));
    expect(onPrepareSourceChanges).toHaveBeenCalledOnce();
  });

  it('does not offer source changes to project managers', async () => {
    renderWorksetBar({ canManageTranslations: true, isAdmin: false });
    await userEvent.setup().click(screen.getByRole('button', { name: /Bulk: 2/ }));
    expect(
      screen.queryByRole('button', { name: 'Prepare source changes' }),
    ).not.toBeInTheDocument();
  });

  it('hides export, share, and delete actions from translators', async () => {
    const user = userEvent.setup();
    renderWorksetBar({ canManageTranslations: false });

    expect(screen.queryByRole('button', { name: 'Export' })).not.toBeInTheDocument();
    expect(screen.queryByRole('button', { name: 'Share' })).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Bulk: 2/ }));

    expect(screen.getByRole('button', { name: 'Change status' })).toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: 'Prepare source changes' }),
    ).not.toBeInTheDocument();
    expect(
      screen.queryByRole('button', { name: 'Delete loaded translations' }),
    ).not.toBeInTheDocument();
  });

  it('shows export, share, and delete actions to PMs and admins', async () => {
    const user = userEvent.setup();
    renderWorksetBar({ canManageTranslations: true });

    expect(screen.getByRole('button', { name: 'Export' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Share' })).toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: /Bulk: 2/ }));

    expect(screen.getByRole('button', { name: 'Delete loaded translations' })).toBeInTheDocument();
  });

  it.each([false, true])(
    'switches views from Display before a search (source mode: %s)',
    async (sourceOnly) => {
      const onChangeSourceOnly = vi.fn();
      renderWorksetBar({
        canManageTranslations: false,
        hasSearched: false,
        sourceOnly,
        onChangeSourceOnly,
        showEditorDisplayOptions: false,
      });
      const user = userEvent.setup();
      expect(screen.queryByRole('button', { name: 'Sources' })).not.toBeInTheDocument();
      await user.click(screen.getByRole('button', { name: 'Display options' }));
      const menu = within(screen.getByRole('menu'));
      expect(menu.getByText('View')).toBeInTheDocument();
      await user.click(menu.getByRole('button', { name: sourceOnly ? 'Translations' : 'Sources' }));
      expect(onChangeSourceOnly).toHaveBeenCalledWith(!sourceOnly);
      expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    },
  );

  it('changes workbench display marks from the subbar', async () => {
    const user = userEvent.setup();
    const handleChangeMarksMode = vi.fn();
    renderWorksetBar({
      canManageTranslations: true,
      onChangeMarksMode: handleChangeMarksMode,
    });

    await user.click(screen.getByRole('button', { name: 'Display options' }));
    expect(screen.getByText('Hidden characters')).toBeInTheDocument();
    await user.click(within(screen.getByRole('menu')).getByRole('button', { name: /All/ }));

    expect(handleChangeMarksMode).toHaveBeenCalledWith('all');
  });

  it('offers created and translated date sorting for loaded results', async () => {
    const user = userEvent.setup();
    renderWorksetBar({ canManageTranslations: true });

    await user.click(screen.getByRole('button', { name: 'Sort loaded results' }));

    expect(screen.getByRole('button', { name: /Created date/ })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /Translated date/ })).toBeInTheDocument();
  });

  it('changes workbench display placeholder highlighting from the subbar', async () => {
    const user = userEvent.setup();
    const handleChangeShowProtectedTokens = vi.fn();
    renderWorksetBar({
      canManageTranslations: true,
      onChangeShowProtectedTokens: handleChangeShowProtectedTokens,
    });

    expect(screen.getByText('Display')).toBeInTheDocument();
    expect(screen.queryByText(/Tokens on/)).not.toBeInTheDocument();

    await user.click(screen.getByRole('button', { name: 'Display options' }));
    expect(screen.getByText('Placeholder highlights')).toBeInTheDocument();
    await user.click(
      within(screen.getByRole('menu')).getByRole('button', {
        name: /Render placeholder text without highlights/,
      }),
    );

    expect(handleChangeShowProtectedTokens).toHaveBeenCalledWith(false);
  });

  it('changes workbench display date metadata from the subbar', async () => {
    const user = userEvent.setup();
    const handleChangeShowDateMetadata = vi.fn();
    renderWorksetBar({
      canManageTranslations: true,
      onChangeShowDateMetadata: handleChangeShowDateMetadata,
    });

    await user.click(screen.getByRole('button', { name: 'Display options' }));
    expect(screen.getByText('Dates')).toBeInTheDocument();
    await user.click(
      within(screen.getByRole('menu')).getByRole('button', {
        name: /Show created and translated dates/,
      }),
    );

    expect(handleChangeShowDateMetadata).toHaveBeenCalledWith(true);
  });

  it.each([false, true])(
    'toggles saver display for translators with the assisted editor off (shown: %s)',
    async (showSavedBy) => {
      const user = userEvent.setup();
      const handleChangeShowSavedBy = vi.fn();
      renderWorksetBar({
        canManageTranslations: false,
        showEditorDisplayOptions: false,
        showSavedBy,
        onChangeShowSavedBy: handleChangeShowSavedBy,
      });

      await user.click(screen.getByRole('button', { name: 'Display options' }));

      expect(screen.getByText('Saved by')).toBeInTheDocument();
      expect(screen.getByText('Dates')).toBeInTheDocument();
      await user.click(
        within(screen.getByRole('menu')).getByRole('button', {
          name: showSavedBy ? /Hide who saved the translation/ : /Show who saved the translation/,
        }),
      );

      expect(handleChangeShowSavedBy).toHaveBeenCalledWith(!showSavedBy);
      expect(screen.queryByRole('menu')).not.toBeInTheDocument();
    },
  );

  it('keeps date display available when the assisted editor is off', async () => {
    const user = userEvent.setup();
    const handleChangeShowDateMetadata = vi.fn();
    renderWorksetBar({
      canManageTranslations: false,
      onChangeShowDateMetadata: handleChangeShowDateMetadata,
      showEditorDisplayOptions: false,
    });

    await user.click(screen.getByRole('button', { name: 'Display options' }));

    expect(screen.getByText('Dates')).toBeInTheDocument();
    expect(screen.queryByText('Hidden characters')).not.toBeInTheDocument();
    expect(screen.queryByText('Placeholder highlights')).not.toBeInTheDocument();
    await user.click(
      within(screen.getByRole('menu')).getByRole('button', {
        name: /Show created and translated dates/,
      }),
    );

    expect(handleChangeShowDateMetadata).toHaveBeenCalledWith(true);
  });
});
