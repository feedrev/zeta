import { useRef, useState } from 'react';
import { activateDemoScenario, createSavedDocuments, demoDocuments, demoProjects, documentId, scenariosIn } from '../scenarios/demoScenarios.js';
import { createDemoLibrary } from '../responses/demoResponses.js';
import { copyName, libraryDescendants, siblingNameExists } from '../responses/responseModel.js';

function initialDemo() {
  const savedDocuments = createSavedDocuments();
  const payments = demoProjects.find((project) => project.id === 'payments');
  return {
    projects: demoProjects, documents: demoDocuments, savedDocuments, library: createDemoLibrary(), clipboard: null,
    activeScenario: activateDemoScenario(payments, 'payment-success', savedDocuments, demoDocuments),
  };
}

function replaceScenario(nodes, scenarioId, change) {
  return nodes.map((node) => node.children ? { ...node, children: replaceScenario(node.children, scenarioId, change) }
    : node.id === scenarioId ? change(node) : node);
}

// Shared saved demo data and a single snapshot clipboard. No panel navigation or drafts.
export default function useDemoWorkspace() {
  const [data, setData] = useState(initialDemo);
  const sequence = useRef(0);
  const nextId = (prefix) => `${prefix}/inserted-${++sequence.current}`;
  const active = data.activeScenario;
  const activeDocumentIds = active ? Object.values(data.documents)
    .filter((doc) => doc.projectId === active.projectId && doc.scenarioId === active.scenarioId).map((doc) => doc.id) : [];
  const activeChanged = Boolean(active && (activeDocumentIds.length !== Object.keys(active.documents).length
    || activeDocumentIds.some((id) => data.savedDocuments[id] !== active.documents[id])));

  const copyResponseSnapshot = (projectId, response) => setData((current) => ({
    ...current, clipboard: { type: 'response', projectId, name: response.name,
      comment: response.comment ?? '', content: response.content, format: response.format },
  }));

  const validTargetFolder = (projectId, parentId) => parentId === null
    || data.library[parentId]?.projectId === projectId && data.library[parentId].type === 'folder';
  const checkName = (projectId, parentId, name, exceptId) => {
    if (!name.trim()) return 'Название не должно быть пустым.';
    if (siblingNameExists(data.library, projectId, parentId, name, exceptId)) return 'Такое название уже есть в этой папке.';
    return null;
  };

  return {
    ...data, activeChanged, copyResponseSnapshot,
    saveDocument: (id, value) => setData((current) => ({
      ...current, savedDocuments: { ...current.savedDocuments, [id]: value },
    })),
    activateScenario: (project, scenarioId) => setData((current) => ({
      ...current, activeScenario: activateDemoScenario(project, scenarioId, current.savedDocuments, current.documents),
    })),
    stopScenario: () => setData((current) => ({ ...current, activeScenario: null })),
    clearClipboard: () => setData((current) => ({ ...current, clipboard: null })),
    copyResponse: (id) => {
      const entry = data.library[id];
      const doc = data.documents[id];
      if (entry ? entry.type !== 'example' : !doc || doc.kind !== 'response') return;
      const response = entry ? { name: entry.name, comment: entry.comment, content: entry.content, format: entry.format }
        : { name: doc.stubName, comment: '', content: data.savedDocuments[id], format: doc.format };
      copyResponseSnapshot((entry ?? doc).projectId, response);
    },
    copyStub: (projectId, scenarioId, stubId) => {
      const project = data.projects.find((item) => item.id === projectId);
      const stub = scenariosIn(project.tree).find((scenario) => scenario.id === scenarioId).stubs.find((item) => item.id === stubId);
      const mappingId = documentId(projectId, scenarioId, stubId, 'mapping');
      const responseId = documentId(projectId, scenarioId, stubId, 'response');
      setData((current) => ({ ...current, clipboard: {
        type: 'stub', projectId, name: stub.name, method: stub.method, url: stub.url, protocol: stub.protocol,
        mapping: data.savedDocuments[mappingId],
        response: { content: data.savedDocuments[responseId], format: data.documents[responseId].format },
      } }));
    },
    replaceResponse: (id) => {
      const clipboard = data.clipboard;
      const doc = data.documents[id];
      if (doc?.kind !== 'response' || clipboard?.type !== 'response' || clipboard.projectId !== doc.projectId) return 'В буфере нет совместимого ответа.';
      setData((current) => ({
        ...current, savedDocuments: { ...current.savedDocuments, [id]: clipboard.content },
        documents: { ...current.documents, [id]: { ...doc, format: clipboard.format } },
      }));
      return null;
    },
    pasteStub: (projectId, scenarioId) => {
      const clipboard = data.clipboard;
      if (clipboard?.type !== 'stub' || clipboard.projectId !== projectId) return { error: 'В буфере нет совместимой заглушки.' };
      let mapping;
      try {
        mapping = JSON.parse(clipboard.mapping);
        if (!mapping || Array.isArray(mapping) || typeof mapping !== 'object' || !mapping.response
            || Array.isArray(mapping.response) || typeof mapping.response !== 'object') throw new Error();
      } catch {
        return { error: 'Не удалось скопировать сохранённый mapping: для демо-вставки нужен JSON с объектом response.' };
      }
      if (typeof mapping.response.bodyFileName !== 'string'
          || ['body', 'jsonBody', 'base64Body'].some((key) => key in mapping.response)) {
        return { error: 'Демо-вставка поддерживает только mapping с отдельным bodyFileName, без inline body.' };
      }
      const project = data.projects.find((item) => item.id === projectId);
      const scenario = scenariosIn(project.tree).find((item) => item.id === scenarioId);
      const stubId = nextId('stub').replace('/', '-');
      const name = copyName(clipboard.name, scenario.stubs.map((item) => item.name));
      const responseFile = `${stubId}.${clipboard.response.format.toLowerCase()}`;
      // The demo model only supports a separate response file. Never share the source filename or UUID.
      delete mapping.id;
      mapping.response = { ...mapping.response, bodyFileName: responseFile };
      const stub = { id: stubId, name, method: clipboard.method, url: clipboard.url,
        protocol: clipboard.protocol, responseFile, format: clipboard.response.format };
      const documents = {};
      const savedDocuments = {};
      for (const kind of ['mapping', 'response']) {
        const id = documentId(projectId, scenarioId, stubId, kind);
        documents[id] = { id, projectId, scenarioId, scenarioName: scenario.name, stubId, stubName: name, kind,
          label: kind === 'mapping' ? 'Mapping' : 'Ответ', format: kind === 'mapping' ? 'JSON' : stub.format,
          fileName: kind === 'mapping' ? `${stubId}.mapping.json` : responseFile };
        savedDocuments[id] = kind === 'mapping' ? JSON.stringify(mapping, null, 2) + '\n' : clipboard.response.content;
      }
      setData((current) => ({
        ...current, projects: current.projects.map((item) => item.id !== projectId ? item : {
          ...item, tree: replaceScenario(item.tree, scenarioId, (source) => ({ ...source, stubs: [...source.stubs, stub] })),
        }),
        documents: { ...current.documents, ...documents }, savedDocuments: { ...current.savedDocuments, ...savedDocuments },
      }));
      return { id: documentId(projectId, scenarioId, stubId, 'mapping'), name };
    },
    createLibraryEntry: (projectId, parentId, type, name, format = 'JSON') => {
      if (!validTargetFolder(projectId, parentId)) return { error: 'Выберите папку библиотеки или её корень.' };
      const error = checkName(projectId, parentId, name);
      if (error) return { error };
      const id = nextId(`${projectId}/library`);
      const entry = { id, projectId, parentId, type, name: name.trim(), ...(type === 'example'
        ? { comment: '', format, content: format === 'XML' ? '<response />\n' : '{}\n' } : {}) };
      setData((current) => ({ ...current, library: { ...current.library, [id]: entry } }));
      return { id };
    },
    saveLibraryEntry: (id, values) => {
      const entry = data.library[id];
      if (!entry) return 'Пример уже удалён.';
      const error = checkName(entry.projectId, entry.parentId, values.name, id);
      if (error) return error;
      setData((current) => ({ ...current, library: { ...current.library,
        [id]: { ...current.library[id], ...values, name: values.name.trim() },
      } }));
      return null;
    },
    renameLibraryEntry: (id, name) => {
      const entry = data.library[id];
      if (!entry) return 'Объект уже удалён.';
      const error = checkName(entry.projectId, entry.parentId, name, id);
      if (error) return error;
      setData((current) => ({ ...current, library: { ...current.library, [id]: { ...current.library[id], name: name.trim() } } }));
      return null;
    },
    deleteLibraryEntry: (id) => {
      const removed = new Set(libraryDescendants(data.library, id));
      setData((current) => ({ ...current, library: Object.fromEntries(Object.entries(current.library).filter(([key]) => !removed.has(key))) }));
    },
    pasteLibraryResponse: (projectId, parentId) => {
      const clipboard = data.clipboard;
      if (clipboard?.type !== 'response' || clipboard.projectId !== projectId) return { error: 'В буфере нет совместимого ответа.' };
      if (!validTargetFolder(projectId, parentId)) return { error: 'Выберите папку библиотеки или её корень.' };
      const name = copyName(clipboard.name, Object.values(data.library)
        .filter((entry) => entry.projectId === projectId && entry.parentId === parentId).map((entry) => entry.name));
      const id = nextId(`${projectId}/library`);
      const entry = { id, projectId, parentId, type: 'example', name, comment: clipboard.comment,
        format: clipboard.format, content: clipboard.content };
      setData((current) => ({ ...current, library: { ...current.library, [id]: entry } }));
      return { id, name };
    },
  };
}
