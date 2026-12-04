import React from 'react';
import { libraryPath } from '../components/libraryModel.js';

export default function OperationInfo({ operation, entries, onOpenFile }) {
  if (!operation) return <p className="response-empty">Выберите операцию для просмотра сведений.</p>;
  return (
    <article className="operation-info">
      <h2>{operation.service} · {operation.name}</h2>
      <p>{operation.summary}</p>
      {operation.protocol === 'SOAP' ? <>
        <dl><dt>SOAPAction</dt><dd>{operation.soapAction}</dd><dt>Endpoint</dt><dd>{operation.endpoint}</dd></dl>
        <h3>Структура запроса</h3><code>{operation.request.element}</code>
        <ul>{operation.request.fields.map((field) => <li key={field}>{field}</li>)}</ul>
        <h3>Структура ответа</h3><code>{operation.response.element}</code>
        <ul>{operation.response.fields.map((field) => <li key={field}>{field}</li>)}</ul>
      </> : <>
        <p className="operation-endpoint"><strong>{operation.method}</strong> <code>{operation.path}</code></p>
        <h3>Параметры</h3>
        {operation.parameters.length ? <table className="operation-parameters">
          <thead><tr><th>Имя</th><th>Где</th><th>Тип</th><th>Обяз.</th></tr></thead>
          <tbody>{operation.parameters.map((parameter) => <tr key={`${parameter.in}-${parameter.name}`}>
            <td>{parameter.name}</td><td>{parameter.in}</td><td>{parameter.type}</td><td>{parameter.required ? 'Да' : 'Нет'}</td>
          </tr>)}</tbody>
        </table> : <p>Параметров нет.</p>}
        <h3>Варианты ответа</h3>
        <ul>{operation.responses.map((response) => <li key={response.id}>
          <code>{response.status} {response.mediaType}</code> — {response.description}
        </li>)}</ul>
      </>}
      <h3>Исходные файлы</h3>
      <ul className="operation-sources">{operation.sourceIds.map((id) => <li key={id}>
        {onOpenFile ? <button type="button" className="operation-source-button" onClick={() => onOpenFile(id)}>{libraryPath(entries, id)}</button>
          : <span>{libraryPath(entries, id)}</span>}
      </li>)}</ul>
      <p className="operation-demo-note">Сведения подготовлены заранее. Файлы не анализируются и не валидируются.</p>
    </article>
  );
}
