import React from 'react';

export default function ClipboardStatus({ clipboard }) {
  return (
    <span className="clipboard-status" role="status"
      title={clipboard ? 'Внутренний буфер Zeta: снимок сохранённых данных. Повторная вставка доступна.' : 'Внутренний буфер Zeta пуст'}>
      {clipboard ? `Буфер: ${clipboard.type === 'stub' ? 'заглушка' : 'ответ'} «${clipboard.name}»` : 'Буфер пуст'}
    </span>
  );
}
