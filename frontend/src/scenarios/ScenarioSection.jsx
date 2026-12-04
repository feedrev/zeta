import React, { useState } from 'react';
import ScenarioTree from './ScenarioTree.jsx';
import ScenarioEditors from './ScenarioEditors.jsx';
import { documentId, scenariosIn } from './demoScenarios.js';
import ClipboardStatus from '../components/ClipboardStatus.jsx';
import Icon from '../Icons.jsx';

export default function ScenarioSection({ side, project, panel, activeScenario, onActivate, onStop, transfer }) {
  const [notice, setNotice] = useState(null);
  const scenario = scenariosIn(project.tree).find((item) => item.id === panel.scenarioId);
  const active = activeScenario?.projectId === project.id && activeScenario.scenarioId === scenario?.id;
  const unsavedCount = panel.tabs.filter((tab) =>
    panel.documents[tab.id].scenarioId === scenario?.id && panel.isDirty(tab.id)).length;
  const canPasteResponse = transfer.clipboard?.type === 'response' && transfer.clipboard.projectId === project.id;
  const canPasteStub = transfer.clipboard?.type === 'stub' && transfer.clipboard.projectId === project.id;
  const copyResponse = (id) => {
    transfer.copyResponse(id);
    setNotice('Сохранённый ответ скопирован в буфер Zeta.');
  };
  const copyStub = (scenarioId, stubId) => {
    transfer.copyStub(project.id, scenarioId, stubId);
    setNotice('Mapping и сохранённый ответ скопированы в буфер Zeta.');
  };
  const replaceResponse = (scenarioId, stub) => {
    const id = documentId(project.id, scenarioId, stub.id, 'response');
    const draftNote = panel.isDirty(id) ? ' Черновик этого ответа в текущей панели будет отброшен.' : '';
    if (!window.confirm(`Заменить сохранённое тело ответа «${stub.name}» данными из буфера? Mapping и активированная копия не изменятся.${draftNote} Черновики другой панели сохранятся.`)) return;
    const error = transfer.replaceResponse(id);
    if (!error) panel.discardDraft(id);
    setNotice(error ?? `Тело ответа «${stub.name}» заменено. Для применения нужна повторная активация.`);
  };
  const pasteStub = () => {
    const result = transfer.pasteStub(project.id, scenario.id);
    if (result.error) { setNotice(result.error); return; }
    panel.revealScenario(scenario.id);
    setNotice(`Вставлена независимая заглушка «${result.name}». Для применения нужна повторная активация.`);
  };

  return (
    <div className="scenario-section">
      <div className="scenario-toolbar">
        <span className="selected-scenario-name" title={scenario?.name}>{scenario?.name}</span>
        <div className="scenario-actions">
          <button type="button" className="icon-button" disabled={!scenario || !canPasteStub} onClick={pasteStub}
            title="Вставить заглушку из буфера в выбранный сценарий" aria-label="Вставить заглушку"><Icon name="paste" /></button>
          <button type="button" className="compact-button" disabled={!scenario}
            title="Активировать сохранённую копию в памяти страницы; черновики не включаются"
            onClick={() => onActivate(project, scenario.id)}>
            {active ? 'Повторно активировать' : 'Активировать'}
          </button>
          <button type="button" className="compact-button" disabled={!active}
            title="Остановить этот активный сценарий (демо)" onClick={onStop}>Стоп</button>
        </div>
      </div>
      <div className="scenario-clipboard-bar"><ClipboardStatus clipboard={transfer.clipboard} /></div>
      {notice && <p className="prototype-notice" role="status">{notice}</p>}
      {unsavedCount > 0 && <p className="scenario-unsaved-note">Несохранённых файлов в этой панели: {unsavedCount}. Активация использует сохранённые данные.</p>}
      <div className="scenario-body">
        <ScenarioTree side={side} project={project} panel={panel} activeScenario={activeScenario}
          onCopyResponse={copyResponse} onCopyStub={copyStub} onReplaceResponse={replaceResponse} canPasteResponse={canPasteResponse} />
        <ScenarioEditors side={side} project={project} panel={panel} />
      </div>
    </div>
  );
}
