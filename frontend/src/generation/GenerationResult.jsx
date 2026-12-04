import React from 'react';
import Icon from '../Icons.jsx';
import DocumentTabs from '../components/DocumentTabs.jsx';
import CodeEditor from '../scenarios/CodeEditor.jsx';

export default function GenerationResult({ side, project, generation, onCopy }) {
  const result = generation.results.find((item) => item.id === generation.activeResultId);
  const editorId = `${side}-${project.id}-generation-result`;
  const tabs = generation.results.map((item) => ({ id: item.id, label: item.name, title: item.name,
    dirty: item.content !== item.initialContent }));
  const copy = () => {
    onCopy(project.id, { name: result.name, comment: result.comment, format: result.format, content: result.content });
    generation.patch({ message: 'Текущий текст результата скопирован в буфер Zeta. Вставьте его в библиотеку или заглушку.', error: null });
  };
  return (
    <section className="scenario-editor generation-result" aria-label="Сгенерированный демо-ответ">
      <div className="scenario-editor-heading">
        <DocumentTabs tabs={tabs} activeId={generation.activeResultId} editorId={editorId} label="Результаты демонстрационной генерации"
          onSelect={generation.chooseResult} onClose={generation.closeResult} />
        <button type="button" className="icon-button" disabled={!result} aria-label="Копировать сгенерированный ответ"
          title="Копировать текущий текст результата в буфер Zeta" onClick={copy}><Icon name="copy" /></button>
      </div>
      {result ? <>
        <div className="editor-context" title={result.name}>{result.name}</div>
        <div className="scenario-editor-document" id={editorId} role="tabpanel"
          aria-labelledby={`${editorId}-tab-${encodeURIComponent(result.id)}`}>
          <CodeEditor document={{ ...result, label: 'Демо-результат', fileName: `response.${result.format.toLowerCase()}` }}
            session={result.editorSession} value={result.content}
            onChange={(content) => generation.changeResult(result.id, content)}
            onSave={(content) => generation.changeResult(result.id, content)} />
        </div>
        <footer className="scenario-editor-footer"><span>{result.format}</span><span>Черновик · Не проверен по контракту</span></footer>
      </> : <div className="scenario-editor-document" id={editorId} role="tabpanel" aria-label="Результат демонстрационной генерации">
        <p className="scenario-editor-empty">Выберите операцию и явно запустите генерацию. Результат появится здесь.</p>
      </div>}
    </section>
  );
}
