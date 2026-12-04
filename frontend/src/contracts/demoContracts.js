// Fixed demo documents and prepared operation metadata. Nothing here parses uploaded files.
function soapFiles(projectId, folder, service, namespace, operations) {
  const base = `${projectId}/contracts/${folder}`;
  return [
    { id: base, projectId, parentId: null, type: 'folder', name: service },
    { id: `${base}/wsdl`, projectId, parentId: base, type: 'file', name: `${service}.wsdl`, format: 'XML',
      content: `<?xml version="1.0" encoding="UTF-8"?>
<wsdl:definitions xmlns:wsdl="http://schemas.xmlsoap.org/wsdl/" xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:soap="http://schemas.xmlsoap.org/wsdl/soap/" xmlns:tns="${namespace}" targetNamespace="${namespace}" name="${service}">
  <wsdl:types><xs:schema targetNamespace="${namespace}:imports"><xs:import namespace="${namespace}" schemaLocation="schemas/types.xsd" /></xs:schema></wsdl:types>
${operations.map((name) => `  <wsdl:message name="${name}Input"><wsdl:part name="parameters" element="tns:${name}" /></wsdl:message>
  <wsdl:message name="${name}Output"><wsdl:part name="parameters" element="tns:${name}Response" /></wsdl:message>`).join('\n')}
  <wsdl:portType name="${service}PortType">
${operations.map((name) => `    <wsdl:operation name="${name}"><wsdl:input message="tns:${name}Input" /><wsdl:output message="tns:${name}Output" /></wsdl:operation>`).join('\n')}
  </wsdl:portType>
  <wsdl:binding name="${service}Binding" type="tns:${service}PortType">
    <soap:binding style="document" transport="http://schemas.xmlsoap.org/soap/http" />
${operations.map((name) => `    <wsdl:operation name="${name}"><soap:operation soapAction="urn:${name}" /><wsdl:input><soap:body use="literal" /></wsdl:input><wsdl:output><soap:body use="literal" /></wsdl:output></wsdl:operation>`).join('\n')}
  </wsdl:binding>
  <wsdl:service name="${service}"><wsdl:port name="${service}Port" binding="tns:${service}Binding"><soap:address location="http://demo.invalid/soap/${folder}" /></wsdl:port></wsdl:service>
</wsdl:definitions>\n` },
    { id: `${base}/schemas`, projectId, parentId: base, type: 'folder', name: 'schemas' },
    { id: `${base}/types`, projectId, parentId: `${base}/schemas`, type: 'file', name: 'types.xsd', format: 'XML',
      content: `<?xml version="1.0" encoding="UTF-8"?>
<xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" xmlns:tns="${namespace}" targetNamespace="${namespace}" elementFormDefault="qualified">
  <xs:include schemaLocation="common.xsd" />
${operations.map((name) => `  <xs:element name="${name}"><xs:complexType><xs:sequence><xs:element name="id" type="tns:DemoId" /></xs:sequence></xs:complexType></xs:element>
  <xs:element name="${name}Response"><xs:complexType><xs:sequence><xs:element name="result" type="xs:string" /></xs:sequence></xs:complexType></xs:element>`).join('\n')}
</xs:schema>\n` },
    { id: `${base}/common`, projectId, parentId: `${base}/schemas`, type: 'file', name: 'common.xsd', format: 'XML',
      content: `<xs:schema xmlns:xs="http://www.w3.org/2001/XMLSchema" targetNamespace="${namespace}"><xs:simpleType name="DemoId"><xs:restriction base="xs:string" /></xs:simpleType></xs:schema>\n` },
  ];
}

