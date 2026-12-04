import { useEffect, useRef, useState } from 'react';
import { journalCandidates } from '../journal/journalModel.js';

const fields = (item) => ({ name: item.name, comment: item.comment ?? '', content: item.content });
const different = (left, right) => ['name', 'comment', 'content'].some((key) => left[key] !== right[key]);
const initialPanel = () => ({ source: 'all', query: '', requestContext: null, selectedId: null, collapsedFolders: {},
  tabs: [], activeId: null, drafts: {}, form: null, error: null, message: null });

export default function useResponsesPanel(projectId, items, onSave) {
  const [projects, setProjects] = useState({});
  const layouts = useRef({});
  const state = projects[projectId] ?? initialPanel();
  const update = (change) => setProjects((current) => ({
    ...current, [projectId]: change(current[projectId] ?? initialPanel()),
  }));
  const isDirty = (id) => Boolean(state.drafts[id] && different(state.drafts[id].value, state.drafts[id].base));
  const tabs = state.tabs.filter((tab) => items[tab.id]);
  const activeId = state.activeId && !items[state.activeId] ? tabs.at(-1)?.id ?? null : state.activeId;

  // A library deletion also removes its tabs in the other panel, never recreating a deleted example.
  useEffect(() => {
    setProjects((current) => {
      const panel = current[projectId];
      if (!panel || panel.tabs.every((tab) => items[tab.id])) return current;
      const tabs = panel.tabs.filter((tab) => items[tab.id]);
      return { ...current, [projectId]: { ...panel, tabs,
        activeId: panel.activeId && !items[panel.activeId] ? tabs.at(-1)?.id ?? null : panel.activeId,
        drafts: Object.fromEntries(Object.entries(panel.drafts).filter(([id]) => items[id])),
      } };
    });
  }, [projectId, items]);

  return {
    ...state, tabs, activeId, items, isDirty,
    layout: layouts.current[projectId], rememberLayout: (layout) => { layouts.current[projectId] = layout; },
    patch: (patch) => update((current) => ({ ...current, ...patch })),
    valueFor: (id) => isDirty(id) ? state.drafts[id].value : fields(items[id]),
    toggleFolder: (id) => update((current) => ({ ...current, selectedId: id,
      collapsedFolders: { ...current.collapsedFolders, [id]: !current.collapsedFolders[id] } })),
    openResponse: (id) => update((current) => ({ ...current, activeId: id, selectedId: id,
      tabs: current.tabs.some((tab) => tab.id === id) ? current.tabs
        : [...current.tabs, { id, editorSession: { state: null, callbacks: null } }],
    })),
    startRequestSearch: (requestContext) => {
      const first = journalCandidates(items, requestContext)[0];
      update((current) => ({ ...current, requestContext, source: 'all', query: '', form: null,
        error: null, message: null, activeId: first?.id ?? null, selectedId: first?.id ?? null,
        tabs: !first || current.tabs.some((tab) => tab.id === first.id) ? current.tabs
          : [...current.tabs, { id: first.id, editorSession: { state: null, callbacks: null } }],
      }));
    },
    resetRequestSearch: () => update((current) => ({ ...current, requestContext: null,
      source: 'all', query: '', form: null, error: null, message: null })),
    changeResponse: (id, patch) => {
      if (items[id]?.source !== 'library') return;
      update((current) => {
        const draft = current.drafts[id];
        const dirty = draft && different(draft.value, draft.base);
        const base = dirty ? draft.base : fields(items[id]);
        return { ...current, drafts: { ...current.drafts, [id]: {
          base, value: { ...(dirty ? draft.value : base), ...patch },
        } } };
      });
    },
    saveResponse: (id, content) => {
      if (items[id]?.source !== 'library') return;
      const value = isDirty(id) ? state.drafts[id].value : fields(items[id]);
      const error = onSave(id, { ...value, ...(content === undefined ? {} : { content }) });
      update((current) => {
        if (error) return { ...current, error };
        const drafts = { ...current.drafts };
        delete drafts[id];
        return { ...current, drafts, error: null, message: 'Пример сохранён в памяти страницы.' };
      });
    },
    closeResponse: (id) => {
      if (isDirty(id) && !window.confirm(`Закрыть «${items[id].name}» без сохранения?`)) return;
      update((current) => {
        const index = current.tabs.findIndex((tab) => tab.id === id);
        const tabs = current.tabs.filter((tab) => tab.id !== id && items[tab.id]);
        const drafts = { ...current.drafts };
        delete drafts[id];
        return { ...current, tabs, drafts, activeId: current.activeId === id
          ? tabs[Math.min(index, tabs.length - 1)]?.id ?? null : current.activeId };
      });
    },
  };
}
