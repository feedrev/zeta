export function libraryPath(entries, id) {
  const parts = [];
  for (let entry = entries[id]; entry; entry = entries[entry.parentId]) parts.unshift(entry.name);
  return parts.join(' / ');
}

export function siblingNameExists(library, projectId, parentId, name, exceptId) {
  return Object.values(library).some((entry) => entry.id !== exceptId && entry.projectId === projectId
    && entry.parentId === parentId && entry.name.toLocaleLowerCase() === name.trim().toLocaleLowerCase());
}

export function libraryDescendants(library, id) {
  return [id, ...Object.values(library).filter((entry) => entry.parentId === id)
    .flatMap((entry) => libraryDescendants(library, entry.id))];
}
