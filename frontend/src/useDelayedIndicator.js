import { useEffect, useState } from 'react';

export default function useDelayedIndicator(active) {
  const [visible, setVisible] = useState(false);

  useEffect(() => {
    if (!active) {
      setVisible(false);
      return;
    }
    const timer = setTimeout(() => setVisible(true), 250);
    return () => clearTimeout(timer);
  }, [active]);

  return active && visible;
}
