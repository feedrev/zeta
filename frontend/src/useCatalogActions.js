import { useState } from 'react';
import { containsDocument } from './scenarios/treeNavigation.js';
import { createProject, deleteProject, renameProject, createTreeItem, renameTreeItem, deleteTreeItem } from './api/catalog.js';

export default function useCatalogActions({ project, projects, runtime, setProject, changeAddress, trees, panels, saving }) {
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState('');
  const busy = saving || pending || projects.status === 'loading' || runtime.status === 'loading';

  function refreshTree(field, address) {
    if (field === 'stub' || field === 'stubGroup') trees.loadStubs(address, true);
    else trees.retry();
  }

  async function run(kind, send, field = 'project', address) {
    if (busy) return;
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

    const changed = result?.changed;
    const destination = result?.address?.[field];
    const unknown = failure?.outcomeUnknown || changed === null ||
      (!failure && changed === undefined) || (changed === true && kind !== 'delete' && !destination);
    const messages = [];

    if (result?.state && !unknown) runtime.replace(result.state);
    if (unknown) {
      messages.push('Результат операции неизвестен. Проверьте обновлённые данные и состояние Runtime.');
      if (field === 'project') projects.retry();
      runtime.refresh(result?.state);
      if (project) refreshTree(field, address);
    } else if (changed === true) {
      if (field === 'project') {
        if (kind === 'create') setProject(destination);
        else changeAddress(kind === 'delete' ? '' : destination);
        projects.retry();
      } else {
        if (kind !== 'create') {
          const target = kind === 'delete' ? null : result.address;
          panels.forEach(panel => panel.changeNavigation(field, address, target));
        }
        refreshTree(field, address);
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

  async function changeItem(panel, kind, field, address) {
    if (busy) return;
    if (kind === 'create') {
      const labels = { scenario: 'сценария', stub: 'заглушки', scenarioGroup: 'группы сценариев', stubGroup: 'группы заглушек' };
      const name = window.prompt('Имя ' + labels[field]);
      if (name === null) return;
      const created = await run(kind, () => createTreeItem(field, address, name), field, address);
      if (created) panel.revealParent(address, created);
      return;
    }

    if (panels.some(side => side.tabs.some(tab => containsDocument(field, address, tab.address)))) {
      setMessage('Сначала закройте вкладки этого объекта и его дочерних заглушек в обеих панелях.');
      return;
    }
    const path = address[field];
    const location = field === 'stub' || field === 'stubGroup' ? address.scenario + ' / ' + path : path;
    const hint = ' Операция может повлиять на активный сценарий.';
    if (kind === 'rename') {
      const name = window.prompt('Новое имя для «' + location + '».' + hint, path.slice(path.lastIndexOf('/') + 1));
      if (name !== null) run(kind, () => renameTreeItem(field, address, name), field, address);
    } else if (window.confirm('Удалить «' + location + '» со всем содержимым?' + hint)) {
      run(kind, () => deleteTreeItem(field, address), field, address);
    }
  }

  return { busy, pending, saving, changeItem, create, rename, remove, message, dismiss: () => setMessage('') };
}
