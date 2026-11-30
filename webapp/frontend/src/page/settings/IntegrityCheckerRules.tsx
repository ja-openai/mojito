import type { IntegrityCheckerRule } from '../../api/integrity-checker-configurations';

export function IntegrityCheckerRules({ rules }: { rules: IntegrityCheckerRule[] }) {
  return rules.length === 0 ? (
    <p className="settings-hint">No configured checkers.</p>
  ) : (
    <ul className="settings-integrity-rules">
      {rules.map((rule, index) => (
        <li key={`${rule.assetExtension}:${rule.integrityCheckerType}:${index}`}>
          <code>{rule.assetExtension || '(no extension)'}</code> — {rule.integrityCheckerType}
        </li>
      ))}
    </ul>
  );
}
