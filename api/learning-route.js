'use strict';

const express = require('express');
const { requireAuth } = require('./auth');

function createLearningRouter({ learningEngine } = {}) {
  if (
    !learningEngine ||
    typeof learningEngine.learnFromTutors !== 'function' ||
    typeof learningEngine.researchTopic !== 'function' ||
    typeof learningEngine.learnFromExperience !== 'function'
  ) {
    throw new Error('A valid learningEngine is required.');
  }

  const router = express.Router();

  async function executeLearning(req, res, operation) {
    try {
      const result = await operation({
        userId: req.user.uid
      });

      return res.status(200).json({
        success: true,
        result
      });
    } catch (error) {
      if (
        error.message ===
        'Learning operation was not authorized.'
      ) {
        return res.status(403).json({
          error: 'No tienes permiso para realizar este aprendizaje.'
        });
      }

      console.error(
        'Error en el sistema de aprendizaje:',
        error.message
      );

      return res.status(500).json({
        error: 'No se pudo completar el aprendizaje.'
      });
    }
  }

  function validateContext(context) {
    return (
      context === undefined ||
      (
        context !== null &&
        typeof context === 'object' &&
        !Array.isArray(context)
      )
    );
  }

  function validateShareOption(value) {
    return (
      value === undefined ||
      typeof value === 'boolean'
    );
  }

  router.post('/learning/tutors', requireAuth, (req, res) => {
    const body = req.body || {};

    if (
      typeof body.topic !== 'string' ||
      !body.topic.trim() ||
      body.topic.length > 500 ||
      !validateContext(body.context) ||
      !validateShareOption(body.shareGlobally)
    ) {
      return res.status(400).json({
        error: 'El tema, contexto o permiso de compartir no es válido.'
      });
    }

    return executeLearning(req, res, ({ userId }) =>
      learningEngine.learnFromTutors({
        userId,
        topic: body.topic,
        context: body.context || {},
        shareGlobally: body.shareGlobally === true
      })
    );
  });

  router.post('/learning/research', requireAuth, (req, res) => {
    const body = req.body || {};

    if (
      typeof body.topic !== 'string' ||
      !body.topic.trim() ||
      body.topic.length > 500 ||
      !validateContext(body.context) ||
      !validateShareOption(body.shareGlobally)
    ) {
      return res.status(400).json({
        error: 'El tema, contexto o permiso de compartir no es válido.'
      });
    }

    return executeLearning(req, res, ({ userId }) =>
      learningEngine.researchTopic({
        userId,
        topic: body.topic,
        context: body.context || {},
        shareGlobally: body.shareGlobally === true
      })
    );
  });

  router.post('/learning/experience', requireAuth, (req, res) => {
    const body = req.body || {};

    if (
      typeof body.experience !== 'string' ||
      !body.experience.trim() ||
      body.experience.length > 50000 ||
      !validateContext(body.context)
    ) {
      return res.status(400).json({
        error: 'La experiencia o contexto no es válido.'
      });
    }

    return executeLearning(req, res, ({ userId }) =>
      learningEngine.learnFromExperience({
        userId,
        experience: body.experience,
        context: body.context || {}
      })
    );
  });

  return router;
}

module.exports = {
  createLearningRouter
};
