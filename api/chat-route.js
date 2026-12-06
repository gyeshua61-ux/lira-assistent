'use strict';

const express = require('express');
const { timingSafeEqual } = require('crypto');
const { processMessage } = require('../brain/chat');

const router = express.Router();

function authenticate(req, res, next) {
  const token = process.env.LIRA_API_TOKEN;
  const authorization = req.headers.authorization || '';
  const received = authorization.startsWith('Bearer ')
    ? authorization.slice(7)
    : '';

  if (!token) {
    return res.status(503).json({
      error: 'El acceso a Lira todavía no está configurado.'
    });
  }

  const expectedBuffer = Buffer.from(token);
  const receivedBuffer = Buffer.from(received);

  if (
    expectedBuffer.length !== receivedBuffer.length ||
    !timingSafeEqual(expectedBuffer, receivedBuffer)
  ) {
    return res.status(401).json({
      error: 'Acceso no autorizado.'
    });
  }

  next();
}

router.post('/chat', authenticate, async (req, res) => {
  try {
    const result = await processMessage(
      req.body.message,
      req.body.history || []
    );

    res.json(result);
  } catch (error) {
    const isValidationError = [
      'El mensaje debe ser texto.',
      'El mensaje no puede estar vacío.',
      'El mensaje es demasiado largo.',
      'El historial debe ser una lista de mensajes.'
    ].includes(error.message);

    res.status(isValidationError ? 400 : 502).json({
      error: isValidationError
        ? error.message
        : 'No se pudo procesar el mensaje.'
    });
  }
});

module.exports = router;
