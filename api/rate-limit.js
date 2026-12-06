'use strict';

const rateLimit = require('express-rate-limit');
const { readConfig } = require('./config');

const config = readConfig();

const commonOptions = {
  windowMs: config.rateLimit.windowMs,
  standardHeaders: 'draft-8',
  legacyHeaders: false,
  message: {
    error: 'Has realizado demasiadas solicitudes. Inténtalo más tarde.'
  }
};

// Limite general para las rutas de la API.
const apiLimiter = rateLimit({
  ...commonOptions,
  limit: config.rateLimit.max
});

// Limite más estricto para rutas de autenticación.
const authLimiter = rateLimit({
  ...commonOptions,
  limit: 10,
  message: {
    error: 'Demasiados intentos. Espera un momento antes de intentarlo de nuevo.'
  }
});

module.exports = {
  apiLimiter,
  authLimiter
};
