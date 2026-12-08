'use strict';

const express = require('express');
const { requireAuth } = require('./auth');
const { processMessage } = require('../brain/chat');

const router = express.Router();

router.post('/chat', requireAuth, async (req, res) => {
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
      body.history || [],
      req.user
    );

    if (
      !result ||
      typeof result.reply !== 'string' ||
      !result.reply.trim()
    ) {
      console.error('CHAT_CONTRACT_ERROR:', {
        resultType: result === null ? 'null' : typeof result,
        resultKeys:
          result && typeof result === 'object'
            ? Object.keys(result)
            : []
      });

      return res.status(502).json({
        error: 'El motor del chat no devolvió una respuesta válida.',
        code: 'CHAT_EMPTY_REPLY'
      });
    }

    return res.status(200).json({
      reply: result.reply.trim()
    });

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

    console.error(
      'Error procesando el chat:',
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
