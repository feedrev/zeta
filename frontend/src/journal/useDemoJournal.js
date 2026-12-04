import { useState } from 'react';
import { createDemoJournal } from './demoJournal.js';
import { historyKey } from './journalModel.js';

export default function useDemoJournal() {
  const [entries, setEntries] = useState(createDemoJournal);
  return {
    entries,
    clearHistory: (scope) => {
      // As in legacy, clearing always targets one historical scenario or noScenario.
      if (!scope || scope === 'all') return;
      setEntries((current) => current.filter((entry) => historyKey(entry) !== scope));
    },
  };
}
