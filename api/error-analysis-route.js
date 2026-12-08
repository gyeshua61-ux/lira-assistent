'use strict';

const express = require('express');
const { requireAuth } = require('./auth');

const MAX_ERROR_LENGTH = 20000;
const MAX_CONTEXT_SIZE = 10000;
const MAX_CONTEXT_DEPTH = 8;

function redactText(value) {
  return value
    .replace(
      /-----BEGIN [A-Z ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z ]*PRIVATE KEY-----/gi,
      '[CLAVE PRIVADA OCULTA]'
    )
    .replace(/\bgh[pousr]_[A-Za-z0-9_]{20,}\b/g, '[TOKEN GITHUB OCULTO]')
    .replace(/\bgithub_pat_[A-Za-z0-9_]{20,}\b/g, '[TOKEN GITHUB OCULTO]')
    .replace(/\bAKIA[0-9A-Z]{16}\b/g, '[CLAVE AWS OCULTA]')
    .replace(/\bAIza[0-9A-Za-z_-]{20,}\b/g, '[CLAVE GOOGLE OCULTA]')
    .replace(/\bgsk_[A-Za-z0-9_-]{20,}\b/g, '[CLAVE GROQ OCULTA]')
    .replace(/\bsk-or-v1-[A-Za-z0-9]{20,}\b/g, '[CLAVE OPENROUTER OCULTA]')
    .replace(/\bxox[baprs]-[A-Za-z0-9-]{10,}\b/g, '[TOKEN SLACK OCULTO]')
    .replace(/Bearer\s+[A-Za-z0-9._~+/=-]+/gi, 'Bearer [TOKEN OCULTO]')
    .replace(
      /\b(password|passwd|secret|api[_-]?key|access[_-]?token|private[_-]?key)\s*[:=]\s*["']?[^"',\s}]+/gi,
      '$1=[DATO PRIVADO OCULTO]'
    );
}

function sanitizeValue(value, depth = 0) {
  if (depth > MAX_CONTEXT_DEPTH) {
    return '[CONTENIDO OMITIDO]';
  }

  if (typeof value === 'string') {
    return redactText(value).slice(0, 5000);
  }

  if (Array.isArray(value)) {
    return value.slice(0, 100).map(item =>
      sanitizeValue(item, depth + 1)
    );
  }

  if (value && typeof value === 'object') {
    const result = {};

    for (const [key, item] of Object.entries(value).slice(0, 100)) {
      if (/password|secret|token|api.?key|private.?key|credential|authorization/i.test(key)) {
        result[key] = '[DATO PRIVADO OCULTO]';
      } else {
        result[key] = sanitizeValue(item, depth + 1);
      }
    }

    return result;
  }

  if (
    value === null ||
    typeof value === 'number' ||
    typeof value === 'boolean'
  ) {
    return value;
  }

  return '[VALOR OMITIDO]';
}

function createErrorAnalysisRouter({ errorAnalyzer } = {}) {
  if (
    !errorAnalyzer ||
    typeof errorAnalyzer.analyzeError !== 'function'
  ) {
    throw new Error('A valid errorAnalyzer is required.');
  }

  const router = express.Router();

  router.post('/errors/analyze', requireAuth, async (req, res) => {
    const body = req.body || {};

    if (
      typeof body.error !== 'string' ||
      !body.error.trim() ||
      body.error.length > MAX_ERROR_LENGTH
    ) {
      return res.status(400).json({
        error: 'El error enviado no es válido.'
      });
    }

    const context = body.context === undefined
      ? {}
      : body.context;

    if (
      !context ||
      typeof context !== 'object' ||
      Array.isArray(context)
    ) {
      return res.status(400).json({
        error: 'El contexto debe ser un objeto.'
      });
    }

    let contextSize;

    try {
      contextSize = JSON.stringify(context).length;
    } catch {
      return res.status(400).json({
        error: 'El contexto no se puede procesar.'
      });
    }

    if (contextSize > MAX_CONTEXT_SIZE) {
      return res.status(400).json({
        error: 'El contexto supera el tamaño permitido.'
      });
    }

    try {
      const result = await errorAnalyzer.analyzeError({
        userId: req.user.uid,
        error: redactText(body.error.trim()),
        context: sanitizeValue(context)
      });

      return res.status(200).json({
        success: result.success === true,
        verified: result.verified === true,
        result
      });
    } catch (error) {
      console.error(
        'Error en el análisis técnico de LIRA:',
        error.message
      );

      return res.status(500).json({
        error: 'No se pudo analizar el error.'
      });
    }
  });

  return router;
}

module.exports = {
  createErrorAnalysisRouter
};
