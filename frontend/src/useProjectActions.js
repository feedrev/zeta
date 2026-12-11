import { useState } from 'react';
import { createProject, deleteProject, renameProject } from './api/catalog.js';

export default function useProjectActions({ project, projects, runtime, setProject, changeAddress, trees, hasDocuments, saving }) {
  const [pending, setPending] = useState(false);
  const [message, setMessage] = useState('');
  const busy = saving || pending || projects.status === 'loading' || runtime.status === 'loading';

  async function run(kind, send) {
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
    const destination = result?.address?.project;
    const unknown = failure?.outcomeUnknown || changed === null ||
      (!failure && changed === undefined) || (changed === true && kind !== 'delete' && !destination);
    const messages = [];

    if (result?.state && !unknown) runtime.replace(result.state);
    if (unknown) {
      messages.push('Результат операции неизвестен. Проверьте список проектов и состояние Runtime.');
      projects.retry();
      runtime.refresh(result?.state);
      if (project) trees.retry();
    } else if (changed === true) {
      if (kind === 'create') setProject(destination);
      else changeAddress(kind === 'delete' ? '' : destination);
      projects.retry();
      if (!result.state) runtime.retry();
      if (failure) messages.push('Изменение проекта выполнено.');
    }

    if (failure) messages.push(failure.message);
    if (result?.manualRecoveryRequired) messages.push('Требуется ручная проверка файлов проекта.');
    for (const warning of result?.warnings ?? []) messages.push(warning.message);
    setMessage(messages.join(' '));
  }

  function create() {
    const name = window.prompt('Имя нового проекта');
    if (name !== null) run('create', () => createProject(name));
  }

  function blockedByDocuments() {
    if (!hasDocuments) return false;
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

  return { busy, pending, saving, create, rename, remove, message, dismiss: () => setMessage('') };
}
