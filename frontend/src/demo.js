import { collectScenarios, scenarioForPath as findScenario } from './fileTreeModel.js';
export { collectScenarios };

const file = (id) => ({ id, name: id.split('/').at(-1) });
const directory = (id, children) => ({ ...file(id), children });

export const scenarioTree = [
  directory('from-petya', [
    directory('from-petya/kasko-success', [
      directory('from-petya/kasko-success/mappings', [
        file('from-petya/kasko-success/mappings/tariff.json'),
        directory('from-petya/kasko-success/mappings/auth', [
          file('from-petya/kasko-success/mappings/auth/login.json'),
        ]),
      ]),
    ]),
    directory('from-petya/kasko-error', [
      directory('from-petya/kasko-error/mappings', [
        file('from-petya/kasko-error/mappings/tariff.json'),
      ]),
    ]),
  ]),
  directory('osago', [
    directory('osago/success', [
      directory('osago/success/mappings', [
        file('osago/success/mappings/policy.json'),
      ]),
    ]),
  ]),
];

export const responseTree = [
  directory('responses', [
    file('responses/tariff-success.json'),
    file('responses/tariff-error.json'),
    file('responses/auth.json'),
  ]),
  directory('templates', [file('templates/policy.json')]),
];

// These exports describe the demo fixture; the live app uses its current trees.
export const scenarioPaths = collectScenarios(scenarioTree);
export function scenarioForPath(path) { return findScenario(scenarioTree, path); }
const json = (value) => JSON.stringify(value, null, 2) + '\n';
export const initialMapping = 'from-petya/kasko-success/mappings/tariff.json';
export const initialResponse = 'responses/tariff-success.json';

export const demoDocuments = {
  [initialMapping]: json({
    name: 'KASKO — успешный расчёт тарифа',
    priority: 1,
    request: {
      method: 'POST',
      urlPath: '/api/kasko/tariff',
      headers: { 'Content-Type': { contains: 'application/json' } },
      bodyPatterns: [{ matchesJsonPath: '$.vehicle' }],
    },
    response: {
      status: 200,
      headers: { 'Content-Type': 'application/json; charset=utf-8' },
      bodyFileName: 'responses/tariff-success.json',
      fixedDelayMilliseconds: 150,
    },
  }),
  'from-petya/kasko-success/mappings/auth/login.json': json({
    name: 'Авторизация',
    request: { method: 'POST', urlPath: '/api/auth/login' },
    response: {
      status: 200,
      headers: { 'Content-Type': 'application/json' },
      bodyFileName: 'responses/auth.json',
    },
  }),
  'from-petya/kasko-error/mappings/tariff.json': json({
    name: 'KASKO — ошибка расчёта',
    request: { method: 'POST', urlPath: '/api/kasko/tariff' },
    response: {
      status: 422,
      headers: { 'Content-Type': 'application/json' },
      bodyFileName: 'responses/tariff-error.json',
    },
  }),
  'osago/success/mappings/policy.json': json({
    name: 'ОСАГО — выпуск полиса',
    request: { method: 'POST', urlPath: '/api/osago/policy' },
    response: {
      status: 201,
      headers: { 'Content-Type': 'application/json' },
      bodyFileName: 'templates/policy.json',
    },
  }),
  [initialResponse]: json({
    quoteId: 'quote-demo-001',
    currency: 'RUB',
    total: 42500,
    vehicle: { make: 'Skoda', model: 'Octavia', year: 2022 },
    offers: Array.from({ length: 100 }, (_, index) => ({
      id: 'offer-' + String(index + 1).padStart(3, '0'),
      insurer: ['Альфа', 'Ренессанс', 'Согласие'][index % 3],
      premium: 42500 + index * 250,
      deductible: index % 2 === 0 ? 0 : 15000,
      risks: ['damage', 'theft', 'total_loss'],
      available: true,
      details: { repair: 'dealer', payment: 'annual', region: 'Moscow' },
    })),
  }),
  'responses/tariff-error.json': json({
    code: 'VEHICLE_NOT_SUPPORTED',
    message: 'Для выбранного автомобиля расчёт недоступен',
    errors: [{ field: 'vehicle.year', reason: 'Возраст автомобиля превышает лимит' }],
  }),
  'responses/auth.json': json({
    accessToken: 'demo-token-not-for-production',
    tokenType: 'Bearer',
    expiresIn: 3600,
    user: { id: 'demo-user', name: 'Пётр' },
  }),
  'templates/policy.json': json({
    policyNumber: 'EEE-0001234567',
    status: 'issued',
    premium: 12400,
    currency: 'RUB',
    validFrom: '2026-10-17',
    validTo: '2027-10-16',
  }),
};

