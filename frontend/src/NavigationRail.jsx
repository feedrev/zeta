import React from 'react';
import Icon from './Icons.jsx';
import { sections } from './sections.js';

export default function NavigationRail({ side, sectionId, visible, onSelect, navigationRef }) {
  const panelLabel = side === 'left' ? 'Левая панель' : 'Правая панель';

  return (
    <nav ref={navigationRef} className={`navigation-rail navigation-rail-${side}`}
      aria-label={`${panelLabel}: разделы`}>
      {sections.map((section) => (
        <button key={section.id} type="button" className="navigation-button"
          title={`${section.title} — ${panelLabel.toLowerCase()}`}
          aria-label={`${section.title} — ${panelLabel.toLowerCase()}`}
          aria-pressed={visible && sectionId === section.id}
          aria-controls={visible ? `${side}-panel` : undefined}
          onClick={() => onSelect(section.id)}>
          <Icon name={section.icon} />
        </button>
      ))}
    </nav>
  );
}
