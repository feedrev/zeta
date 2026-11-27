import React from 'react';

// SVG convention and the scenario/search shapes are reused from frontend-legacy.
const shapes = {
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
