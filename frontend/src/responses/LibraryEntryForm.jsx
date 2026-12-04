import React from 'react';

export default function LibraryEntryForm({ form, destination, onChange, onSubmit, onCancel }) {
  return (
    <form className="library-entry-form" onSubmit={(event) => { event.preventDefault(); onSubmit(); }}>
      <span className="form-destination" title={destination}>Папка: {destination}</span>
      <label>
        <span>{form.mode === 'rename' ? 'Новое название' : form.type === 'folder' ? 'Новая папка' : form.type === 'file' ? 'Новый файл' : 'Новый пример'}</span>
        <input autoFocus required placeholder={form.type === 'file' ? 'Имя файла с расширением' : undefined} value={form.name} aria-label="Название объекта библиотеки"
          onChange={(event) => onChange({ ...form, name: event.target.value })} />
      </label>
      {form.mode === 'create' && form.type === 'example' && <label>
        <span>Формат</span><select value={form.format} onChange={(event) => onChange({ ...form, format: event.target.value })}>
          <option value="JSON">JSON</option><option value="XML">XML</option>
        </select>
      </label>}
      <button type="submit" className="compact-button">{form.mode === 'rename' ? 'Переименовать' : 'Создать'}</button>
      <button type="button" className="compact-button" onClick={onCancel}>Отмена</button>
    </form>
  );
}
