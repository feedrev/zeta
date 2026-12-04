export function createDemoLibrary() {
  const entries = [
    { id: 'shop/library/orders', projectId: 'shop', parentId: null, type: 'folder', name: 'Заказы' },
    { id: 'shop/library/errors', projectId: 'shop', parentId: 'shop/library/orders', type: 'folder', name: 'Ошибки' },
    { id: 'shop/library/order-created', projectId: 'shop', parentId: 'shop/library/orders', type: 'example', name: 'Заказ создан', format: 'JSON', comment: 'Базовый ответ для успешного оформления заказа.', content: '{\n  "orderId": "ORD-DEMO",\n  "status": "created"\n}\n' },
    { id: 'shop/library/stock-error', projectId: 'shop', parentId: 'shop/library/errors', type: 'example', name: 'Нет в наличии', format: 'JSON', comment: 'Проверка сообщения об отсутствии товара.\nКейс DEMO-17.', content: '{\n  "code": "OUT_OF_STOCK",\n  "available": 0\n}\n' },
    { id: 'shop/library/customer', projectId: 'shop', parentId: null, type: 'example', name: 'Покупатель SOAP', format: 'XML', comment: '', content: '<soap:Envelope xmlns:soap="http://schemas.xmlsoap.org/soap/envelope/" xmlns:c="urn:customer">\n  <soap:Body>\n    <c:GetCustomerResponse><c:id>99</c:id><c:name>Анна</c:name></c:GetCustomerResponse>\n  </soap:Body>\n</soap:Envelope>\n' },
    { id: 'payments/library/bank', projectId: 'payments', parentId: null, type: 'folder', name: 'Банк' },
    { id: 'payments/library/accounts', projectId: 'payments', parentId: 'payments/library/bank', type: 'folder', name: 'Счета' },
    { id: 'payments/library/balance', projectId: 'payments', parentId: 'payments/library/accounts', type: 'example', name: 'Положительный остаток', format: 'XML', comment: 'Остаток в рублях для SOAP-шлюза.', content: '<b:GetBalanceResponse xmlns:b="urn:bank">\n  <b:account>DEMO-002</b:account>\n  <b:balance currency="RUB">8300.00</b:balance>\n</b:GetBalanceResponse>\n' },
    { id: 'payments/library/decline', projectId: 'payments', parentId: null, type: 'example', name: 'Карта отклонена', format: 'JSON', comment: '', content: '{\n  "code": "CARD_DECLINED",\n  "retryAllowed": false\n}\n' },
    { id: 'delivery/library/courier', projectId: 'delivery', parentId: null, type: 'folder', name: 'Курьер' },
    { id: 'delivery/library/status', projectId: 'delivery', parentId: 'delivery/library/courier', type: 'folder', name: 'Статусы' },
    { id: 'delivery/library/in-transit', projectId: 'delivery', parentId: 'delivery/library/status', type: 'example', name: 'В пути', format: 'JSON', comment: 'Доставка ожидается завтра.', content: '{\n  "shipmentId": "SHIP-DEMO",\n  "status": "in_transit"\n}\n' },
    { id: 'delivery/library/pickup', projectId: 'delivery', parentId: null, type: 'example', name: 'Самовывоз', format: 'XML', comment: '', content: '<PickupResponse>\n  <point>DEMO-01</point>\n  <ready>true</ready>\n</PickupResponse>\n' },
  ];
  return Object.fromEntries(entries.map((entry) => [entry.id, entry]));
}
