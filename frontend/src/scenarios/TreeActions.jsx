import React, { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import Icon from '../Icons.jsx';

export default function TreeActions({ panel, field, address, damaged, children }) {
  const [menu, setMenu] = useState(null);
  const popup = useRef(null);
  const trigger = useRef(null);
  const label = field ? 'Действия для «' + address[field] + '»' : 'Действия в корне проекта';
  const disabled = panel.busy;

  useEffect(() => {
    if (!menu) return;
    if (disabled) {
      setMenu(null);
      return;
    }
    popup.current.querySelector('button')?.focus();
    function outside(event) {
      if (!popup.current?.contains(event.target) && !trigger.current?.contains(event.target)) setMenu(null);
    }
    function escape(event) {
      if (event.key === 'Escape') {
        setMenu(null);
        trigger.current?.focus();
      }
    }
    document.addEventListener('pointerdown', outside);
    document.addEventListener('focusin', outside);
    document.addEventListener('keydown', escape);
    return () => {
      document.removeEventListener('pointerdown', outside);
      document.removeEventListener('focusin', outside);
      document.removeEventListener('keydown', escape);
    };
  }, [menu, disabled]);

  function open(event) {
    event.preventDefault();
    if (disabled) return;
    const rect = trigger.current.getBoundingClientRect();
    const mouse = event.type === 'contextmenu';
    setMenu({
      left: Math.max(4, Math.min(mouse ? event.clientX : rect.left, window.innerWidth - 224)),
      top: Math.max(4, Math.min(mouse ? event.clientY : rect.bottom, window.innerHeight - 246)),
    });
  }

  function item(title, operation, target = field, parent = address) {
    return (
      <button type="button" onClick={() => {
        setMenu(null);
        trigger.current?.focus();
        panel.changeItem(operation, target, parent);
      }}>{title}</button>
    );
  }

  const source = panel.clipboard?.field;
  const pasteScenario = source === 'scenario' || source === 'scenarioGroup';
  const pasteStub = source === 'stub' || source === 'stubGroup';
  const stubParent = field === 'scenario' ? { ...address, stubGroup: '' } : address;
  return (
    <div className="tree-action-row" onContextMenu={open}>
      {children}
      <button type="button" className="icon-button tree-trigger" ref={trigger}
        title={label} aria-label={label} aria-expanded={Boolean(menu)} disabled={disabled}
        onClick={menu ? () => setMenu(null) : open}>
        {field ? '⋯' : <Icon name="plus" />}
      </button>
      {menu && createPortal(
        <div className="tree-context-menu" ref={popup} style={menu} role="group" aria-label={label}>
          {(!field || field === 'scenarioGroup') && <>
            {item('Создать сценарий', 'create', 'scenario')}
            {item('Создать группу сценариев', 'create', 'scenarioGroup')}
            {pasteScenario && item('Вставить', 'paste')}
          </>}
          {!damaged && (field === 'scenario' || field === 'stubGroup') && <>
            {item('Создать заглушку', 'create', 'stub', stubParent)}
            {item('Создать группу заглушек', 'create', 'stubGroup', stubParent)}
            {pasteStub && item('Вставить', 'paste', field, stubParent)}
          </>}
          {field && item('Копировать', 'copy')}
          {field && item('Вырезать', 'move')}
          {field && item('Переименовать', 'rename')}
          {field && item('Удалить', 'delete')}
        </div>, document.body)}
    </div>
  );
}
