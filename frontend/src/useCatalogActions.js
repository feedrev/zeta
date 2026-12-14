import { useEffect, useState } from 'react';
import { clearJournal } from './api/journal.js';
import { activateScenario, isRuntimeState, stopScenario } from './api/runtime.js';
import { containsAddress, updateAddress } from './scenarios/treeNavigation.js';
import { createProject, deleteProject, renameProject, createTreeItem, renameTreeItem, deleteTreeItem, transferTreeItem } from './api/catalog.js';

export default function useCatalogActions({ project, projects, runtime, setProject, changeAddress, trees, panels, saving }) {
  const [clipboard, setClipboard] = useState(null);
  useEffect(() => { setClipboard(null); }, [project]);

  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState('');
  const runtimeBusy = saving || pending || runtime.status === 'loading';
  const busy = runtimeBusy || projects.status === 'loading';

  function refreshTree(field, source, parent) {
    if (field !== 'stub') {
      trees.retry();
      return;
    }
    trees.loadStubs(source, true);
    if (parent && parent.scenario !== source.scenario) trees.loadStubs(parent, true);
  }

  function changeSource(field, source, target) {
    panels.forEach(panel => panel.changeNavigation(field, source, target));
    if (!clipboard) return;
    const address = updateAddress(field, source, target, clipboard.address);
    setClipboard(address ? { ...clipboard, address } : null);
  }

  async function sendCommand(send) {
    setPending(true);
    setMessage('');
    let result;
    let failure;
    try {
      result = await send();
    } catch (error) {
      failure = error;
      result = error.result;
    } finally {
      setPending(false);
    }

    return { result, failure };
  }

  async function clearRequests() {
    if (busy || !window.confirm('Очистить весь глобальный HTTP-журнал? Будут удалены записи всех проектов и сценариев независимо от фильтра и активного сценария.')) return false;
    const { failure } = await sendCommand(clearJournal);
    if (!failure) return true;
    const unknown = failure.outcomeUnknown || failure.code === 'JOURNAL_CLEAR_FAILED';
    setMessage(unknown ? 'Результат очистки неизвестен. Проверьте обновлённый журнал. ' + failure.message : failure.message);
    return unknown;
  }

  async function changeRuntime(send) {
    if (runtimeBusy) return;
    const { result, failure } = await sendCommand(send);
    const messages = [];
    const state = result?.state;
    if (isRuntimeState(state)) {
      if (failure?.outcomeUnknown) runtime.refresh(state);
      else runtime.replace(state);
    } else {
      runtime.retry();
      if (!failure || failure.outcomeUnknown) {
        messages.push('Результат команды неизвестен. Проверьте обновлённое состояние Runtime.');
      }
    }
    if (failure) {
      messages.push(failure.message);
      if (state?.cleanupRequired) messages.push('Повторите остановку для очистки Runtime.');
    }
    for (const warning of result?.warnings ?? []) messages.push(warning.message);
    setMessage(messages.join(' '));
  }

  async function run(kind, send, field = 'project', address, parent) {
    if (busy) return;
    const { result, failure } = await sendCommand(send);
    const changed = result?.changed;
    const destination = result?.address?.[field];
    const unknown = failure?.outcomeUnknown || changed === null ||
      (!failure && changed === undefined) || (changed === true && kind !== 'delete' && !destination);
    const messages = [];

    if (result?.state && !unknown) runtime.replace(result.state);
    if (unknown) {
      setClipboard(null);
      messages.push('Результат операции неизвестен. Проверьте обновлённые данные и состояние Runtime.');
      if (field === 'project') projects.retry();
      runtime.refresh(result?.state);
      if (project) refreshTree(field, address, parent);
    } else if (changed === true) {
      if (field === 'project') {
        if (kind === 'create') setProject(destination);
        else changeAddress(kind === 'delete' ? '' : destination);
        projects.retry();
      } else {
        if (kind === 'move' || kind === 'rename' || kind === 'delete') {
          changeSource(field, address, kind === 'delete' ? null : result.address);
        }
        if (kind === 'move') setClipboard(null);
        refreshTree(field, kind === 'copy' ? parent : address, parent);
      }
      if (!result.state) runtime.retry();
      if (failure) messages.push('Изменение в Catalog выполнено.');
    }

    if (failure) messages.push(failure.message);
    if (result?.manualRecoveryRequired) messages.push('Требуется ручная проверка файлов проекта.');
    for (const warning of result?.warnings ?? []) messages.push(warning.message);
    setMessage(messages.join(' '));
    if (changed === true && !unknown) return result.address;
  }

  function create() {
    const name = window.prompt('Имя нового проекта');
    if (name !== null) run('create', () => createProject(name));
  }

  function blockedByDocuments() {
    if (!panels.some(panel => panel.tabs.length)) return false;
    setMessage('Чтобы переименовать или удалить проект, закройте его вкладки Mapping и Ответ в обеих панелях.');
    return true;
  }

  function rename() {
    if (blockedByDocuments()) return;
    const name = window.prompt('Новое имя проекта «' + project + '». Активный сценарий этого проекта будет остановлен.', project);
    if (name !== null) run('rename', () => renameProject(project, name));
  }

  function remove() {
    if (blockedByDocuments()) return;
    if (window.confirm('Удалить проект «' + project + '» со всеми сценариями и заглушками? Активный сценарий этого проекта будет остановлен.')) {
      run('delete', () => deleteProject(project));
    }
  }

  function hasOpenDocuments(field, address) {
    const open = panels.some(side => side.tabs.some(tab => containsAddress(field, address, tab.address)));
    if (open) setMessage('Сначала закройте вкладки этого объекта и его дочерних заглушек в обеих панелях.');
    return open;
  }

  function itemName(field, address) {
    if (field === 'stub') return address.stub;
    const path = address[field];
    return path.slice(path.lastIndexOf('/') + 1);
  }

  async function paste(panel, parent) {
    if (!clipboard || clipboard.address.project !== project) return;
    const { operation, field, address } = clipboard;
    if (operation === 'move' && hasOpenDocuments(field, address)) return;
    const hint = operation === 'copy'
      ? 'Копируется сохранённая версия без черновиков.'
      : 'Перемещение может повлиять на активный сценарий.';
    const name = window.prompt('Имя объекта при вставке. ' + hint, itemName(field, address));
    if (name === null) return;
    const send = () => transferTreeItem(operation, field, address, parent, name);
    const created = await run(operation, send, field, address, parent);
    if (created) panel.revealParent(parent, created);
  }

  async function changeItem(panel, kind, field, address) {
    if (busy) return;
    if (kind === 'copy' || kind === 'move') {
      setClipboard({ operation: kind, field, address });
      return;
    }
    if (kind === 'paste') return paste(panel, address);
    if (kind === 'create') {
      const labels = { scenario: 'сценария', stub: 'заглушки', scenarioGroup: 'папки' };
      const name = window.prompt('Имя ' + labels[field]);
      if (name === null) return;
      const created = await run(kind, () => createTreeItem(field, address, name), field, address);
      if (created) panel.revealParent(address, created);
      return;
    }

    if (hasOpenDocuments(field, address)) return;
    const path = address[field];
    const location = field === 'stub' ? address.scenario + ' / ' + path : path;
    const hint = ' Операция может повлиять на активный сценарий.';
    if (kind === 'rename') {
      const name = window.prompt('Новое имя для «' + location + '».' + hint, itemName(field, address));
      if (name !== null) run(kind, () => renameTreeItem(field, address, name), field, address);
    } else if (window.confirm('Удалить «' + location + '» со всем содержимым?' + hint)) {
      run(kind, () => deleteTreeItem(field, address), field, address);
    }
  }

  return {
    busy, pending, clearRequests, changeItem, create, rename, remove,
    runtimeBusy,
    activate: scenario => changeRuntime(() => activateScenario(project, scenario)),
    stop: () => changeRuntime(stopScenario),
    clipboard, clearClipboard: () => setClipboard(null),
    message, dismiss: () => setMessage(''),
  };
}