export const demoRequests = [
  {
    id: 'http-001', time: '14:32:08', method: 'POST', url: '/api/kasko/tariff', status: 200,
    request: {
      method: 'POST', url: '/api/kasko/tariff',
      headers: { 'Content-Type': 'application/json', Accept: 'application/json', 'X-Correlation-Id': 'demo-quote-001' },
      body: { vehicle: { make: 'Skoda', model: 'Octavia', year: 2022, insuredValue: 1850000 }, region: 'Moscow' },
    },
    response: {
      status: 200, headers: { 'Content-Type': 'application/json; charset=utf-8', 'X-Correlation-Id': 'demo-quote-001' },
      body: JSON.parse(demoDocuments[initialResponse]),
    },
  },
  {
    id: 'http-002', time: '14:32:07', method: 'POST', url: '/api/auth/login', status: 200,
    request: {
      method: 'POST', url: '/api/auth/login',
      headers: { 'Content-Type': 'application/json', 'X-Correlation-Id': 'demo-auth-001' },
      body: { clientId: 'zeta-demo', grantType: 'client_credentials' },
    },
    response: {
      status: 200, headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' },
      body: JSON.parse(demoDocuments['responses/auth.json']),
    },
  },
  {
    id: 'http-003', time: '14:31:52', method: 'POST', url: '/api/kasko/tariff', status: 422,
    request: {
      method: 'POST', url: '/api/kasko/tariff', headers: { 'Content-Type': 'application/json' },
      body: { vehicle: { make: 'Skoda', model: 'Octavia', year: 1999 }, region: 'Moscow' },
    },
    response: {
      status: 422, headers: { 'Content-Type': 'application/json' },
      body: JSON.parse(demoDocuments['responses/tariff-error.json']),
    },
  },
  {
    id: 'http-004', time: '14:31:45', method: 'GET', url: '/api/unknown', status: 404,
    request: { method: 'GET', url: '/api/unknown', headers: { Accept: 'application/json' }, body: null },
    response: {
      status: 404, headers: { 'Content-Type': 'application/json' },
      body: { code: 'NOT_FOUND', message: 'No matching mapping', path: '/api/unknown' },
    },
  },
  {
    id: 'http-005', time: '14:30:19', method: 'POST', url: '/api/osago/policy', status: 201,
    request: {
      method: 'POST', url: '/api/osago/policy', headers: { 'Content-Type': 'application/json' },
      body: { quoteId: 'osago-demo-001', payment: { status: 'confirmed', currency: 'RUB', amount: 12400 } },
    },
    response: {
      status: 201, headers: { 'Content-Type': 'application/json', Location: '/api/osago/policy/EEE-0001234567' },
      body: JSON.parse(demoDocuments['templates/policy.json']),
    },
  },
  {
    id: 'http-006', time: '14:30:02', method: 'GET', url: '/health', status: 200,
    request: { method: 'GET', url: '/health', headers: { Accept: 'application/json' }, body: null },
    response: {
      status: 200, headers: { 'Content-Type': 'application/json', 'Cache-Control': 'no-cache' },
      body: { status: 'UP', checks: { mappings: 'UP', fileSource: 'UP' } },
    },
  },
];
