import { saveMapping } from '../api/catalog.js';

export function isDirty(tab) {
  return tab.kind === 'mapping' && (tab.outcomeUnknown || tab.text !== tab.saved);
}

export function confirmSave(tab) {
  if (tab.outcomeUnknown && !window.confirm('Результат предыдущего сохранения неизвестен. Перезаписать mapping текущим текстом?')) {
    return false;
  }
  if (!tab.mixedLineEndings) return true;
  const separator = tab.lineSeparator === '\r\n' ? 'CRLF' : tab.lineSeparator === '\r' ? 'CR' : 'LF';
  return window.confirm('В mapping смешаны переводы строк. Сохранить все строки с разделителем ' + separator + '?');
}

export async function saveSnapshot(tab, snapshot, runtime) {
  const content = (tab.hasBom ? '\uFEFF' : '') + snapshot.replace(/\n/g, tab.lineSeparator);
  let result;
  let failure;
  try {
    result = await saveMapping(tab.address, content);
  } catch (error) {
    result = error.result;
    failure = error;
  }

  const unknown = failure?.outcomeUnknown || result?.saved === null || (!failure && result?.saved === undefined);
  if (unknown || (!result?.state && result?.saved)) runtime.refresh(result?.state);
  else if (result?.state) runtime.replace(result.state);

  const messages = [];
  if (result?.saved === true) {
    if (failure || (result.runtimeUpdateRequired && !result.applied)) {
      messages.push('Mapping сохранён, но не применён в Runtime.');
    }
  } else if (unknown) {
    messages.push('Результат сохранения неизвестен. Проверьте файл перед повторной записью.');
  } else {
    messages.push('Mapping не сохранён. Черновик остался в редакторе.');
  }
  if (failure) messages.push(failure.message);
  for (const warning of result?.warnings ?? []) messages.push(warning.message);

  const patch = { saving: false, saveMessage: messages.join(' ') };
  if (result?.saved === true) {
    return { ...patch, saved: snapshot, mixedLineEndings: false, outcomeUnknown: false };
  }
  return { ...patch, outcomeUnknown: unknown || tab.outcomeUnknown };
}
