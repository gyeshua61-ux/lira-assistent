
'use strict';

const express = require('express');
const { timingSafeEqual } = require('crypto');
const { processMessage } = require('../brain/chat');

const router = express.Router();

function authenticate(req, res, next) {
  const expectedToken = process.env.LIRA_API_TOKEN;

  const authorization = req.headers.authorization || '';
  const receivedToken = authorization.startsWith('Bearer ')
    ? authorization.slice(7).trim()
    : '';

  if (!expectedToken) {
    return res.status(503).json({
      error: 'El acceso a LIRA todavía no está configurado.'
    });
  }

  if (!receivedToken) {
    return res.status(401).json({
      error: 'Se requiere autenticación.'
    });
  }

  const expectedBuffer = Buffer.from(expectedToken);
  const receivedBuffer = Buffer.from(receivedToken);

  if (
    expectedBuffer.length !== receivedBuffer.length ||
    !timingSafeEqual(expectedBuffer, receivedBuffer)
  ) {
    return res.status(401).json({
      error: 'Acceso no autorizado.'
    });
  }

  return next();
}

router.post('/chat', authenticate, async (req, res) => {
  try {
    const body = req.body || {};

    if (
      body.history !== undefined &&
      !Array.isArray(body.history)
    ) {
      return res.status(400).json({
        error: 'El historial debe ser una lista de mensajes.'
      });
    }

    const result = await processMessage(
      body.message,
      body.history || []
    );

    return res.status(200).json(result);

  } catch (error) {
    const validationErrors = [
      'El mensaje debe ser texto.',
      'El mensaje no puede estar vacío.',
      'El mensaje es demasiado largo.',
      'El historial debe ser una lista de mensajes.'
    ];

    const isValidationError = validationErrors.includes(
      error.message
    );

    return res.status(isValidationError ? 400 : 502).json({
      error: isValidationError
        ? error.message
        : 'No se pudo procesar el mensaje.'
    });
  }
});

module.exports = router;
