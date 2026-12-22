'use strict';

const express = require('express');
const crypto = require('node:crypto');
const { requireAuth, getFirebaseAuth } = require('./auth');

function createVoiceRouter({
  voiceService,
  maxAudioBytes = 20 * 1024 * 1024,
  customLlmApiToken = null
} = {}) {
  if (
    !voiceService ||
    typeof voiceService.transcribe !== 'function' ||
    typeof voiceService.speak !== 'function' ||
    typeof voiceService.getStatus !== 'function'
  ) {
    throw new Error(
      'El servicio de voz de LIRA no está configurado correctamente.'
    );
  }

  const router = express.Router();

  router.get('/status', requireAuth, (req, res) => {
    return res.json({
      success: true,
      voice: voiceService.getStatus()
    });
  });

  router.post(
    '/transcribe',
    requireAuth,
    express.raw({
      type: 'audio/*',
      limit: maxAudioBytes
    }),
    async (req, res, next) => {
      try {
        if (!Buffer.isBuffer(req.body) || req.body.length === 0) {
          return res.status(400).json({
            success: false,
            error: 'Debes enviar un archivo de audio.'
          });
        }

        const filename = sanitizeFilename(
          req.headers['x-audio-filename']
        );

        const durationHeader = req.headers['x-audio-duration'];

        const durationSeconds =
          durationHeader === undefined
            ? undefined
            : Number(durationHeader);

        const result = await voiceService.transcribe({
          audio: req.body,
          filename,
          contentType: req.headers['content-type'] || '',
          durationSeconds
        });

        return res.json({
          success: true,
          text: result.text,
          provider: result.provider
        });
      } catch (error) {
        return next(error);
      }
    }
  );

  router.post(
    '/speak',
    requireAuth,
    express.json({ limit: '64kb' }),
    async (req, res, next) => {
      try {
        const text = req.body && req.body.text;

        if (typeof text !== 'string' || !text.trim()) {
          return res.status(400).json({
            success: false,
            error: 'Debes enviar el texto que LIRA pronunciará.'
          });
        }

        const result = await voiceService.speak(text);

        res.set({
          'Content-Type': result.contentType,
          'Content-Length': String(result.audio.length),
          'Cache-Control': 'no-store',
          'X-Content-Type-Options': 'nosniff'
        });

        return res.status(200).send(result.audio);
      } catch (error) {
        return next(error);
      }
    }
  );

  /*
   * Puente OpenAI-compatible para ElevenLabs Custom LLM.
   * La identidad se verifica con Firebase, no con system__user_id.
   */
  router.post(
    '/v1/chat/completions',
    express.json({ limit: '1mb' }),
    async (req, res, next) => {
      try {
        if (
          typeof customLlmApiToken !== 'string' ||
          !customLlmApiToken.trim()
        ) {
          return res.status(503).json({
            error: {
              message: 'El puente de voz todavía no está configurado.'
            }
          });
        }

        if (!verifyApiToken(
          req.headers.authorization,
          customLlmApiToken
        )) {
          return res.status(401).json({
            error: {
              message: 'Autenticación del servicio no válida.'
            }
          });
        }

        const body = req.body || {};
        const extra = body.elevenlabs_extra_body || {};

        const firebaseToken =
          body.lira_firebase_token ||
          extra.lira_firebase_token;

        if (
          typeof firebaseToken !== 'string' ||
          !firebaseToken.trim()
        ) {
          return res.status(401).json({
            error: {
              message: 'La sesión de LIRA no está autenticada.'
            }
          });
        }

        let decodedToken;

        try {
          decodedToken = await getFirebaseAuth().verifyIdToken(
            firebaseToken,
            true
          );
        } catch {
          return res.status(401).json({
            error: {
              message: 'La sesión de Firebase no es válida o expiró.'
            }
          });
        }

        if (!decodedToken.uid) {
          return res.status(401).json({
            error: {
              message: 'No se pudo identificar al usuario.'
            }
          });
        }

        const area =
          body.lira_area ||
          extra.lira_area ||
          'informatica';

        const groupId =
          body.lira_group_id ||
          extra.lira_group_id ||
          null;

        if (!['informatica', 'groups'].includes(area)) {
          return res.status(400).json({
            error: {
              message: 'El área solicitada no es válida.'
            }
          });
        }

        if (
          area === 'groups' &&
          (
            typeof groupId !== 'string' ||
            !groupId.trim() ||
            groupId.length > 200
          )
        ) {
          return res.status(400).json({
            error: {
              message: 'El identificador del grupo no es válido.'
            }
          });
        }

        const completion = await voiceService.completeCustomLlm({
          messages: body.messages,
          user: {
            uid: decodedToken.uid,
            email: decodedToken.email || null,
            emailVerified: decodedToken.email_verified === true
          },
          area,
          groupId
        });

        const reply =
          completion?.choices?.[0]?.message?.content;

        if (typeof reply !== 'string' || !reply.trim()) {
          const error = new Error(
            'LIRA no generó una respuesta válida.'
          );
          error.statusCode = 502;
          throw error;
        }

        const created = Math.floor(Date.now() / 1000);
        const id = `chatcmpl-lira-${crypto.randomUUID()}`;
        const model = 'lira';

        res.status(200);

        res.set({
          'Content-Type': 'text/event-stream; charset=utf-8',
          'Cache-Control': 'no-cache, no-transform',
          Connection: 'keep-alive',
          'X-Accel-Buffering': 'no'
        });

        res.flushHeaders?.();

        const sendEvent = data => {
          res.write(`data: ${JSON.stringify(data)}\n\n`);
        };

        sendEvent({
          id,
          object: 'chat.completion.chunk',
          created,
          model,
          choices: [{
            index: 0,
            delta: {
              role: 'assistant'
            },
            finish_reason: null
          }]
        });

        sendEvent({
          id,
          object: 'chat.completion.chunk',
          created,
          model,
          choices: [{
            index: 0,
            delta: {
              content: reply.trim()
            },
            finish_reason: null
          }]
        });

        sendEvent({
          id,
          object: 'chat.completion.chunk',
          created,
          model,
          choices: [{
            index: 0,
            delta: {},
            finish_reason: 'stop'
          }]
        });

        res.write('data: [DONE]\n\n');

        return res.end();
      } catch (error) {
        return next(error);
      }
    }
  );

  router.use((error, req, res, next) => {
    if (res.headersSent) {
      return next(error);
    }

    const statusCode =
      Number.isInteger(error.statusCode)
        ? error.statusCode
        : error.type === 'entity.too.large'
          ? 413
          : 500;

    const message =
      statusCode === 413
        ? 'El archivo enviado supera el tamaño permitido.'
        : statusCode >= 500
          ? 'No se pudo completar la solicitud de voz de LIRA.'
          : error.message || 'La solicitud no es válida.';

    return res.status(statusCode).json({
      success: false,
      error: message
    });
  });

  return router;
}

function verifyApiToken(authorization, expectedToken) {
  if (typeof authorization !== 'string') {
    return false;
  }

  const match = authorization.match(/^Bearer\s+(.+)$/i);

  if (!match) {
    return false;
  }

  const received = Buffer.from(match[1], 'utf8');
  const expected = Buffer.from(expectedToken, 'utf8');

  if (received.length !== expected.length) {
    return false;
  }

  return crypto.timingSafeEqual(received, expected);
}

function sanitizeFilename(value) {
  if (typeof value !== 'string' || !value.trim()) {
    return 'lira-audio.webm';
  }

  const filename = value
    .split(/[\\/]/)
    .pop()
    .replace(/[^a-zA-Z0-9._-]/g, '_')
    .slice(0, 100);

  return filename || 'lira-audio.webm';
}

module.exports = {
  createVoiceRouter
};
