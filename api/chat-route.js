'use strict';

const express = require('express');
const { requireAuth } = require('./auth');
const { processMessage } = require('../brain/chat');

function createChatRouter({ appMonitor } = {}) {
  if (
    !appMonitor ||
    typeof appMonitor.recordEvent !== 'function'
  ) {
    throw new Error(
      'A valid appMonitor is required to create the chat router.'
    );
  }

  const router = express.Router();

  function recordMonitorEvent(
    userId,
    type,
    description,
    metadata = {}
  ) {
    if (
      typeof userId !== 'string' ||
      !userId.trim()
    ) {
      return;
    }

    Promise.resolve()
      .then(() => appMonitor.recordEvent({
        userId: userId.trim(),
        type,
        description,
        metadata
      }))
      .catch(error => {
        console.error(
          '[CHAT_MONITOR_EVENT_FAILED]',
          error && error.name
            ? error.name
            : 'UnknownError'
        );
      });
  }

  router.post('/chat', requireAuth, async (req, res) => {
    const startedAt = Date.now();

    try {
      const body = req.body || {};

      if (
        body.history !== undefined &&
        !Array.isArray(body.history)
      ) {
        recordMonitorEvent(
          req.user.uid,
          'chat_validation_failed',
          'El chat rechazó un historial con formato no válido.',
          {
            httpStatus: 400,
            durationMs: Date.now() - startedAt
          }
        );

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

        recordMonitorEvent(
          req.user.uid,
          'chat_processing_failed',
          'El motor del chat no devolvió una respuesta válida.',
          {
            httpStatus: 502,
            durationMs: Date.now() - startedAt
          }
        );

        return res.status(502).json({
          error: 'El motor del chat no devolvió una respuesta válida.',
          code: 'CHAT_EMPTY_REPLY'
        });
      }

      recordMonitorEvent(
        req.user.uid,
        'chat_message_processed',
        'El chat procesó una solicitud correctamente.',
        {
          httpStatus: 200,
          durationMs: Date.now() - startedAt
        }
      );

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

      const httpStatus = isValidationError ? 400 : 502;

      recordMonitorEvent(
        req.user.uid,
        isValidationError
          ? 'chat_validation_failed'
          : 'chat_processing_failed',
        isValidationError
          ? 'El chat rechazó una solicitud por validación.'
          : 'El chat encontró un error al procesar una solicitud.',
        {
          httpStatus,
          durationMs: Date.now() - startedAt
        }
      );

      return res.status(httpStatus).json({
        error: isValidationError
          ? error.message
          : 'No se pudo procesar el mensaje.'
      });
    }
  });

  return router;
}

module.exports = {
  createChatRouter
};
