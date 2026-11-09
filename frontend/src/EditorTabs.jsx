import React from 'react';

export default function EditorTabs({ root, paths, active, documents, errorPaths, onSelect, onClose }) {
  const select = (event, index) => {
    const target = event.currentTarget.closest('[role="tablist"]').querySelectorAll('[role="tab"]')[index];
    onSelect(paths[index]);
    target?.focus();
  };
  return (
    <div className="editor-tabs" role="tablist" aria-label={'Открытые файлы ' + root}>
      {!paths.length && <span className="editor-path" title="">Файл не выбран</span>}
      {paths.map((path, index) => {
        const doc = documents[root + '/' + path];
        const dirty = doc && doc.draft !== doc.saved;
        const hasErrors = errorPaths?.has(path) ?? false;
        const fullPath = root + '/' + path;
        return (
          <div className={'editor-tab' + (path === active ? ' is-active' : '') + (hasErrors ? ' has-errors' : '')} key={path} role="presentation">
            <button role="tab" id={'tab-' + root + '-' + encodeURIComponent(path)}
              aria-selected={path === active} aria-invalid={hasErrors || undefined} aria-controls={'document-' + root} tabIndex={path === active ? 0 : -1}
              title={fullPath} onClick={() => onSelect(path)} onKeyDown={(event) => {
                const next = event.key === 'ArrowRight' ? (index + 1) % paths.length
                  : event.key === 'ArrowLeft' ? (index + paths.length - 1) % paths.length
                  : event.key === 'Home' ? 0 : event.key === 'End' ? paths.length - 1 : null;
                if (next !== null) { event.preventDefault(); select(event, next); }
              }}>
              <span className="json-icon" aria-hidden="true">{path.toLowerCase().endsWith('.json') ? '{}' : path.toLowerCase().endsWith('.xml') ? '<>' : '≡'}</span>
              <span className={path === active ? 'editor-path' : 'editor-tab-path'} dir="rtl" title={fullPath}><bdi dir="ltr">{fullPath}</bdi></span>
              <span className={'tab-dirty' + (dirty ? ' is-dirty' : '')} aria-hidden={!dirty}
                role={dirty ? 'img' : undefined} aria-label={dirty ? 'Несохранённые изменения' : undefined} />
            </button>
            <button className="tab-close icon-button" aria-label={'Закрыть ' + fullPath} title="Закрыть вкладку"
              onClick={() => onClose(path)}>×</button>
          </div>
        );
      })}
    </div>
  );
}
