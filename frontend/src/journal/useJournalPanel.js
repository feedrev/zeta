import { useEffect, useRef, useState } from 'react';
import { readJournal, readJournalDetail } from '../api/journal.js';

export default function useJournalPanel(visible) {
  const [state, setState] = useState({
    filter: 'all', offset: 0, selectedId: null, tab: 'request', bodyOnly: false,
    refresh: 0, retry: 0, message: null, listing: null, detail: null,
  });
  const layout = useRef(undefined);
  const { filter, offset, selectedId, refresh, retry } = state;
  const patch = values => setState(current => ({ ...current, ...values }));

  useEffect(() => {
    if (!visible) return;
    const controller = new AbortController();
    const { signal } = controller;
    function finish(values) {
      if (signal.aborted) return;
      setState(current => current.refresh === refresh && current.offset === offset
        ? { ...current, ...values } : current);
    }
    readJournal(filter, offset, signal).then(page => {
      if (offset > 0 && offset >= page.total) {
        const last = Math.max(0, Math.ceil(page.total / page.limit) - 1);
        finish({ offset: last * page.limit, selectedId: null, detail: null });
        return;
      }
      finish({ listing: { page } });
    }, error => finish({ listing: { error: error.message } }));
    return () => controller.abort();
  }, [visible, filter, offset, refresh]);

  useEffect(() => {
    if (!visible || !selectedId) return;
    const controller = new AbortController();
    const { signal } = controller;
    function finish(values) {
      if (signal.aborted) return;
      setState(current => current.selectedId === selectedId && current.refresh === refresh && current.retry === retry
        ? { ...current, ...values } : current);
    }
    readJournalDetail(selectedId, signal).then(data => finish({ detail: { data } }), error => {
      if (error.status === 404) {
        finish({
          listing: null, detail: null, selectedId: null, refresh: refresh + 1,
          message: 'Запрос больше недоступен. Запись могла быть вытеснена или журнал был очищен.',
        });
      } else {
        finish({ detail: { error: error.message } });
      }
    });
    return () => controller.abort();
  }, [visible, selectedId, refresh, retry]);

  useEffect(() => {
    if (!visible) setState(current => ({ ...current, listing: null, detail: null }));
  }, [visible]);

  function reload(changes = {}) {
    setState(current => ({
      ...current, listing: null, detail: null, refresh: current.refresh + 1, message: null, ...changes,
    }));
  }

  return {
    ...state, patch,
    layout: layout.current, rememberLayout: value => { layout.current = value; },
    chooseFilter: filter => reload({ filter, offset: 0, selectedId: null }),
    goTo: offset => reload({ offset, selectedId: null }),
    refreshList: () => reload(),
    reset: () => reload({ offset: 0, selectedId: null }),
    select: id => patch({ detail: null, selectedId: id, message: null, retry: retry + 1 }),
  };
}
