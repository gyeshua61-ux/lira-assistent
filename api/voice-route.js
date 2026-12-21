'use strict';

const express = require('express');
const { requireAuth } = require('./auth');

function createVoiceRouter({
  voiceService,
  maxAudioBytes = 20 * 1024 * 1024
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

        const durationHeader =
          req.headers['x-audio-duration'];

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
