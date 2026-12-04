import { useRef, useState } from 'react';
import { filterJournal } from './journalModel.js';

// Runtime navigation is per pane, independent of the selected Catalog project.
export default function useJournalPanel(entries) {
  const [state, setState] = useState({ scope: { key: 'all', label: 'Все истории Runtime' }, filter: 'all',
    selectedId: null, tab: 'request', bodyOnly: false, offset: 0, message: null });
  const layout = useRef(undefined);
  const patch = (values) => setState((current) => ({ ...current, ...values }));
  const rows = filterJournal(entries, state.scope.key, state.filter);
  const selected = rows.find((entry) => entry.id === state.selectedId) ?? null;
  const offset = Math.min(state.offset, Math.max(0, Math.floor((rows.length - 1) / 25) * 25));
  return {
    ...state, offset, selected, rows, patch,
    layout: layout.current, rememberLayout: (value) => { layout.current = value; },
    chooseScope: (scope) => patch({ scope, offset: 0, selectedId: null, message: null }),
    chooseFilter: (filter) => patch({ filter, offset: 0, selectedId: null, message: null }),
  };
}
