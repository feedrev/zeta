import React from 'react';

// SVG convention and the scenario/search shapes are reused from frontend-legacy.
const shapes = {
  copy: <><path d="M5 2h8v9H5zM2 5v9h8" /></>,
  copyStub: <><path d="M5 2h8v9H5zM2 5v9h8" /><path d="M7 5h4M7 8h4" /></>,
  paste: <><path d="M5 3H3v11h10V3h-2M5 2h6v3H5zM5 8h6M5 11h4" /></>,
  plus: <path d="M8 2.5v11M2.5 8h11" />,
  newFolder: <><path d="M1.5 4.5V3h5l2 2h6v8h-13z" /><path d="M8 7v4M6 9h4" /></>,
  rename: <><path d="m4 10 7-7 2 2-7 7-3 1zM9 5l2 2M2 14h12" /></>,
  delete: <><path d="M2.5 4h11M6 4V2h4v2M4 4l1 10h6l1-10M7 7v4M9 7v4" /></>,
  collapseUp: <><path d="M2 3h12M4 11l4-4 4 4" /></>,
  collapseDown: <><path d="M2 13h12M4 5l4 4 4-4" /></>,
  expandUp: <><path d="M2 2h12v12H2zM2 7h12M5 5l3-2 3 2" /></>,
  expandDown: <><path d="M2 2h12v12H2zM2 9h12M5 11l3 2 3-2" /></>,
  folder: <path d="M1.5 4.5V3h5l2 2h6v8h-13z" />,
  chevron: <path d="m6 3.5 4.5 4.5L6 12.5" />,
  mapping: <><path d="M3 1.5h6l4 4v9H3zM9 1.5v4h4" /><path d="M6.5 7H6v2l-1 .5 1 .5v2h.5M9.5 7h.5v2l1 .5-1 .5v2h-.5" /></>,
  file: <><path d="M3 1.5h6l4 4v9H3zM9 1.5v4h4" /><path d="M5.5 8h5M5.5 10.5h5" /></>,
  save: <><path d="M2.5 2.5h9l2 2v9h-11z" /><path d="M5 2.5v4h6v-4M5 13.5V9h6v4.5" /></>,
  close: <path d="m4 4 8 8M12 4l-8 8" />,
  scenario: <><path d="M1.5 4.5V3h5l2 2h6v8h-13z" /><path d="m8 6 2.5 2.5L8 11 5.5 8.5z" /></>,
  responses: <><path d="M5 2h8v9H5zM2 5v9h8" /><path d="M7 5h4M7 8h3" /></>,
  contracts: <><path d="M3 1.5h6l4 4v9H3zM9 1.5v4h4" /><path d="m6.5 8-1 1.5 1 1.5M9.5 8l1 1.5-1 1.5" /></>,
  search: <><circle cx="7" cy="7" r="4.5" /><path d="m10.5 10.5 3 3" /></>,
  journal: <><path d="M3 2h10v12H3zM6 5h5M6 8h5M6 11h5" /><path d="M4.5 5h0M4.5 8h0M4.5 11h0" /></>,
  hideLeft: <><path d="M2 2h12v12H2zM5 2v12" /><path d="m10 5-3 3 3 3" /></>,
  hideRight: <><path d="M2 2h12v12H2zM11 2v12" /><path d="m6 5 3 3-3 3" /></>,
};

export default function Icon({ name }) {
  return (
    <svg className="icon" viewBox="0 0 16 16" aria-hidden="true" focusable="false">
      {shapes[name]}
    </svg>
  );
}
