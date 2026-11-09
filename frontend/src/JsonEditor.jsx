import React, { useLayoutEffect, useRef, useState } from 'react';
import { basicSetup } from 'codemirror';
import Icon from './Icons.jsx';
import EditorTabs from './EditorTabs.jsx';
import { Compartment, EditorState, Text } from '@codemirror/state';
import { EditorView, keymap } from '@codemirror/view';
import { undo, redo, undoDepth, redoDepth } from '@codemirror/commands';
import { json } from '@codemirror/lang-json';
import { xml } from '@codemirror/lang-xml';
import { editorHighlighting } from './editorHighlighting.js';
import { forEachDiagnostic, lintGutter, setDiagnosticsEffect } from '@codemirror/lint';
import { syntaxValidation } from './editorValidation.js';
import { structureGuides } from './structureGuides.js';

const fileFormat = (path) => path?.toLowerCase().endsWith('.json') ? 'JSON' : path?.toLowerCase().endsWith('.xml') ? 'XML' : 'TEXT';

const theme = EditorView.theme({
  '&': { height: '100%', fontSize: '12px' },
  '.cm-scroller': { overflow: 'auto', fontFamily: 'Consolas, "Liberation Mono", monospace' },
  '.cm-content': { padding: '8px 0' },
  '.cm-line': { padding: '0 12px' },
  '&.cm-focused': { outline: 'none' },
});

