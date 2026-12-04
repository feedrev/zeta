import { useRef, useState } from 'react';
import { scenariosIn } from './demoScenarios.js';

function initialPanel(project) {
  const scenarioId = scenariosIn(project.tree)[0]?.id ?? null;
  return {
    scenarioId, expandedScenarios: scenarioId ? { [scenarioId]: true } : {},
    tabs: [], activeDocuments: { mapping: null, response: null },
    collapsedEditors: { mapping: false, response: false },
    drafts: {}, collapsedFolders: {},
  };
}

// Only panel-local navigation and drafts; saved texts belong to App.
export default function useScenarioPanel(project, documents, savedDocuments, onSave) {
  const [projects, setProjects] = useState({});
  const editorLayouts = useRef({});
  const state = projects[project.id] ?? initialPanel(project);
  const update = (change) => setProjects((current) => ({
    ...current, [project.id]: change(current[project.id] ?? initialPanel(project)),
  }));
  const isDirty = (id) => Boolean(state.drafts[id] && state.drafts[id].value !== state.drafts[id].base);
  const valueFor = (id) => isDirty(id) ? state.drafts[id].value : savedDocuments[id];

  return {
    ...state, documents, isDirty, valueFor,
    editorLayout: editorLayouts.current[project.id],
    rememberEditorLayout: (layout) => { editorLayouts.current[project.id] = layout; },
    toggleScenario: (scenarioId) => update((current) => ({
      ...current, scenarioId,
      expandedScenarios: { ...current.expandedScenarios, [scenarioId]: !current.expandedScenarios[scenarioId] },
    })),
    revealScenario: (scenarioId) => update((current) => ({
      ...current, scenarioId, expandedScenarios: { ...current.expandedScenarios, [scenarioId]: true },
    })),
    discardDraft: (id) => update((current) => {
      const drafts = { ...current.drafts };
      delete drafts[id];
      return { ...current, drafts };
    }),
    toggleFolder: (id) => update((current) => ({
      ...current, collapsedFolders: { ...current.collapsedFolders, [id]: !current.collapsedFolders[id] },
    })),
    collapseEditor: (kind) => update((current) => {
      const otherKind = kind === 'mapping' ? 'response' : 'mapping';
      if (current.collapsedEditors[otherKind]) return current;
      return { ...current, collapsedEditors: { ...current.collapsedEditors, [kind]: true } };
    }),
    restoreEditor: (kind) => update((current) => ({
      ...current, collapsedEditors: { ...current.collapsedEditors, [kind]: false },
    })),
    openDocument: (id) => update((current) => {
      const doc = documents[id];
      return {
        ...current, scenarioId: doc.scenarioId,
        activeDocuments: { ...current.activeDocuments, [doc.kind]: id },
        collapsedEditors: { ...current.collapsedEditors, [doc.kind]: false },
        tabs: current.tabs.some((tab) => tab.id === id) ? current.tabs
          : [...current.tabs, { id, editorSession: { state: null, callbacks: null } }],
      };
    }),
    changeDocument: (id, value) => update((current) => {
      const draft = current.drafts[id];
      const base = draft && draft.value !== draft.base ? draft.base : savedDocuments[id];
      return { ...current, drafts: { ...current.drafts, [id]: { value, base } } };
    }),
    saveDocument: (id, value) => {
      onSave(id, value);
      update((current) => {
        const drafts = { ...current.drafts };
        delete drafts[id];
        return { ...current, drafts };
      });
    },
    closeDocument: (id) => {
      if (isDirty(id) && !window.confirm(`Закрыть «${documents[id].stubName} · ${documents[id].label}» без сохранения?`)) return;
      update((current) => {
        const kind = documents[id].kind;
        const editorTabs = current.tabs.filter((tab) => documents[tab.id].kind === kind);
        const index = editorTabs.findIndex((tab) => tab.id === id);
        const remaining = editorTabs.filter((tab) => tab.id !== id);
        const wasActive = current.activeDocuments[kind] === id;
        const activeDocumentId = wasActive
          ? remaining[Math.min(index, remaining.length - 1)]?.id ?? null : current.activeDocuments[kind];
        const drafts = { ...current.drafts };
        delete drafts[id];
        return {
          ...current, tabs: current.tabs.filter((tab) => tab.id !== id), drafts,
          activeDocuments: { ...current.activeDocuments, [kind]: activeDocumentId },
          scenarioId: wasActive && activeDocumentId ? documents[activeDocumentId].scenarioId : current.scenarioId,
        };
      });
    },
  };
}
