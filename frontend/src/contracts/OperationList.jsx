import React from 'react';

export default function OperationList({ operations, selectedId, onSelect }) {
  const groups = new Map();
  for (const operation of operations) {
    const key = `${operation.protocol} · ${operation.service}`;
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key).push(operation);
  }
  return (
    <nav className="operation-list" aria-label="Сервисы и операции">
      {!operations.length && <p className="response-empty">Операции не найдены.</p>}
      {[...groups].map(([group, items]) => <section key={group}>
        <h2 className="operation-service">{group}</h2>
        {items.map((operation) => <button type="button" key={operation.id}
          className={`response-result${selectedId === operation.id ? ' is-selected' : ''}`}
          aria-pressed={selectedId === operation.id} onClick={() => onSelect(operation)}>
          <span className="response-result-title">{operation.name}</span>
          <span className="response-result-origin" title={operation.protocol === 'REST' ? `${operation.method} ${operation.path}` : operation.soapAction}>
            {operation.protocol === 'REST' ? `${operation.method} ${operation.path}` : `SOAPAction: ${operation.soapAction}`}
          </span>
          <span className="response-result-comment">{operation.summary}</span>
        </button>)}
      </section>)}
    </nav>
  );
}
