import React from 'react';
import { createRoot } from 'react-dom/client';
import App from './App.jsx';
import './styles.css';
import { setupTV } from './lib/tvnav.js';

setupTV();

createRoot(document.getElementById('root')).render(<App />);
