import { useRef, useState } from 'react';
import { createDemoContracts } from './demoContracts.js';
import { contractFormat } from './contractModel.js';
import { libraryDescendants, siblingNameExists } from '../components/libraryModel.js';

export default function useDemoContracts() {
  const [entries, setEntries] = useState(createDemoContracts);
  const sequence = useRef(0);
  const checkName = (projectId, parentId, name, exceptId) => {
    if (!name.trim()) return 'Название не должно быть пустым.';
    if (siblingNameExists(entries, projectId, parentId, name, exceptId)) return 'Такое название уже есть в этой папке.';
    return null;
  };
  return {
    entries,
    createEntry: (projectId, parentId, type, name) => {
      if (parentId !== null && (entries[parentId]?.projectId !== projectId || entries[parentId]?.type !== 'folder')) {
        return { error: 'Папка назначения недоступна.' };
      }
      const error = checkName(projectId, parentId, name);
      if (error) return { error };
      const id = `${projectId}/contracts/new-${++sequence.current}`;
      const format = contractFormat(name.trim());
      const entry = { id, projectId, parentId, type, name: name.trim(), ...(type === 'file'
        ? { format, content: format === 'JSON' ? '{}\n' : format === 'XML' ? '<?xml version="1.0" encoding="UTF-8"?>\n<demo />\n' : '' } : {}) };
      setEntries((current) => ({ ...current, [id]: entry }));
      return { id };
    },
    renameEntry: (id, name) => {
      const entry = entries[id];
      if (!entry) return 'Объект уже удалён.';
      const error = checkName(entry.projectId, entry.parentId, name, id);
      if (error) return error;
      setEntries((current) => ({ ...current, [id]: { ...current[id], name: name.trim(),
        ...(entry.type === 'file' ? { format: contractFormat(name.trim()) } : {}) } }));
      return null;
    },
    deleteEntry: (id) => {
      const removed = new Set(libraryDescendants(entries, id));
      setEntries((current) => Object.fromEntries(Object.entries(current).filter(([key]) => !removed.has(key))));
    },
    saveFile: (id, content) => {
      if (entries[id]?.type !== 'file') return 'Файл уже удалён.';
      setEntries((current) => ({ ...current, [id]: { ...current[id], content } }));
      return null;
    },
  };
}
