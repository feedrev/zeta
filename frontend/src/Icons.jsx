import React from 'react';

const shapes = {
  search: <><circle cx="7" cy="7" r="4.5" /><path d="m10.5 10.5 3 3" /></>,
  arrowUp: <path d="M8 13V3M4 7l4-4 4 4" />,
  arrowDown: <path d="M8 3v10M4 9l4 4 4-4" />,
  refresh: <path d="M13.5 7A5.5 5.5 0 1 0 13 11M13.5 2.5V7H9" />,
  save: <><path d="M2.5 2.5h9l2 2v9h-11z" /><path d="M5 2.5v4h6v-4M5 13.5V9h6v4.5" /></>,
  folder: <path d="M1.5 4.5V3h5l2 2h6v8h-13z" />,
  scenario: <><path d="M1.5 4.5V3h5l2 2h6v8h-13z" /><path d="m8 6 2.5 2.5L8 11 5.5 8.5z" /></>,
  json: <><path d="M3 1.5h6l4 4v9H3zM9 1.5v4h4" /><path d="M6.5 7H6v2l-1 .5 1 .5v2h.5M9.5 7h.5v2l1 .5-1 .5v2h-.5" /></>,
  file: <><path d="M3 1.5h6l4 4v9H3zM9 1.5v4h4" /><path d="M5.5 8h5M5.5 10.5h5" /></>,
  chevron: <path d="m6 3.5 4.5 4.5L6 12.5" />,
  more: <><circle cx="3" cy="8" r=".6" /><circle cx="8" cy="8" r=".6" /><circle cx="13" cy="8" r=".6" /></>,
  plus: <path d="M8 2.5v11M2.5 8h11" />,
  close: <path d="m4 4 8 8M12 4l-8 8" />,
  check: <path d="m3 8 3.5 3.5L13 4" />,
  navigate: <path d="M4 12 12 4M4 4h8v8" />,
};

export default function Icon({ name }) {
  return <svg className="icon" viewBox="0 0 16 16" aria-hidden="true" focusable="false">{shapes[name]}</svg>;
}
