import { saveBody, saveMapping } from '../api/catalog.js';

export function isDirty(tab) {
  return tab.status === 'ready' && tab.format !== 'BINARY' && (tab.outcomeUnknown || tab.text !== tab.saved);
}

export function confirmSave(tab) {
  if (tab.outcomeUnknown && !window.confirm('Результат предыдущего сохранения неизвестен. Перезаписать документ текущим текстом?')) {
    return false;
  }
  if (!tab.mixedLineEndings) return true;
  const separator = tab.lineSeparator === '\r\n' ? 'CRLF' : tab.lineSeparator === '\r' ? 'CR' : 'LF';
  return window.confirm('В документе смешаны переводы строк. Сохранить все строки с разделителем ' + separator + '?');
}

export async function saveSnapshot(tab, snapshot, runtime) {
  const content = (tab.hasBom ? '\uFEFF' : '') + snapshot.replace(/\n/g, tab.lineSeparator);
  const bytes = tab.kind === 'body' ? new TextEncoder().encode(content) : undefined;
  let result;
  let failure;
  try {
    result = bytes !== undefined
      ? await saveBody(tab.address, bytes)
      : await saveMapping(tab.address, content);
  } catch (error) {
    result = error.result;
    failure = error;
  }

  const unknown = failure?.outcomeUnknown || result?.saved === null || (!failure && result?.saved === undefined);
  if (unknown || (!result?.state && result?.saved)) runtime.refresh(result?.state);
  else if (result?.state) runtime.replace(result.state);

  const messages = [];
  if (result?.saved === true) {
    if (result.runtimeUpdateRequired && !result.applied) {
      messages.push('Документ сохранён, но не применён в Runtime.');
    } else if (failure) {
      messages.push('Документ сохранён.');
    }
  } else if (unknown) {
    messages.push('Результат сохранения неизвестен. Проверьте файл перед повторной записью.');
  } else {
    messages.push('Документ не сохранён. Черновик остался в редакторе.');
  }
  if (failure) messages.push(failure.message);
  for (const warning of result?.warnings ?? []) messages.push(warning.message);

  const patch = { saving: false, saveMessage: messages.join(' ') };
  if (result?.saved === true) {
    if (bytes !== undefined) patch.bytes = bytes;
    return { ...patch, saved: snapshot, mixedLineEndings: false, outcomeUnknown: false };
  }
  return { ...patch, outcomeUnknown: unknown || tab.outcomeUnknown };
}
