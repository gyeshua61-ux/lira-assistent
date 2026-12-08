'use strict';

const express = require('express');
const { requireAuth } = require('./auth');

function createAppMonitorRouter({ appMonitor } = {}) {
  if (
    !appMonitor ||
    typeof appMonitor.recordEvent !== 'function'
  ) {
    throw new Error(
      'A valid appMonitor is required.'
    );
  }

  const router = express.Router();

  router.post('/monitor/events', requireAuth, async (req, res) => {
    const body = req.body || {};

    if (
      typeof body.type !== 'string' ||
      !body.type.trim() ||
      body.type.length > 100
    ) {
      return res.status(400).json({
        error: 'El tipo de evento no es válido.'
      });
    }

    if (
      typeof body.description !== 'string' ||
      !body.description.trim() ||
      body.description.length > 5000
    ) {
      return res.status(400).json({
        error: 'La descripción del evento no es válida.'
      });
    }

    const metadata = body.metadata === undefined
      ? {}
      : body.metadata;

    if (
      !metadata ||
      typeof metadata !== 'object' ||
      Array.isArray(metadata)
    ) {
      return res.status(400).json({
        error: 'Los metadatos del evento no son válidos.'
      });
    }

    let metadataSize;

    try {
      metadataSize = JSON.stringify(metadata).length;
    } catch {
      return res.status(400).json({
        error: 'Los metadatos no se pueden procesar.'
      });
    }

    if (metadataSize > 10000) {
      return res.status(400).json({
        error: 'Los metadatos superan el tamaño permitido.'
      });
    }

    try {
      const result = await appMonitor.recordEvent({
        userId: req.user.uid,
        type: body.type,
        description: body.description,
        metadata
      });

      return res.status(201).json({
        success: true,
        result
      });
    } catch (error) {
      console.error(
        'Error al registrar evento de LIRA:',
        error.message
      );

      return res.status(500).json({
        error: 'No se pudo registrar el evento.'
      });
    }
  });

  return router;
}

module.exports = {
  createAppMonitorRouter
};
