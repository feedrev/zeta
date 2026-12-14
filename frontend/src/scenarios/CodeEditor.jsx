import React, { useLayoutEffect, useRef } from 'react';
import { basicSetup } from 'codemirror';
import { Annotation, Compartment, EditorState, Transaction } from '@codemirror/state';
import { EditorView, keymap } from '@codemirror/view';
import { json } from '@codemirror/lang-json';
import { xml } from '@codemirror/lang-xml';
import { editorHighlighting } from './editorHighlighting.js';

const externalChange = Annotation.define();
const theme = EditorView.theme({
  '&': { height: '100%', fontSize: '12px' },
  '.cm-scroller': { overflow: 'auto', fontFamily: 'Consolas, "Liberation Mono", monospace' },
  '.cm-content': { padding: '8px 0' },
  '.cm-line': { padding: '0 12px' },
  '&.cm-focused': { outline: 'none' },
}, { dark: true });

// Cached state can outlive the view. Its handlers must only close over the session.
function createEditorState(session, value) {
  return EditorState.create({
    doc: value,
    extensions: [
      keymap.of([{ key: 'Mod-s', run: (view) => {
        const callbacks = session.callbacks;
        if (callbacks && !callbacks.readOnly) callbacks.onSave?.(view.state.doc.toString());
        return true;
      } }]),
      basicSetup, theme, editorHighlighting,
      session.presentation.of([]),
      EditorView.updateListener.of((update) => {
        const callbacks = session.callbacks;
        if (!callbacks || callbacks.readOnly || !update.docChanged) return;
        if (update.transactions.some(transaction => transaction.annotation(externalChange))) return;
        callbacks.onChange(update.state.doc.toString());
      }),
    ],
  });
}

// A trimmed legacy editor: native state/history, JSON/XML and resize observation.
// No validation, server lifecycle, background reads or draft recovery machinery.
export default function CodeEditor({ document, value, session, onChange, onSave, readOnly = false }) {
  const host = useRef(null);
  const viewRef = useRef(null);

  useLayoutEffect(() => {
    const callbacks = { onChange, onSave, readOnly };
    session.callbacks = callbacks;
    return () => {
      if (session.callbacks === callbacks) session.callbacks = null;
    };
  }, [session, onChange, onSave, readOnly]);

  useLayoutEffect(() => {
    session.presentation ??= new Compartment();
    const cachedState = session.state && session.presentation.get(session.state) !== undefined ? session.state : null;
    const state = cachedState ?? createEditorState(session, value);
    const view = new EditorView({ parent: host.current, state });
    viewRef.current = view;
    const observer = new ResizeObserver(() => view.requestMeasure());
    observer.observe(host.current);
    return () => {
      session.state = view.state;
      observer.disconnect();
      viewRef.current = null;
      view.destroy();
    };
  }, [document.id, session]);

  useLayoutEffect(() => {
    viewRef.current?.dispatch({ effects: session.presentation.reconfigure([
      document.format === 'XML' ? xml() : document.format === 'JSON' ? json() : [],
      EditorState.readOnly.of(readOnly), EditorView.editable.of(!readOnly),
      EditorView.contentAttributes.of({
        'aria-label': `${document.stubName ?? document.name} · ${document.label ?? 'Ответ'}${document.fileName ? ' · ' + document.fileName : ''}`,
        ...(readOnly ? { 'aria-readonly': 'true', tabindex: '0' } : {}),
      }),
    ]) });
  }, [document.id, document.format, document.stubName, document.name, document.fileName, session, readOnly]);

  useLayoutEffect(() => {
    const view = viewRef.current;
    if (view && view.state.doc.toString() !== value) {
      view.dispatch({
        changes: { from: 0, to: view.state.doc.length, insert: value },
        annotations: [externalChange.of(true), Transaction.addToHistory.of(false)],
      });
    }
  }, [value, document.id, session]);

  return <div className="code-editor-host" ref={host} />;
}
