'use strict';

require('dotenv').config();

const express = require('express');
const cors = require('cors');
const helmet = require('helmet');

const chatRoute = require('./api/chat-route');

const app = express();
const PORT = process.env.PORT || 3000;

app.use(helmet());
app.use(cors());
app.use(express.json({ limit: '1mb' }));

app.get('/', (req, res) => {
  res.json({
    name: 'LIRA AI',
    status: 'online',
    message: 'Hola, soy Lira. Mi sistema está iniciado.'
  });
});

app.get('/health', (req, res) => {
  res.json({
    status: 'ok',
    service: 'lira-assistant'
  });
});

// Ruta de conversación de Lira.
app.use('/api', chatRoute);

app.listen(PORT, '0.0.0.0', () => {
  console.log(`LIRA AI activa en el puerto ${PORT}`);
});
