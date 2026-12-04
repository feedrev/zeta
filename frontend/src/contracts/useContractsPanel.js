import { useEffect, useRef, useState } from 'react';

const initialPanel = () => ({ view: 'files', selectedId: null, collapsedFolders: {}, tabs: [], activeId: null,
  drafts: {}, query: '', operationId: null, form: null, error: null, message: null });

export default function useContractsPanel(projectId, entries, onSave) {
  const [projects, setProjects] = useState({});
  const layouts = useRef({});
  const state = projects[projectId] ?? initialPanel();
  const update = (change) => setProjects((current) => ({ ...current,
    [projectId]: change(current[projectId] ?? initialPanel()),
  }));
  const isFile = (id) => entries[id]?.type === 'file' && entries[id].projectId === projectId;
  const tabs = state.tabs.filter((tab) => isFile(tab.id));
  const activeId = isFile(state.activeId) ? state.activeId : tabs.at(-1)?.id ?? null;
  const isDirty = (id) => Boolean(state.drafts[id] && state.drafts[id].value !== state.drafts[id].base);

  useEffect(() => {
    setProjects((current) => {
      const panel = current[projectId];
      if (!panel || panel.tabs.every((tab) => entries[tab.id]?.type === 'file')) return current;
      const tabs = panel.tabs.filter((tab) => entries[tab.id]?.type === 'file');
      return { ...current, [projectId]: { ...panel, tabs,
        activeId: entries[panel.activeId]?.type === 'file' ? panel.activeId : tabs.at(-1)?.id ?? null,
        drafts: Object.fromEntries(Object.entries(panel.drafts).filter(([id]) => entries[id]?.type === 'file')),
      } };
    });
  }, [entries, projectId]);

  return {
    ...state, tabs, activeId, isDirty,
    layout: layouts.current[projectId], rememberLayout: (layout) => { layouts.current[projectId] = layout; },
    patch: (patch) => update((current) => ({ ...current, ...patch })),
    valueFor: (id) => isDirty(id) ? state.drafts[id].value : entries[id]?.content ?? '',
    toggleFolder: (id) => update((current) => ({ ...current, selectedId: id,
      collapsedFolders: { ...current.collapsedFolders, [id]: !current.collapsedFolders[id] } })),
    openFile: (id) => update((current) => ({ ...current, selectedId: id, activeId: id, view: 'files',
      tabs: current.tabs.some((tab) => tab.id === id) ? current.tabs
        : [...current.tabs, { id, editorSession: { state: null, callbacks: null } }],
    })),
    changeFile: (id, value) => update((current) => {
      const draft = current.drafts[id];
      const base = draft && draft.value !== draft.base ? draft.base : entries[id].content;
      return { ...current, drafts: { ...current.drafts, [id]: { value, base } } };
    }),
    saveFile: (id, value) => {
      const error = onSave(id, value);
      update((current) => {
        if (error) return { ...current, error };
        const drafts = { ...current.drafts };
        delete drafts[id];
        return { ...current, drafts, error: null, message: 'Файл сохранён в памяти. Демо-операции не анализируются заново.' };
      });
    },
    closeFile: (id) => {
      if (isDirty(id) && !window.confirm(`Закрыть «${entries[id].name}» без сохранения?`)) return;
      update((current) => {
        const index = current.tabs.findIndex((tab) => tab.id === id);
        const tabs = current.tabs.filter((tab) => tab.id !== id && isFile(tab.id));
        const drafts = { ...current.drafts };
        delete drafts[id];
        return { ...current, tabs, drafts, activeId: current.activeId === id
          ? tabs[Math.min(index, tabs.length - 1)]?.id ?? null : current.activeId };
      });
    },
  };
}
