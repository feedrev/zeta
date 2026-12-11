import React from 'react';

const types = {
  scenario: 'сценарий', scenarioGroup: 'группа сценариев',
  stub: 'заглушка', stubGroup: 'группа заглушек',
};

export default function ClipboardStatus({ clipboard }) {
  if (clipboard?.address) {
    const { operation, field, address } = clipboard;
    const path = field === 'stub' || field === 'stubGroup'
      ? address.scenario + ' / ' + address[field] : address[field];
    const action = operation === 'copy' ? 'Копировать' : 'Переместить';
    const label = action + ' · ' + types[field] + ' «' + path + '»';
    const hint = operation === 'copy'
      ? 'При вставке копируется сохранённая версия без черновиков.'
      : 'Перед вставкой закройте связанные документы в обеих панелях.';
    return <span className="clipboard-status" role="status" title={label + '. ' + hint}>{label}</span>;
  }

  return (
    <span className="clipboard-status" role="status"
      title={clipboard ? 'Внутренний буфер Zeta: снимок сохранённых данных. Повторная вставка доступна.' : 'Внутренний буфер Zeta пуст'}>
      {clipboard ? `Буфер: ${clipboard.type === 'stub' ? 'заглушка' : 'ответ'} «${clipboard.name}»` : 'Буфер пуст'}
    </span>
  );
}
