'use strict';

require('dotenv').config();

const express = require('express');
const cors = require('cors');
const helmet = require('helmet');
const path = require('path');

const chatRoute = require('./api/chat-route');
const { apiLimiter } = require('./api/rate-limit');
const { readConfig } = require('./api/config');

const app = express();
const config = readConfig();

app.set('trust proxy', 1);

app.use(helmet({
  contentSecurityPolicy: {
    directives: {
      defaultSrc: ["'self'"],
      scriptSrc: ["'self'", "'unsafe-inline'", 'https://www.gstatic.com'],
      styleSrc: ["'self'", "'unsafe-inline'"],
      connectSrc: [
        "'self'",
        'https://identitytoolkit.googleapis.com',
        'https://securetoken.googleapis.com',
        'https://*.googleapis.com'
      ],
      frameSrc: ["'self'", 'https://chat-d199b.firebaseapp.com'],
      imgSrc: ["'self'", 'data:', 'https:'],
      fontSrc: ["'self'", 'data:']
    }
  }
}));

app.use(cors());
app.use(express.json({ limit: '1mb' }));

// Mostrar la interfaz web de LIRA.
app.use(express.static(path.join(__dirname, 'public')));

// Protección general contra solicitudes excesivas.
app.use('/api', apiLimiter);

// Estado general del servicio.
app.get('/', (req, res) => {
  res.json({
    name: config.app.name,
    version: config.app.version,
    status: 'online',
    message: 'Hola, soy Lira. Mi sistema está iniciado.'
  });
});

// Comprobación de salud.
app.get('/health', (req, res) => {
  res.json({
    status: 'ok',
    service: 'lira-assistant'
  });
});

// Rutas de la API.
app.use('/api', chatRoute);

// Ruta para direcciones inexistentes.
app.use((req, res) => {
  res.status(404).json({
    error: 'La ruta solicitada no existe.'
  });
});

// Manejo general de errores.
app.use((err, req, res, next) => {
  console.error('Error del servidor:', err.message);

  if (res.headersSent) {
    return next(err);
  }

  res.status(err.statusCode || 500).json({
    error: 'Ha ocurrido un error interno.'
  });
});

const PORT = config.server.port;

app.listen(PORT, '0.0.0.0', () => {
  console.log(`LIRA AI activa en el puerto ${PORT}`);
});