const restFiles = [
  { id: 'shop/contracts/rest', projectId: 'shop', parentId: null, type: 'folder', name: 'REST' },
  { id: 'shop/contracts/orders', projectId: 'shop', parentId: 'shop/contracts/rest', type: 'file', name: 'orders.openapi.json', format: 'JSON', content: JSON.stringify({
    openapi: '3.0.3', info: { title: 'OrderService', version: 'demo' }, paths: {
      '/api/orders/pending': { post: { operationId: 'createPendingOrder', summary: 'Создать отложенный заказ', parameters: [{ name: 'Idempotency-Key', in: 'header', required: false, schema: { type: 'string' } }], responses: {
        '201': { description: 'Создан', content: { 'application/json': { schema: { type: 'object', properties: { orderId: { type: 'string' }, status: { type: 'string' } } } }, 'application/xml': { schema: { type: 'string' } } } },
        '409': { description: 'Товар отсутствует', content: { 'application/json': { schema: { type: 'object' } } } },
      } } },
      '/api/orders/{id}': { get: { operationId: 'getOrder', parameters: [{ name: 'id', in: 'path', required: true, schema: { type: 'string' } }, { name: 'includeItems', in: 'query', required: false, schema: { type: 'boolean' } }], responses: { '200': { description: 'Заказ', content: { 'application/json': { schema: { type: 'object' } } } } } } },
    },
  }, null, 2) + '\n' },
  { id: 'shop/contracts/preview', projectId: 'shop', parentId: 'shop/contracts/rest', type: 'file', name: 'preview.openapi.yaml', format: 'YAML', content: 'openapi: 3.0.3\ninfo:\n  title: OrderPreviewService\n  version: demo\npaths:\n  /api/orders/pending:\n    post:\n      operationId: previewPendingOrder\n      summary: Предварительная проверка заказа\n      responses:\n        "200":\n          description: Предпросмотр\n          content:\n            application/json:\n              schema:\n                type: object\n' },
  { id: 'payments/contracts/rest', projectId: 'payments', parentId: null, type: 'folder', name: 'REST' },
  { id: 'payments/contracts/payments', projectId: 'payments', parentId: 'payments/contracts/rest', type: 'file', name: 'payments.openapi.json', format: 'JSON', content: JSON.stringify({
    openapi: '3.0.3', info: { title: 'PaymentService', version: 'demo' }, paths: {
      '/api/payments/retry': { post: { operationId: 'retryPayment', responses: { '202': { description: 'Принят', content: { 'application/json': { schema: { type: 'object' } } } }, '503': { description: 'Банк недоступен', content: { 'application/json': { schema: { type: 'object' } } } } } } },
    },
  }, null, 2) + '\n' },
  { id: 'payments/contracts/status', projectId: 'payments', parentId: 'payments/contracts/rest', type: 'file', name: 'status.openapi.yaml', format: 'YAML', content: 'openapi: 3.0.3\ninfo:\n  title: PaymentStatusService\n  version: demo\npaths:\n  /api/payments/{id}:\n    get:\n      operationId: getPayment\n      parameters:\n        - name: id\n          in: path\n          required: true\n          schema:\n            type: string\n      responses:\n        "200":\n          description: Статус платежа\n          content:\n            application/json:\n              schema:\n                type: object\n' },
  { id: 'delivery/contracts/rest', projectId: 'delivery', parentId: null, type: 'folder', name: 'REST' },
  { id: 'delivery/contracts/shipments', projectId: 'delivery', parentId: 'delivery/contracts/rest', type: 'file', name: 'shipments.openapi.yaml', format: 'YAML', content: 'openapi: 3.0.3\ninfo:\n  title: ShipmentService\n  version: demo\npaths:\n  /api/shipments/{id}:\n    get:\n      operationId: getShipment\n      parameters:\n        - name: id\n          in: path\n          required: true\n          schema:\n            type: string\n      responses:\n        "200":\n          description: Доставка\n          content:\n            application/json:\n              schema:\n                type: object\n' },
  { id: 'delivery/contracts/pickup', projectId: 'delivery', parentId: 'delivery/contracts/rest', type: 'file', name: 'pickup.openapi.json', format: 'JSON', content: JSON.stringify({
    openapi: '3.0.3', info: { title: 'PickupService', version: 'demo' }, paths: {
      '/api/pickup/{id}': { get: { operationId: 'getPickupPoint', responses: { '200': { description: 'Пункт самовывоза', content: { 'application/json': { schema: { type: 'object' } } } } } } },
    },
  }, null, 2) + '\n' },
];

export function createDemoContracts() {
  const entries = [...restFiles,
    ...soapFiles('shop', 'customer', 'CustomerService', 'urn:customer', ['GetCustomer', 'SearchCustomer']),
    ...soapFiles('payments', 'accounts', 'AccountService', 'urn:bank', ['GetBalance']),
    ...soapFiles('delivery', 'delivery', 'DeliveryService', 'urn:delivery', ['GetDelivery']),
  ];
  return Object.fromEntries(entries.map((entry) => [entry.id, entry]));
}

