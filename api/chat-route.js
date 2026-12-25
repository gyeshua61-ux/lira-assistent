'use strict';

const express = require('express');
const { requireAuth } = require('./auth');

const {
  processMessage,
  processMessageStream,
  validateMessage,
  validateHistory
} = require('../brain/chat');

function normalizeChatArea(value) {
  if (
    value === undefined ||
    value === null ||
    value === ''
  ) {
    return 'general';
  }

  if (typeof value !== 'string') {
    throw new Error('El área de LIRA no es válida.');
  }

  const area = value.trim().toLowerCase();

  if (!['general', 'informatica'].includes(area)) {
    throw new Error('El área de LIRA no es válida.');
  }

  return area;
}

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

  /*
   * LIRA LIVE: streaming de texto.
   *
   * Railway genera y transmite texto.
   * Android recibe los fragmentos y utiliza
   * su propio motor local para sintetizar la voz.
   *
   * La desconexión del teléfono cancela el proceso
   * mediante AbortController.
   */
  router.post(
    '/chat/stream',
    requireAuth,
    async (req, res) => {
      const startedAt = Date.now();
      const controller = new AbortController();

      let disconnected = false;
      let responseStarted = false;

      const markDisconnected = () => {
        if (
          !res.writableEnded &&
          !controller.signal.aborted
        ) {
          disconnected = true;
          controller.abort();
        }
      };

      req.on('aborted', markDisconnected);
      res.on('close', markDisconnected);

      try {
        const body = req.body || {};

        let cleanMessage;
        let cleanHistory;
        let area;

        try {
          cleanMessage = validateMessage(body.message);

          cleanHistory = validateHistory(
            body.history === undefined
              ? []
              : body.history
          );

          area = normalizeChatArea(body.area);
        } catch (error) {
          recordMonitorEvent(
            req.user.uid,
            'chat_stream_validation_failed',
            'LIRA LIVE rechazó una solicitud no válida.',
            {
              httpStatus: 400,
              durationMs: Date.now() - startedAt
            }
          );

          return res.status(400).json({
            success: false,
            error: error.message
          });
        }

        res.status(200);

        res.set({
          'Content-Type': 'text/event-stream; charset=utf-8',
          'Cache-Control': 'no-cache, no-transform',
          'Connection': 'keep-alive',
          'X-Accel-Buffering': 'no',
          'X-Content-Type-Options': 'nosniff'
        });

        res.flushHeaders();
        responseStarted = true;

        function sendEvent(event, payload) {
          if (
            disconnected ||
            controller.signal.aborted ||
            res.destroyed ||
            res.writableEnded
          ) {
            return false;
          }

          res.write(
            `event: ${event}\n` +
            `data: ${JSON.stringify(payload)}\n\n`
          );

          return true;
        }

        sendEvent('start', {
          success: true,
          requestId: `${Date.now()}-${Math.random()
            .toString(36)
            .slice(2, 10)}`
        });

        const result = await processMessageStream(
          cleanMessage,
          cleanHistory,
          req.user,
          chunk => {
            if (
              typeof chunk !== 'string' ||
              !chunk.length
            ) {
              return;
            }

            sendEvent('chunk', {
              text: chunk
            });
          },
          {
            signal: controller.signal,
            area
          }
        );

        if (
          disconnected ||
          controller.signal.aborted ||
          res.destroyed ||
          res.writableEnded
        ) {
          return;
        }

        sendEvent('done', {
          success: true,
          reply: result.reply
        });

        recordMonitorEvent(
          req.user.uid,
          'chat_stream_completed',
          'LIRA LIVE completó una respuesta de texto.',
          {
            httpStatus: 200,
            durationMs: Date.now() - startedAt
          }
        );

        return res.end();

      } catch (error) {
        if (
          disconnected ||
          controller.signal.aborted ||
          res.destroyed ||
          res.writableEnded
        ) {
          console.info('[CHAT_STREAM_CANCELLED]', {
            userId: req.user.uid
          });

          return;
        }

        console.error(
          '[CHAT_STREAM_FAILED]',
          error && error.message
            ? error.message
            : 'UnknownError'
        );

        recordMonitorEvent(
          req.user.uid,
          'chat_stream_failed',
          'LIRA LIVE no pudo completar la respuesta.',
          {
            httpStatus: 502,
            durationMs: Date.now() - startedAt
          }
        );

        if (responseStarted && !res.destroyed) {
          sendStreamError(res, {
            code: 'CHAT_STREAM_FAILED',
            error: 'No se pudo completar la respuesta de LIRA.'
          });

          return res.end();
        }

        return res.status(502).json({
          success: false,
          error: 'No se pudo procesar el mensaje.'
        });

      } finally {
        req.removeListener('aborted', markDisconnected);
        res.removeListener('close', markDisconnected);
      }
    }
  );

  /*
   * Chat tradicional.
   * Se conserva para los clientes actuales.
   */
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

      const area = normalizeChatArea(body.area);

      const result = await processMessage(
        body.message,
        body.history || [],
        req.user,
        {
          area
        }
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
        'El historial debe ser una lista de mensajes.',
        'El área de LIRA no es válida.'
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

function sendStreamError(res, payload) {
  if (
    res.destroyed ||
    res.writableEnded
  ) {
    return;
  }

  res.write(
    `event: error\n` +
    `data: ${JSON.stringify(payload)}\n\n`
  );
}

module.exports = {
  createChatRouter
};
