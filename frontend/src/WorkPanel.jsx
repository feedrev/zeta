import React from 'react';
import Icon from './Icons.jsx';
import SectionContent from './SectionContent.jsx';
import { sections } from './sections.js';

export default function WorkPanel({ side, sectionId, canHide, onHide, children }) {
  const section = sections.find((item) => item.id === sectionId);
  const panelLabel = side === 'left' ? 'Левая панель' : 'Правая панель';
  const hideLabel = side === 'left' ? 'Скрыть левую панель' : 'Скрыть правую панель';

  return (
    <section id={`${side}-panel`} className="work-panel"
      aria-label={`${panelLabel}: ${section.title}`}>
      <header className="panel-header">
        <h1>{section.title}</h1>
        <button type="button" className="icon-button" disabled={!canHide}
          title={canHide ? hideLabel : 'Нельзя скрыть единственную рабочую панель'}
          aria-label={hideLabel} onClick={onHide}>
          <Icon name={side === 'left' ? 'hideLeft' : 'hideRight'} />
        </button>
      </header>
      {React.Children.toArray(children).length ? children : <SectionContent title={section.title} />}
    </section>
  );
}