// Examples are fixed literals; the Generate action only selects one of them.
export const demoOperations = [
  { id: 'shop/create-order', projectId: 'shop', protocol: 'REST', service: 'OrderService', name: 'createPendingOrder', summary: 'Создать отложенный заказ', sourceIds: ['shop/contracts/orders'], method: 'POST', path: '/api/orders/pending', demoUrls: ['/api/orders/pending'],
    parameters: [{ name: 'Idempotency-Key', in: 'header', type: 'string', required: false }],
    responses: [
      { id: 'created-json', status: 201, mediaType: 'application/json', description: 'Заказ создан', example: '{\n  "orderId": "ORD-GENERATED",\n  "status": "pending"\n}\n' },
      { id: 'created-xml', status: 201, mediaType: 'application/xml', description: 'Заказ создан в XML', example: '<OrderResponse>\n  <orderId>ORD-GENERATED</orderId>\n  <status>pending</status>\n</OrderResponse>\n' },
      { id: 'stock-conflict', status: 409, mediaType: 'application/json', description: 'Нет товара', example: '{\n  "code": "OUT_OF_STOCK",\n  "available": 0\n}\n' },
    ] },
  { id: 'shop/preview-order', projectId: 'shop', protocol: 'REST', service: 'OrderPreviewService', name: 'previewPendingOrder', summary: 'Предварительная проверка заказа', sourceIds: ['shop/contracts/preview'], method: 'POST', path: '/api/orders/pending', demoUrls: ['/api/orders/pending'], parameters: [],
    responses: [{ id: 'preview-json', status: 200, mediaType: 'application/json', description: 'Предпросмотр', example: '{\n  "canCreate": true,\n  "total": 2400\n}\n' }] },
  { id: 'shop/get-order', projectId: 'shop', protocol: 'REST', service: 'OrderService', name: 'getOrder', summary: 'Получить заказ по id', sourceIds: ['shop/contracts/orders'], method: 'GET', path: '/api/orders/{id}', demoUrls: ['/api/orders/ORD-1042'],
    parameters: [{ name: 'id', in: 'path', type: 'string', required: true }, { name: 'includeItems', in: 'query', type: 'boolean', required: false }],
    responses: [{ id: 'order-json', status: 200, mediaType: 'application/json', description: 'Заказ', example: '{\n  "orderId": "ORD-1042",\n  "items": []\n}\n' }] },
  { id: 'shop/get-customer', projectId: 'shop', protocol: 'SOAP', service: 'CustomerService', name: 'GetCustomer', summary: 'Прочитать карточку покупателя', sourceIds: ['shop/contracts/customer/wsdl', 'shop/contracts/customer/types', 'shop/contracts/customer/common'], soapAction: 'urn:GetCustomer', endpoint: '/soap/customer',
    request: { element: '{urn:customer}GetCustomer', fields: ['id: DemoId (string)'] },
    response: { element: '{urn:customer}GetCustomerResponse', fields: ['result: string'], example: '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/" xmlns:c="urn:customer">\n  <soap:Body>\n    <c:GetCustomerResponse><c:result>Анна, DEMO-42</c:result></c:GetCustomerResponse>\n  </soap:Body>\n</soap:Envelope>\n' } },
  { id: 'shop/search-customer', projectId: 'shop', protocol: 'SOAP', service: 'CustomerService', name: 'SearchCustomer', summary: 'Поиск покупателя — демонстрация ошибки генерации', sourceIds: ['shop/contracts/customer/wsdl', 'shop/contracts/customer/types', 'shop/contracts/customer/common'], soapAction: 'urn:SearchCustomer', endpoint: '/soap/customer',
    request: { element: '{urn:customer}SearchCustomer', fields: ['id: DemoId (string)'] },
    response: { element: '{urn:customer}SearchCustomerResponse', fields: ['result: string'], generationError: 'Демонстрационная генерация SearchCustomer завершилась неудачей: для этой операции не подготовлен пример. Выберите другую операцию или обратитесь к внешнему Assistant.' } },
  { id: 'payments/retry', projectId: 'payments', protocol: 'REST', service: 'PaymentService', name: 'retryPayment', summary: 'Повторить платёж', sourceIds: ['payments/contracts/payments'], method: 'POST', path: '/api/payments/retry', demoUrls: ['/api/payments/retry'], parameters: [],
    responses: [
      { id: 'accepted-json', status: 202, mediaType: 'application/json', description: 'Принято в обработку', example: '{\n  "paymentId": "PAY-RETRY",\n  "status": "processing"\n}\n' },
      { id: 'unavailable-json', status: 503, mediaType: 'application/json', description: 'Банк недоступен', example: '{\n  "code": "BANK_UNAVAILABLE",\n  "retryAfter": 30\n}\n' },
    ] },
  { id: 'payments/status', projectId: 'payments', protocol: 'REST', service: 'PaymentStatusService', name: 'getPayment', summary: 'Статус платежа', sourceIds: ['payments/contracts/status'], method: 'GET', path: '/api/payments/{id}', demoUrls: ['/api/payments/PAY-120'], parameters: [{ name: 'id', in: 'path', type: 'string', required: true }],
    responses: [{ id: 'status-json', status: 200, mediaType: 'application/json', description: 'Статус', example: '{\n  "paymentId": "PAY-120",\n  "status": "completed"\n}\n' }] },
  { id: 'payments/balance', projectId: 'payments', protocol: 'SOAP', service: 'AccountService', name: 'GetBalance', summary: 'Прочитать остаток', sourceIds: ['payments/contracts/accounts/wsdl', 'payments/contracts/accounts/types', 'payments/contracts/accounts/common'], soapAction: 'urn:GetBalance', endpoint: '/soap/accounts',
    request: { element: '{urn:bank}GetBalance', fields: ['id: DemoId (string)'] }, response: { element: '{urn:bank}GetBalanceResponse', fields: ['result: string'], example: '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/" xmlns:b="urn:bank">\n  <soap:Body><b:GetBalanceResponse><b:result>12500.00 RUB</b:result></b:GetBalanceResponse></soap:Body>\n</soap:Envelope>\n' } },
  { id: 'delivery/status', projectId: 'delivery', protocol: 'REST', service: 'ShipmentService', name: 'getShipment', summary: 'Статус доставки', sourceIds: ['delivery/contracts/shipments'], method: 'GET', path: '/api/shipments/{id}', demoUrls: ['/api/shipments/SHIP-22'], parameters: [{ name: 'id', in: 'path', type: 'string', required: true }],
    responses: [{ id: 'shipment-json', status: 200, mediaType: 'application/json', description: 'Доставка', example: '{\n  "shipmentId": "SHIP-22",\n  "status": "in_transit"\n}\n' }] },
  { id: 'delivery/pickup', projectId: 'delivery', protocol: 'REST', service: 'PickupService', name: 'getPickupPoint', summary: 'Пункт самовывоза', sourceIds: ['delivery/contracts/pickup'], method: 'GET', path: '/api/pickup/{id}', demoUrls: ['/api/pickup/DEMO-01'], parameters: [{ name: 'id', in: 'path', type: 'string', required: true }],
    responses: [{ id: 'pickup-json', status: 200, mediaType: 'application/json', description: 'Адрес пункта', example: '{\n  "pointId": "DEMO-01",\n  "address": "Демо-улица, 1"\n}\n' }] },
  { id: 'delivery/soap-status', projectId: 'delivery', protocol: 'SOAP', service: 'DeliveryService', name: 'GetDelivery', summary: 'Карточка доставки SOAP', sourceIds: ['delivery/contracts/delivery/wsdl', 'delivery/contracts/delivery/types', 'delivery/contracts/delivery/common'], soapAction: 'urn:GetDelivery', endpoint: '/soap/delivery',
    request: { element: '{urn:delivery}GetDelivery', fields: ['id: DemoId (string)'] }, response: { element: '{urn:delivery}GetDeliveryResponse', fields: ['result: string'], example: '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/" xmlns:d="urn:delivery">\n  <soap:Body><d:GetDeliveryResponse><d:result>Курьер назначен</d:result></d:GetDeliveryResponse></soap:Body>\n</soap:Envelope>\n' } },
];
