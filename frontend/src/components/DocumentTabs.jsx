import React from 'react';
import Icon from '../Icons.jsx';

// The same compact tabs and keyboard navigation serve scenarios and response examples.
export default function DocumentTabs({ tabs, activeId, editorId, label, onSelect, onClose }) {
  const select = (event, index) => {
    const buttons = event.currentTarget.closest('[role="tablist"]').querySelectorAll('[role="tab"]');
    onSelect(tabs[index].id);
    buttons[index]?.focus();
  };
  return (
    <div className="scenario-tabs" role="tablist" aria-label={label}>
      {tabs.map((tab, index) => (
        <div className={`scenario-tab${activeId === tab.id ? ' is-active' : ''}`} role="presentation" key={tab.id}>
          <button type="button" role="tab" id={`${editorId}-tab-${encodeURIComponent(tab.id)}`}
            aria-selected={activeId === tab.id} aria-controls={editorId}
            aria-label={`${tab.label}${tab.dirty ? ' · Несохранённые изменения' : ''}`}
            tabIndex={activeId === tab.id || !activeId && index === 0 ? 0 : -1} title={tab.title}
            onClick={() => onSelect(tab.id)} onKeyDown={(event) => {
              const next = event.key === 'ArrowRight' ? (index + 1) % tabs.length
                : event.key === 'ArrowLeft' ? (index + tabs.length - 1) % tabs.length
                : event.key === 'Home' ? 0 : event.key === 'End' ? tabs.length - 1 : null;
              if (next !== null) { event.preventDefault(); select(event, next); }
            }}>
            <Icon name={tab.icon ?? 'file'} /><span className="tab-label">{tab.label}</span>
            {tab.dirty && <span className="dirty-dot" aria-hidden="true">●</span>}
          </button>
          <button type="button" className="icon-button tab-close" title="Закрыть вкладку"
            aria-label={`Закрыть ${tab.label}`} onClick={() => onClose(tab.id)}><Icon name="close" /></button>
        </div>
      ))}
    </div>
  );
}
