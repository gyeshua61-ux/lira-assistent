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
    throw new Error(
      'A valid learningEngine is required.'
    );
  }

  const router = express.Router();

  async function executeLearning(req, res, operation) {
    try {
      const body = req.body || {};

      const result = await operation({
        userId: req.user.uid,
        ...body,
        context: body.context || {}
      });

      return res.status(200).json({
        success: true,
        result
      });

    } catch (error) {
      const message = error.message || '';

      if (
        message === 'Learning operation was not authorized.'
      ) {
        return res.status(403).json({
          error: 'No tienes permiso para realizar este aprendizaje.'
        });
      }

      const validationErrors = [
        'A valid userId is required.',
        'A valid learning topic is required.',
        'Learning context must be an object.',
        'Invalid learning experience.'
      ];

      if (validationErrors.includes(message)) {
        return res.status(400).json({
          error: message
        });
      }

      console.error(
        'Error en el sistema de aprendizaje:',
        message
      );

      return res.status(500).json({
        error: 'No se pudo completar el aprendizaje.'
      });
    }
  }

  router.post(
    '/learning/tutors',
    requireAuth,
    (req, res) => {
      const body = req.body || {};

      if (
        typeof body.topic !== 'string' ||
        !body.topic.trim() ||
        body.topic.length > 500
      ) {
        return res.status(400).json({
          error: 'Debes proporcionar un tema válido.'
        });
      }

      if (
        body.context !== undefined &&
        (
          !body.context ||
          typeof body.context !== 'object' ||
          Array.isArray(body.context)
        )
      ) {
        return res.status(400).json({
          error: 'El contexto debe ser un objeto.'
        });
      }

      return executeLearning(
        req,
        res,
        data => learningEngine.learnFromTutors(data)
      );
    }
  );

  router.post(
    '/learning/research',
    requireAuth,
    (req, res) => {
      const body = req.body || {};

      if (
        typeof body.topic !== 'string' ||
        !body.topic.trim() ||
        body.topic.length > 500
      ) {
        return res.status(400).json({
          error: 'Debes proporcionar un tema válido.'
        });
      }

      if (
        body.context !== undefined &&
        (
          !body.context ||
          typeof body.context !== 'object' ||
          Array.isArray(body.context)
        )
      ) {
        return res.status(400).json({
          error: 'El contexto debe ser un objeto.'
        });
      }

      return executeLearning(
        req,
        res,
        data => learningEngine.researchTopic(data)
      );
    }
  );

  router.post(
    '/learning/experience',
    requireAuth,
    (req, res) => {
      const body = req.body || {};

      if (
        typeof body.experience !== 'string' ||
        !body.experience.trim() ||
        body.experience.length > 50000
      ) {
        return res.status(400).json({
          error: 'Debes proporcionar una experiencia válida.'
        });
      }

      if (
        body.context !== undefined &&
        (
          !body.context ||
          typeof body.context !== 'object' ||
          Array.isArray(body.context)
        )
      ) {
        return res.status(400).json({
          error: 'El contexto debe ser un objeto.'
        });
      }

      return executeLearning(
        req,
        res,
        data => learningEngine.learnFromExperience(data)
      );
    }
  );

  return router;
}

module.exports = {
  createLearningRouter
};
