'use strict';

const express = require('express');

const { requireAuth } = require('./auth');
const { requireAdmin } = require('../security/admin-auth');

const {
  getAdminAlerts,
  getCriticalAlerts,
  getAlertSummary
} = require('../security/admin-alerts');

const router = express.Router();

// Todas las rutas requieren autenticación y permisos de administrador.
router.use('/admin', requireAuth, requireAdmin);

// Consultar todas las alertas.
router.get('/admin/alerts', async (req, res) => {
  try {
    const limit = Math.min(
      200,
      Math.max(1, Number.parseInt(req.query.limit, 10) || 50)
    );

    const alerts = await getAdminAlerts(limit);

    return res.json({
      success: true,
      total: alerts.length,
      alerts
    });
  } catch (error) {
    console.error('Error consultando alertas administrativas.');

    return res.status(500).json({
      error: 'No se pudieron consultar las alertas.'
    });
  }
});

// Consultar solamente alertas críticas.
router.get('/admin/alerts/critical', async (req, res) => {
  try {
    const alerts = await getCriticalAlerts();

    return res.json({
      success: true,
      total: alerts.length,
      alerts
    });
  } catch (error) {
    console.error('Error consultando alertas críticas.');

    return res.status(500).json({
      error: 'No se pudieron consultar las alertas críticas.'
    });
  }
});

// Consultar resumen de seguridad.
router.get('/admin/alerts/summary', async (req, res) => {
  try {
    const summary = await getAlertSummary();

    return res.json({
      success: true,
      summary
    });
  } catch (error) {
    console.error('Error consultando resumen de seguridad.');

    return res.status(500).json({
      error: 'No se pudo consultar el resumen de seguridad.'
    });
  }
});

module.exports = router;
