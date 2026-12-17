import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from '@/App';
import { chooseLanguage } from '@/lib/i18n';
import './index.css';

// the browser's language until the settings tell the one chosen on General (F48)
chooseLanguage(null);

createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App />
  </StrictMode>,
);
