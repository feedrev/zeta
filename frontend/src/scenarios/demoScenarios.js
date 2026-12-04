// Small, fixed fixtures: no WireMock execution or mapping validation is simulated.
function stub({ id, name, url, method = 'GET', body, soapAction, status = 200 }) {
  const format = soapAction ? 'XML' : 'JSON';
  const responseFile = `${id}.${format.toLowerCase()}`;
  return {
    id, name, method, url, protocol: soapAction ? 'SOAP' : 'REST', responseFile, format,
    mapping: JSON.stringify({
      request: {
        method, urlPath: url,
        ...(soapAction ? { headers: { SOAPAction: { equalTo: soapAction } } } : {}),
      },
      response: {
        status,
        headers: { 'Content-Type': soapAction ? 'text/xml; charset=utf-8' : 'application/json' },
        bodyFileName: responseFile,
      },
    }, null, 2) + '\n',
    response: (soapAction ? body : JSON.stringify(body, null, 2)) + '\n',
  };
}

export const demoProjects = [
  {
    id: 'shop', name: 'Магазин', tree: [
      { id: 'orders', name: 'Оформление заказа', children: [
        { id: 'order-success', name: 'Успешный заказ', stubs: [
          stub({ id: 'cart', name: 'Корзина', url: '/api/cart', body: { items: [{ sku: 'BK-101', quantity: 2 }], total: 2400 } }),
          stub({ id: 'create-order', name: 'Создание заказа', method: 'POST', url: '/api/orders', status: 201, body: { orderId: 'ORD-1042', status: 'created' } }),
          stub({ id: 'customer', name: 'Профиль покупателя', method: 'POST', url: '/soap/customer', soapAction: 'urn:GetCustomer', body: '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/" xmlns:c="urn:customer">\n  <soap:Body>\n    <c:GetCustomerResponse>\n      <c:id>42</c:id>\n      <c:name>Демо-покупатель</c:name>\n    </c:GetCustomerResponse>\n  </soap:Body>\n</soap:Envelope>' }),
        ] },
        { id: 'order-errors', name: 'Ошибки', children: [
          { id: 'out-of-stock', name: 'Товар закончился', stubs: [
            stub({ id: 'stock-error', name: 'Недостаточно товара', method: 'POST', url: '/api/orders', status: 409, body: { code: 'OUT_OF_STOCK', sku: 'BK-101', available: 0 } }),
          ] },
          { id: 'empty-order', name: 'Новый пустой сценарий', stubs: [] },
        ] },
      ] },
      { id: 'catalog', name: 'Каталог', children: [
        { id: 'browse-products', name: 'Просмотр каталога', stubs: [
          stub({ id: 'products', name: 'Список товаров', url: '/api/products', body: { products: [{ sku: 'BK-101', name: 'Книга', price: 1200 }] } }),
          stub({ id: 'categories', name: 'Категории', url: '/api/categories', body: { categories: ['Книги', 'Спорт'] } }),
        ] },
      ] },
    ],
  },
  {
    id: 'payments', name: 'Платежи', tree: [
      { id: 'card-payments', name: 'Банковские карты', children: [
        { id: 'payment-success', name: 'Успешная оплата', stubs: [
          stub({ id: 'authorize', name: 'Авторизация платежа', method: 'POST', url: '/api/payments', body: { paymentId: 'PAY-120', status: 'authorized', amount: 2400 } }),
          stub({ id: 'payment-status', name: 'Статус платежа', url: '/api/payments/PAY-120', body: { paymentId: 'PAY-120', status: 'completed' } }),
        ] },
        { id: 'bank-errors', name: 'Отказы банка', children: [
          { id: 'payment-declined', name: 'Недостаточно средств', stubs: [
            stub({ id: 'decline', name: 'Отказ в авторизации', method: 'POST', url: '/api/payments', status: 422, body: { code: 'INSUFFICIENT_FUNDS', message: 'Недостаточно средств' } }),
          ] },
        ] },
      ] },
      { id: 'bank-soap', name: 'SOAP-шлюз', children: [
        { id: 'account-balance', name: 'Остаток по счёту', stubs: [
          stub({ id: 'balance', name: 'Проверка остатка', method: 'POST', url: '/soap/accounts', soapAction: 'urn:GetBalance', body: '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/" xmlns:b="urn:bank">\n  <soap:Body>\n    <b:GetBalanceResponse>\n      <b:account>DEMO-001</b:account>\n      <b:balance currency="RUB">12500.00</b:balance>\n    </b:GetBalanceResponse>\n  </soap:Body>\n</soap:Envelope>' }),
        ] },
      ] },
    ],
  },
  {
    id: 'delivery', name: 'Доставка', tree: [
      { id: 'courier', name: 'Курьерская доставка', children: [
        { id: 'courier-status', name: 'Заказ в пути', stubs: [
          stub({ id: 'tracking', name: 'Отслеживание', url: '/api/shipments/SHIP-22', body: { shipmentId: 'SHIP-22', status: 'in_transit', eta: '2026-12-01' } }),
        ] },
        { id: 'courier-drafts', name: 'Заготовки', children: [
          { id: 'delivery-empty', name: 'Самовывоз — пустой', stubs: [] },
        ] },
      ] },
    ],
  },
];

export function scenariosIn(nodes) {
  return nodes.flatMap((node) => node.children ? scenariosIn(node.children) : [node]);
}

export function documentId(projectId, scenarioId, stubId, kind) {
  return `${projectId}/${scenarioId}/${stubId}/${kind}`;
}

export const demoDocuments = Object.fromEntries(demoProjects.flatMap((project) =>
  scenariosIn(project.tree).flatMap((scenario) => scenario.stubs.flatMap((item) =>
    ['mapping', 'response'].map((kind) => {
      const id = documentId(project.id, scenario.id, item.id, kind);
      return [id, {
        id, projectId: project.id, scenarioId: scenario.id, scenarioName: scenario.name,
        stubId: item.id, stubName: item.name, kind,
        label: kind === 'mapping' ? 'Mapping' : 'Ответ',
        fileName: kind === 'mapping' ? `${item.id}.mapping.json` : item.responseFile,
        format: kind === 'mapping' ? 'JSON' : item.format,
        initialContent: item[kind],
      }];
    }),
  )),
));

export function createSavedDocuments() {
  return Object.fromEntries(Object.values(demoDocuments).map((doc) => [doc.id, doc.initialContent]));
}

export function activateDemoScenario(project, scenarioId, savedDocuments, documents = demoDocuments) {
  const scenario = scenariosIn(project.tree).find((item) => item.id === scenarioId);
  return {
    projectId: project.id, projectName: project.name, scenarioId, name: scenario.name,
    // Strings are copied from the saved data, independently of either panel's drafts.
    documents: Object.fromEntries(Object.values(documents)
      .filter((doc) => doc.projectId === project.id && doc.scenarioId === scenarioId)
      .map((doc) => [doc.id, savedDocuments[doc.id]])),
  };
}
