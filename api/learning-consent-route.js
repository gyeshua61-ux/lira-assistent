'use strict';

const express = require('express');
const { requireAuth } = require('./auth');

const {
  getGlobalSharingConsent,
  grantGlobalSharing,
  revokeGlobalSharing
} = require('../memory/global-sharing-consent');

function createLearningConsentRouter({
  consentStore = {
    getGlobalSharingConsent,
    grantGlobalSharing,
    revokeGlobalSharing
  }
} = {}) {
  if (
    !consentStore ||
    typeof consentStore.getGlobalSharingConsent !== 'function' ||
    typeof consentStore.grantGlobalSharing !== 'function' ||
    typeof consentStore.revokeGlobalSharing !== 'function'
  ) {
    throw new Error('A valid consentStore is required.');
  }

  const router = express.Router();

  router.get('/learning/consent', requireAuth, async (req, res) => {
    try {
      const consent = await consentStore.getGlobalSharingConsent(
        req.user.uid
      );

      return res.status(200).json({
        success: true,
        consent
      });
    } catch (error) {
      console.error(
        'Error consultando consentimiento:',
        error.message
      );

      return res.status(500).json({
        error: 'No se pudo consultar el consentimiento.'
      });
    }
  });

  router.put('/learning/consent', requireAuth, async (req, res) => {
    try {
      if (
        !req.body ||
        req.body.enabled !== true
      ) {
        return res.status(400).json({
          error: 'Para autorizar debes enviar enabled: true.'
        });
      }

      const result = await consentStore.grantGlobalSharing(
        req.user.uid
      );

      return res.status(200).json({
        success: true,
        message: 'Autorización para compartir activada.',
        consent: result.consent
      });
    } catch (error) {
      console.error(
        'Error activando consentimiento:',
        error.message
      );

      return res.status(500).json({
        error: 'No se pudo activar el consentimiento.'
      });
    }
  });

  router.delete('/learning/consent', requireAuth, async (req, res) => {
    try {
      const result = await consentStore.revokeGlobalSharing(
        req.user.uid
      );

      return res.status(200).json({
        success: true,
        message: 'Autorización para compartir revocada.',
        consent: result.consent
      });
    } catch (error) {
      console.error(
        'Error revocando consentimiento:',
        error.message
      );

      return res.status(500).json({
        error: 'No se pudo revocar el consentimiento.'
      });
    }
  });

  return router;
}

module.exports = {
  createLearningConsentRouter
};