export default function JsonEditor({ path, root, tabs, documents, onSelectTab, onCloseTab, tabError, documentId, validDocumentIds, value, dirty, onChange, onSave, readOnly = false, ready = true, unavailableMessage = null, loading = false, error = null, onReload, saving = false, saveError = null, lineSeparator = '\n', mixedLineEndings = false, hasBom = false, busy = false }) {
  const host = useRef(null);
  const viewRef = useRef(null);
  const states = useRef(new Map());
  const access = useRef(new Compartment());
  const presentation = useRef(new Compartment());
  const blocked = readOnly || loading || busy;
  const callbacks = useRef({ onChange, onSave, value, blocked });
  const [history, setHistory] = useState({ undo: false, redo: false });
  const [errorDocuments, setErrorDocuments] = useState(new Map());
  const fullPath = path ? root + '/' + path : '';
  const stateKey = documentId ?? fullPath;
  const serialize = (state) => (hasBom ? '\ufeff' : '') + state.sliceDoc();
  const format = fileFormat(path);
  const errorPaths = new Set(tabs.filter((tab) => errorDocuments.get(documents[root + '/' + tab]?.id) === fileFormat(tab)));
  useLayoutEffect(() => { callbacks.current = { onChange, onSave, value, blocked, format }; });

  useLayoutEffect(() => {
    for (const id of states.current.keys()) {
      if (!validDocumentIds.has(id)) states.current.delete(id);
    }
    setErrorDocuments((previous) => [...previous.keys()].every((id) => validDocumentIds.has(id)) ? previous
      : new Map([...previous].filter(([id]) => validDocumentIds.has(id))));
  }, [validDocumentIds]);

  useLayoutEffect(() => {
    if (!fullPath || !ready) return;
    const updateHistory = (state) => {
      const available = { undo: undoDepth(state) > 0, redo: redoDepth(state) > 0 };
      setHistory((previous) => previous.undo === available.undo && previous.redo === available.redo
        ? previous : available);
    };
    const updateErrors = (state) => {
      const format = callbacks.current.format;
      let hasErrors = false;
      forEachDiagnostic(state, (diagnostic) => { if (diagnostic.severity === 'error') hasErrors = true; });
      setErrorDocuments((previous) => {
        if (hasErrors ? previous.get(stateKey) === format : !previous.has(stateKey)) return previous;
        const next = new Map(previous);
        if (hasErrors) next.set(stateKey, format);
        else next.delete(stateKey);
        return next;
      });
    };
    const state = states.current.get(stateKey)?.state ?? EditorState.create({
      doc: Text.of((hasBom ? callbacks.current.value.slice(1) : callbacks.current.value).split(/\r\n|\r|\n/)),
      extensions: [
        keymap.of([{ key: 'Mod-s', run: (view) => { if (!callbacks.current.blocked) callbacks.current.onSave?.(serialize(view.state)); return true; } }]),
        basicSetup, lintGutter(),
        // Drop stale diagnostics until the existing linter checks the changed document.
        EditorState.transactionExtender.of((transaction) => transaction.docChanged
          ? { effects: setDiagnosticsEffect.of([]) } : null),
        EditorState.lineSeparator.of(lineSeparator),
        access.current.of([EditorState.readOnly.of(blocked), EditorView.editable.of(!blocked)]),
        EditorState.transactionFilter.of((transaction) => callbacks.current.blocked && transaction.docChanged ? [] : transaction),
        theme, editorHighlighting,
        presentation.current.of([format === 'JSON' ? json() : format === 'XML' ? xml() : [], syntaxValidation(format), structureGuides(format),
          EditorView.contentAttributes.of({ 'aria-label': format + ' ' + fullPath, ...(readOnly ? { 'aria-readonly': 'true', tabindex: '0' } : {}) })]),
        EditorView.updateListener.of((update) => {
          if (update.docChanged && !readOnly) callbacks.current.onChange(serialize(update.state));
          updateHistory(update.state);
          if (update.docChanged || update.transactions.some((transaction) =>
            transaction.effects.some((effect) => effect.is(setDiagnosticsEffect)))) updateErrors(update.state);
        }),
      ],
    });
    const view = new EditorView({ parent: host.current, state });
    viewRef.current = view;
    updateHistory(state);
    updateErrors(state);
    // CodeMirror observes its own layout; also explicitly measure after a parent resize.
    const observer = new ResizeObserver(() => view.requestMeasure());
    observer.observe(host.current);
    return () => {
      // Keep the actual immutable state, including native history and selection.
      states.current.set(stateKey, { state: view.state, format });
      observer.disconnect();
      viewRef.current = null;
      view.destroy();
    };
  }, [fullPath, stateKey, ready]);

  useLayoutEffect(() => {
    viewRef.current?.dispatch({ effects: access.current.reconfigure([
      EditorState.readOnly.of(blocked), EditorView.editable.of(!blocked),
    ]) });
  }, [blocked, fullPath, stateKey, ready]);

  useLayoutEffect(() => {
    viewRef.current?.dispatch({ effects: [presentation.current.reconfigure([
      format === 'JSON' ? json() : format === 'XML' ? xml() : [], syntaxValidation(format), structureGuides(format),
      EditorView.contentAttributes.of({ 'aria-label': format + ' ' + fullPath, ...(readOnly ? { 'aria-readonly': 'true', tabindex: '0' } : {}) }),
    ]), ...(states.current.get(stateKey)?.format === format ? [] : [setDiagnosticsEffect.of([])])] });
  }, [format, fullPath, stateKey, ready, readOnly]);

  const runHistory = (command) => {
    const view = viewRef.current;
    if (!view || blocked || !ready) return;
    command(view);
    view.focus();
  };

  return (
    <section className="editor-panel" aria-label={'Редактор ' + root}>
      <header className="editor-heading">
        <div className="history-actions">
          <button className="history-button icon-button" aria-label="Undo" title="Undo — отменить (Ctrl+Z / Cmd+Z)"
            disabled={blocked || !ready || !path || !history.undo} onClick={() => runHistory(undo)}>
            <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M6 3 2 7l4 4M2 7h7a4 4 0 0 1 4 4v2" /></svg>
          </button>
          <button className="history-button redo-button icon-button" aria-label="Redo" title="Redo — повторить (Ctrl+Y / Cmd+Shift+Z)"
            disabled={blocked || !ready || !path || !history.redo} onClick={() => runHistory(redo)}>
            <svg viewBox="0 0 16 16" aria-hidden="true"><path d="M6 3 2 7l4 4M2 7h7a4 4 0 0 1 4 4v2" /></svg>
          </button>
        </div>
        <button className={'save-button icon-button' + (dirty && !readOnly ? ' is-dirty' : '')} aria-label="Сохранить" disabled={blocked || saving || !ready || !path || !dirty} onClick={() => onSave?.(viewRef.current ? serialize(viewRef.current.state) : undefined)} title={readOnly ? 'Доступно только чтение' : onReload ? 'Сохранить на диск (Ctrl+S)' : 'Сохранить в памяти (Ctrl+S)'}><Icon name="save" /></button>
        <EditorTabs root={root} paths={tabs} active={path} documents={documents} errorPaths={errorPaths} onSelect={onSelectTab} onClose={onCloseTab} />
        <div className="reload-actions">
          {onReload && <button className="icon-button" aria-label="Перечитать файл" title="Перечитать файл с диска"
            disabled={!path || loading || saving || busy} onClick={onReload}><Icon name="refresh" /></button>}
        </div>
      </header>
      <div className="editor-messages">
        {tabError && <div className="editor-load-error" role="alert">{tabError}</div>}
        {path && error && <div className="editor-load-error" role="alert"><p>{error}</p>
          <button disabled={loading || saving || busy} onClick={onReload}>Повторить чтение</button></div>}
        {path && saveError && <div className="editor-save-error" role="alert">{saveError}</div>}
        {path && mixedLineEndings && <p className="editor-format-warning" role="status">
          {readOnly ? 'Файл содержит смешанные переводы строк.' : <>Смешанные переводы строк: после редактирования при сохранении будет использован {lineSeparator === '\r\n' ? 'CRLF' : lineSeparator === '\r' ? 'CR' : 'LF'}.</>}
        </p>}
      </div>
      <div className="editor-host" ref={host} role="tabpanel" id={'document-' + root}
        aria-labelledby={path ? 'tab-' + root + '-' + encodeURIComponent(path) : undefined}>
        {path && loading && !ready && <p className="empty-editor" role="status">Загрузка файла…</p>}
        {path && !ready && !loading && !error && unavailableMessage && <p className="empty-editor">{unavailableMessage}</p>}
      </div>
    </section>
  );
}
