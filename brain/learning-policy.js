'use strict';

const {
  hasGlobalSharingConsent
} = require('../memory/global-sharing-consent');

const ALLOWED_SOURCES = new Set([
  'tutors',
  'external-research',
  'experience'
]);

const GLOBAL_SOURCES = new Set([
  'tutors',
  'external-research'
]);

const MAX_USER_ID_LENGTH = 128;

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > MAX_USER_ID_LENGTH
  ) {
    throw new Error('A valid userId is required.');
  }
}

function createLearningPolicy({
  consentChecker = hasGlobalSharingConsent
} = {}) {
  if (typeof consentChecker !== 'function') {
    throw new Error('A valid consentChecker is required.');
  }

  async function canLearn({
    userId,
    source,
    data = {}
  } = {}) {
    try {
      validateUserId(userId);

      if (!ALLOWED_SOURCES.has(source)) {
        return false;
      }

      if (
        !data ||
        typeof data !== 'object' ||
        Array.isArray(data)
      ) {
        return false;
      }

      const scope = data.scope || 'private';

      // El aprendizaje privado pertenece exclusivamente
      // al espacio del usuario autenticado.
      if (scope === 'private') {
        return true;
      }

      // No se permiten otros ámbitos de almacenamiento.
      if (scope !== 'global') {
        return false;
      }

      // Las experiencias de usuarios nunca se comparten
      // automáticamente con la biblioteca general.
      if (!GLOBAL_SOURCES.has(source)) {
        return false;
      }

      // Compartir requiere autorización explícita.
      return await consentChecker(userId.trim()) === true;
    } catch (error) {
      return false;
    }
  }

  return {
    canLearn
  };
}

module.exports = {
  createLearningPolicy
};
