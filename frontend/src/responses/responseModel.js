import { libraryPath } from '../components/libraryModel.js';
export { libraryPath, libraryDescendants, siblingNameExists } from '../components/libraryModel.js';

export function responsesForProject(projectId, documents, savedDocuments, library) {
  const scenarioResponses = Object.values(documents)
    .filter((doc) => doc.projectId === projectId && doc.kind === 'response')
    .map((doc) => ({
      ...doc, source: 'scenario', name: doc.stubName, comment: '', content: savedDocuments[doc.id],
      origin: `${doc.scenarioName} / ${doc.stubName}`,
    }));
  const libraryResponses = Object.values(library)
    .filter((entry) => entry.projectId === projectId && entry.type === 'example')
    .map((entry) => ({
      ...entry, source: 'library', label: 'Ответ', stubName: entry.name,
      fileName: `${entry.name}.${entry.format.toLowerCase()}`,
      origin: libraryPath(library, entry.id),
    }));
  return Object.fromEntries([...scenarioResponses, ...libraryResponses].map((item) => [item.id, item]));
}

export function filterResponses(items, source, query) {
  const text = query.trim().toLocaleLowerCase();
  return Object.values(items).filter((item) =>
    (source === 'all' || item.source === source)
    && (!text || [item.name, item.comment, item.content, item.origin].join('\n').toLocaleLowerCase().includes(text)));
}

export function copyName(name, names) {
  const taken = new Set(names.map((value) => value.toLocaleLowerCase()));
  if (!taken.has(name.toLocaleLowerCase())) return name;
  let index = 1;
  let candidate;
  do { candidate = `${name} (копия${index === 1 ? '' : ` ${index}`})`; index += 1; }
  while (taken.has(candidate.toLocaleLowerCase()));
  return candidate;
}
