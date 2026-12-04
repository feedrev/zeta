import { demoDocuments, demoProjects, documentId, scenariosIn } from '../scenarios/demoScenarios.js';

function origin(projectId, scenarioId) {
  const project = demoProjects.find((item) => item.id === projectId);
  const scenario = scenariosIn(project.tree).find((item) => item.id === scenarioId);
  return { projectId, projectName: project.name, scenarioId, scenarioName: scenario.name };
}

function matched({ id, minute, projectId, scenarioId, stubId, requestBody = null, requestHeaders = {} }) {
  const project = demoProjects.find((item) => item.id === projectId);
  const stub = scenariosIn(project.tree).find((item) => item.id === scenarioId).stubs.find((item) => item.id === stubId);
  const mapping = demoDocuments[documentId(projectId, scenarioId, stubId, 'mapping')];
  const response = demoDocuments[documentId(projectId, scenarioId, stubId, 'response')];
  const definition = JSON.parse(mapping.initialContent);
  return {
    id, timestamp: `2026-11-28T08:${minute}:12.000Z`, matched: true, origin: origin(projectId, scenarioId),
    method: stub.method, url: stub.url, status: definition.response.status,
    request: { method: stub.method, url: stub.url, headers: { ...requestHeaders, 'X-Demo-Request': id }, body: requestBody },
    response: { status: definition.response.status, headers: definition.response.headers, body: response.initialContent },
    mapping: { id: `demo-mapping-${stubId}`, fileName: mapping.fileName, definition },
  };
}

export function createDemoJournal() {
  // Historical snapshots are created once; later Catalog edits/activations do not rewrite them.
  return [
    { id: 'journal-orders-unmatched', timestamp: '2026-11-28T08:49:05.000Z', matched: false,
      origin: origin('shop', 'order-success'), method: 'POST', url: '/api/orders/pending', status: 404, expectedFormat: 'JSON',
      request: { method: 'POST', url: '/api/orders/pending', headers: { 'Content-Type': 'application/json', Accept: 'application/json', 'X-Demo-Request': 'orders-unmatched' }, body: '{\n  "sku": "BK-101",\n  "quantity": 2\n}' },
      response: { status: 404, headers: { 'Content-Type': 'application/json' }, body: '{\n  "error": "NO_STUB",\n  "path": "/api/orders/pending"\n}' }, mapping: null },
    matched({ id: 'journal-payment', minute: '48', projectId: 'payments', scenarioId: 'payment-success', stubId: 'payment-status' }),
    { id: 'journal-soap-unmatched', timestamp: '2026-11-28T08:47:09.000Z', matched: false,
      origin: origin('shop', 'order-success'), method: 'POST', url: '/soap/customer/search', status: 500, expectedFormat: 'XML',
      request: { method: 'POST', url: '/soap/customer/search', headers: { 'Content-Type': 'text/xml; charset=utf-8', SOAPAction: 'urn:SearchCustomer' }, body: '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/" xmlns:c="urn:customer">\n  <soap:Body><c:SearchCustomer><c:id>42</c:id></c:SearchCustomer></soap:Body>\n</soap:Envelope>' },
      response: { status: 500, headers: { 'Content-Type': 'text/xml; charset=utf-8' }, body: '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/">\n  <soap:Body><soap:Fault><faultcode>soap:Server</faultcode><faultstring>No matching stub (demo)</faultstring></soap:Fault></soap:Body>\n</soap:Envelope>' }, mapping: null },
    matched({ id: 'journal-customer', minute: '46', projectId: 'shop', scenarioId: 'order-success', stubId: 'customer',
      requestHeaders: { 'Content-Type': 'text/xml', SOAPAction: 'urn:GetCustomer' },
      requestBody: '<c:GetCustomer xmlns:c="urn:customer"><c:id>42</c:id></c:GetCustomer>' }),
    { id: 'journal-delivery-unmatched', timestamp: '2026-11-28T08:45:02.000Z', matched: false, origin: null,
      method: 'GET', url: '/api/shipments/new', status: 404, expectedFormat: 'JSON',
      request: { method: 'GET', url: '/api/shipments/new', headers: { Accept: 'application/json' }, body: null },
      response: { status: 404, headers: { 'Content-Type': 'text/plain; charset=utf-8' }, body: 'No response configured (demo).' }, mapping: null },
    matched({ id: 'journal-cart', minute: '44', projectId: 'shop', scenarioId: 'order-success', stubId: 'cart' }),
    matched({ id: 'journal-balance', minute: '43', projectId: 'payments', scenarioId: 'account-balance', stubId: 'balance',
      requestHeaders: { 'Content-Type': 'text/xml', SOAPAction: 'urn:GetBalance' },
      requestBody: '<b:GetBalance xmlns:b="urn:bank"><b:account>DEMO-001</b:account></b:GetBalance>' }),
    matched({ id: 'journal-created', minute: '42', projectId: 'shop', scenarioId: 'order-success', stubId: 'create-order',
      requestHeaders: { 'Content-Type': 'application/json' }, requestBody: '{\n  "cartId": "CART-DEMO"\n}' }),
    { id: 'journal-retry-unmatched', timestamp: '2026-11-28T08:41:08.000Z', matched: false, origin: null,
      method: 'POST', url: '/api/payments/retry', status: 503, expectedFormat: 'JSON',
      request: { method: 'POST', url: '/api/payments/retry', headers: { 'Content-Type': 'application/json' }, body: '{"paymentId":"PAY-120"}' },
      response: { status: 503, headers: { 'Content-Type': 'text/plain' }, body: 'Payment provider unavailable (demo).' }, mapping: null },
    { id: 'journal-no-content', timestamp: '2026-11-28T08:40:00.000Z', matched: true, origin: null,
      method: 'DELETE', url: '/api/session', status: 204,
      request: { method: 'DELETE', url: '/api/session', headers: {}, body: null },
      response: { status: 204, headers: { 'X-Demo': 'native-mapping' }, body: null }, mapping: null },
  ];
}
