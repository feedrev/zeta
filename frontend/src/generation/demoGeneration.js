// Selecting fixture text is the entire demo "generator"; no schema parsing or validation.
export function generateDemoResponse(operation, variantId) {
  if (!operation) return { error: 'Выбранная операция больше недоступна.' };
  const response = operation.protocol === 'REST'
    ? operation.responses.find((item) => item.id === variantId) : operation.response;
  if (!response) return { error: 'Выберите вариант ответа.' };
  if (response.generationError) return { error: response.generationError };
  if (typeof response.example !== 'string') return { error: 'Для этого ответа не подготовлен демонстрационный пример.' };
  const variant = operation.protocol === 'REST' ? `${response.status} ${response.mediaType}` : 'SOAP response';
  const format = operation.protocol === 'SOAP' || response.mediaType?.includes('xml') ? 'XML' : 'JSON';
  return { name: `${operation.service} / ${operation.name} · ${variant}`, variant, format,
    comment: `Демонстрационный результат ${operation.service}.${operation.name}. Не проверен по контракту.`,
    content: response.example };
}
