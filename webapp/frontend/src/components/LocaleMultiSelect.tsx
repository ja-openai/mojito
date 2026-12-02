import { hasSameSet } from '../utils/arraySelection';
import type { MultiSelectCustomAction, MultiSelectOption } from './MultiSelectChip';
import { MultiSelectChip } from './MultiSelectChip';

export type LocaleOption = {
  tag: string;
  label: string;
};

type Props = {
  sourceOnly?: boolean;
  onSelectSource?: () => void;
  label?: string;
  options: LocaleOption[];
  selectedTags: string[];
  onChange: (next: string[]) => void;
  selectionMode?: 'multiple' | 'single';
  className?: string;
  disabled?: boolean;
  align?: 'left' | 'right';
  buttonAriaLabel?: string;
  myLocaleTags?: string[];
  myLocalesLabel?: string;
  myLocalesAriaLabel?: string;
  customActions?: MultiSelectCustomAction[];
  showSelectionPresets?: boolean;
  showAllSelectedSummary?: boolean;
};

export function LocaleMultiSelect({
  sourceOnly = false,
  onSelectSource,
  label = 'Locales',
  options,
  selectedTags,
  onChange,
  selectionMode = 'multiple',
  className,
  disabled = false,
  align = 'left',
  buttonAriaLabel,
  myLocaleTags,
  myLocalesLabel = 'My locales',
  myLocalesAriaLabel = 'Select your locales',
  customActions,
  showSelectionPresets = false,
  showAllSelectedSummary = true,
}: Props) {
  const multiOptions: Array<MultiSelectOption<string>> = options.map((option) => ({
    value: option.tag,
    label: option.label,
    secondaryLabel: option.tag,
    searchText: `${option.label} ${option.tag}`,
  }));
  const allLocaleTags = options.map((option) => option.tag);

  const availableLocaleSet = new Set(options.map((option) => option.tag.toLowerCase()));
  const myLocaleSelections =
    myLocaleTags?.filter((tag) => availableLocaleSet.has(tag.toLowerCase())) ?? [];
  const isAllLocaleSelectionActive =
    allLocaleTags.length > 0 && hasSameSet(selectedTags, allLocaleTags, (tag) => tag.toLowerCase());
  const isMyLocaleSelectionActive =
    !isAllLocaleSelectionActive &&
    myLocaleSelections.length > 0 &&
    hasSameSet(selectedTags, myLocaleSelections, (tag) => tag.toLowerCase());

  const localeCustomActions: MultiSelectCustomAction[] =
    myLocaleSelections.length > 0 && !showSelectionPresets
      ? [
          {
            label: myLocalesLabel,
            onClick: () => onChange(myLocaleSelections),
            disabled: isMyLocaleSelectionActive,
            ariaLabel: myLocalesAriaLabel,
          },
        ]
      : [];

  const mergedCustomActions = [...localeCustomActions, ...(customActions ?? [])];
  const quickActions: MultiSelectCustomAction[] | undefined = showSelectionPresets
    ? [
        {
          label: 'All',
          onClick: () => onChange(allLocaleTags),
          disabled: allLocaleTags.length === 0,
          active: !sourceOnly && isAllLocaleSelectionActive,
          ariaLabel: 'Select all locales',
        },
        ...(myLocaleSelections.length > 0
          ? [
              {
                label: myLocalesLabel,
                onClick: () => onChange(myLocaleSelections),
                active: !sourceOnly && isMyLocaleSelectionActive,
                ariaLabel: myLocalesAriaLabel,
              },
            ]
          : []),
        {
          label: 'None',
          onClick: () => onChange([]),
          active: !sourceOnly && selectedTags.length === 0,
          ariaLabel: 'Clear locale selection',
        },
        ...(onSelectSource
          ? [
              {
                label: 'Source',
                ariaLabel: 'Show sources only',
                onClick: onSelectSource,
                active: sourceOnly,
                closeOnClick: true,
              },
            ]
          : []),
      ]
    : undefined;

  return (
    <MultiSelectChip
      label={label}
      options={multiOptions}
      selectedValues={sourceOnly ? [] : selectedTags}
      onChange={onChange}
      selectionMode={selectionMode}
      placeholder={label}
      emptyOptionsLabel={label}
      className={className}
      align={align}
      disabled={disabled}
      buttonAriaLabel={buttonAriaLabel ?? label}
      customActions={mergedCustomActions.length > 0 ? mergedCustomActions : undefined}
      quickActions={quickActions}
      summaryIsPlaceholder={sourceOnly ? false : undefined}
      summaryFormatter={({ options: opts, selectedValues }) => {
        if (sourceOnly) return 'Source';
        if (!opts.length) {
          return label ?? 'Locales';
        }
        if (!selectedValues.length) {
          if (selectionMode === 'single') return label;
          if (showSelectionPresets) {
            return 'No locales';
          }
          return label ?? 'Locales';
        }
        if (selectionMode === 'single') {
          return opts.find((option) => option.value === selectedValues[0])?.label ?? label;
        }
        if (isMyLocaleSelectionActive) {
          return myLocalesLabel;
        }
        if (showAllSelectedSummary && selectedValues.length === opts.length) {
          return 'All locales';
        }
        if (selectedValues.length <= 2) {
          const selectedSet = new Set(selectedValues);
          return opts
            .filter((option) => selectedSet.has(option.value))
            .map((option) => option.label)
            .join(', ');
        }
        return `${selectedValues.length} locales`;
      }}
    />
  );
}
