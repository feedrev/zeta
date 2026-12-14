import { useRef, useState } from 'react';
import { createDemoLibrary } from './demoResponses.js';
import { copyName, libraryDescendants, siblingNameExists } from './responseModel.js';

export default function useDemoLibrary() {
  const [data, setData] = useState(() => ({ library: createDemoLibrary(), clipboard: null }));
  const sequence = useRef(0);
  const nextId = (prefix) => `${prefix}/inserted-${++sequence.current}`;
  const validTargetFolder = (projectId, parentId) => parentId === null
    || data.library[parentId]?.projectId === projectId && data.library[parentId].type === 'folder';
  const checkName = (projectId, parentId, name, exceptId) => {
    if (!name.trim()) return 'Название не должно быть пустым.';
    if (siblingNameExists(data.library, projectId, parentId, name, exceptId)) return 'Такое название уже есть в этой папке.';
    return null;
  };

  return {
    ...data,
    copyResponse: (response) => {
      const { projectId, name, comment, content, format } = response;
      setData((current) => ({ ...current, clipboard: { type: 'response', projectId, name, comment, content, format } }));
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
