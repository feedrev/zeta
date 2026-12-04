import { demoOperations } from './demoContracts.js';

export function contractFormat(name) {
  return /\.(xml|wsdl|xsd)$/i.test(name) ? 'XML' : /\.json$/i.test(name) ? 'JSON'
    : /\.ya?ml$/i.test(name) ? 'YAML' : 'TEXT';
}

export function availableOperations(entries, projectId) {
  return demoOperations.filter((operation) => operation.projectId === projectId
    && operation.sourceIds.every((id) => entries[id]?.type === 'file'));
}

export function searchOperations(operations, query) {
  const text = query.trim().toLocaleLowerCase();
  return operations.filter((operation) => !text || [operation.service, operation.name, operation.summary,
    operation.method, operation.path, operation.soapAction, operation.endpoint].filter(Boolean).join(' ').toLocaleLowerCase().includes(text));
}

export function suggestOperations(operations, context) {
  if (!context) return [];
  const url = context.url.split('?')[0];
  return operations.filter((operation) => operation.protocol === 'SOAP'
    ? Boolean(context.soapAction) && operation.soapAction === context.soapAction
    : operation.method === context.method && operation.demoUrls.includes(url));
}
