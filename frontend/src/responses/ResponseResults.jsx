import React from 'react';
import Icon from '../Icons.jsx';

export default function ResponseResults({ items, panel }) {
  return (
    <div className="response-results" aria-label="Результаты поиска ответов">
      {!items.length && <p className="response-empty">Ответы не найдены.</p>}
      {items.map((item) => (
        <button type="button" key={item.id} className={`response-result${panel.selectedId === item.id ? ' is-selected' : ''}`}
          title={`${item.name}\n${item.origin}`} onClick={() => panel.openResponse(item.id)}>
          <span className="response-result-title"><Icon name="file" />{item.name}
            <span className="stub-count">{item.format}</span></span>
          <span className="response-result-origin">{item.source === 'scenario' ? 'Сценарий' : 'Библиотека'} · {item.origin}</span>
          {item.comment && <span className="response-result-comment">{item.comment}</span>}
        </button>
      ))}
    </div>
  );
}
