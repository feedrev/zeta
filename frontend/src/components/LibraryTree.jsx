import React from 'react';
import Icon from '../Icons.jsx';

export default function LibraryTree({ idPrefix, projectId, entries: library, panel, onOpenFile, label, rootLabel }) {
  const children = (parentId) => Object.values(library)
    .filter((entry) => entry.projectId === projectId && entry.parentId === parentId)
    .sort((left, right) => Number(right.type === 'folder') - Number(left.type === 'folder') || left.name.localeCompare(right.name));
  const render = (parentId) => children(parentId).map((entry) => {
    const folder = entry.type === 'folder';
    const expanded = folder && !panel.collapsedFolders[entry.id];
    const childrenId = `${idPrefix}-${encodeURIComponent(entry.id)}`;
    return (
      <li key={entry.id}>
        <button type="button" className={`scenario-tree-row${panel.selectedId === entry.id ? ' is-selected' : ''}`}
          title={entry.name} aria-expanded={folder ? expanded : undefined} aria-controls={folder ? childrenId : undefined}
          onClick={() => folder ? panel.toggleFolder(entry.id) : onOpenFile(entry.id)}>
          {folder && <span className={`tree-chevron${expanded ? ' is-open' : ''}`}><Icon name="chevron" /></span>}
          <Icon name={folder ? 'folder' : 'file'} /><span className="tree-label">{entry.name}</span>
          {!folder && <span className="stub-count">{entry.format}</span>}
          {panel.isDirty(entry.id) && <span className="dirty-dot" aria-label="Несохранённые изменения">●</span>}
        </button>
        {folder && <ul id={childrenId} hidden={!expanded}>{render(entry.id)}</ul>}
      </li>
    );
  });
  return (
    <nav className="scenario-tree response-library" aria-label={label}>
      <button type="button" className={`scenario-tree-row${panel.selectedId === null ? ' is-selected' : ''}`}
        onClick={() => panel.patch({ selectedId: null })}><Icon name="folder" /><span>{rootLabel}</span></button>
      <ul>{render(null)}</ul>
      {!children(null).length && <p className="response-empty">Библиотека пуста.</p>}
    </nav>
  );
}
