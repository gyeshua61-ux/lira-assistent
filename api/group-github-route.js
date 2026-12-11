'use strict';

const express = require('express');

const { requireAuth } = require('./auth');

const {
  listRepositories
} = require('./github');

const {
  getGitHubConnection
} = require('../integrations/github-connections');

const {
  getGroupGitHubIntegration,
  connectGroupGitHub,
  saveGroupGitHubRepositories,
  disconnectGroupGitHub
} = require('../integrations/group-github');

const router = express.Router();

router.use(requireAuth);

const FORBIDDEN_MESSAGES = [
  'No perteneces a esta comunidad.',
  'No tienes permisos para administrar esta comunidad.',
  'No tienes acceso a esta comunidad.',
  'Debes conectar tu propia cuenta GitHub antes de administrar los repositorios.',
  'La conexión GitHub ha cambiado o ya no está disponible.'
];

const NOT_FOUND_MESSAGES = [
  'La comunidad no existe.'
];

const CLIENT_ERROR_MESSAGES = [
  'Se necesita una cuenta LIRA válida.',
  'La comunidad solicitada no es válida.',
  'Primero debes conectar tu cuenta GitHub con LIRA.',
  'La instalación GitHub no es válida.',
  'No se pudo verificar la cuenta GitHub.',
  'La cuenta GitHub no es válida.',
  'La lista de repositorios no es válida.',
  'No puedes autorizar más de 100 repositorios.',
  'Uno de los repositorios seleccionados no es válido.',
  'El identificador de un repositorio no es válido.',
  'Primero debes conectar GitHub con esta comunidad.'
];

function getErrorStatus(error) {
  if (FORBIDDEN_MESSAGES.includes(error.message)) {
    return 403;
  }

  if (NOT_FOUND_MESSAGES.includes(error.message)) {
    return 404;
  }

  if (CLIENT_ERROR_MESSAGES.includes(error.message)) {
    return 400;
  }

  return 500;
}

function getBody(req) {
  if (
    !req.body ||
    typeof req.body !== 'object' ||
    Array.isArray(req.body)
  ) {
    return null;
  }

  return req.body;
}

function sendError(res, error, operation) {
  const status = getErrorStatus(error);

  if (status === 500) {
    console.error('[GROUP_GITHUB_API_ERROR]', {
      operation,
      code: error.code || 'GROUP_GITHUB_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo completar la operación de GitHub.'
    });
  }

  return res.status(status).json({
    success: false,
    error: error.message
  });
}

function sanitizeIntegration(integration) {
  if (!integration) {
    return {
      connected: false,
      accountLogin: null,
      selectedRepositoryCount: 0,
      connectedAt: null,
      updatedAt: null
    };
  }

  return {
    connected: true,
    accountLogin: integration.accountLogin || null,
    selectedRepositoryCount:
      Array.isArray(integration.selectedRepositories)
        ? integration.selectedRepositories.length
        : 0,
    connectedAt: integration.connectedAt || null,
    updatedAt: integration.updatedAt || null
  };
}

function sanitizeRepository(repository) {
  return {
    name: repository.name,
    fullName: repository.fullName,
    private: repository.private === true,
    defaultBranch: repository.defaultBranch || '',
    url: repository.url || ''
  };
}

async function getActiveManagerIntegration(userId, groupId) {
  const integration = await getGroupGitHubIntegration(
    userId,
    groupId
  );

  if (!integration) {
    throw new Error(
      'Primero debes conectar GitHub con esta comunidad.'
    );
  }

  if (integration.connectedBy !== userId) {
    throw new Error(
      'Debes conectar tu propia cuenta GitHub antes de administrar los repositorios.'
    );
  }

  const connection = getGitHubConnection(userId);

  if (
    !connection ||
    String(connection.installationId) !==
      String(integration.installationId)
  ) {
    throw new Error(
      'La conexión GitHub ha cambiado o ya no está disponible.'
    );
  }

  return integration;
}

// Conectar la cuenta GitHub del administrador
// con una comunidad.
router.post(
  '/groups/:groupId/github/connect',
  async (req, res) => {
    try {
      const integration = await connectGroupGitHub(
        req.user.uid,
        req.params.groupId
      );

      return res.status(200).json({
        success: true,
        result: sanitizeIntegration(integration)
      });
    } catch (error) {
      return sendError(res, error, 'connect');
    }
  }
);

// Consultar el estado de GitHub de una comunidad.
// Disponible para todos sus miembros.
router.get(
  '/groups/:groupId/github/status',
  async (req, res) => {
    try {
      const integration = await getGroupGitHubIntegration(
        req.user.uid,
        req.params.groupId
      );

      return res.status(200).json({
        success: true,
        result: sanitizeIntegration(integration)
      });
    } catch (error) {
      return sendError(res, error, 'status');
    }
  }
);

// Consultar los repositorios autorizados por la comunidad.
// Los miembros no reciben repositorios no seleccionados.
router.get(
  '/groups/:groupId/github/repositories',
  async (req, res) => {
    try {
      const integration = await getGroupGitHubIntegration(
        req.user.uid,
        req.params.groupId
      );

      const repositories = integration &&
        Array.isArray(integration.selectedRepositories)
        ? integration.selectedRepositories.map(
            sanitizeRepository
          )
        : [];

      return res.status(200).json({
        success: true,
        result: repositories
      });
    } catch (error) {
      return sendError(res, error, 'repositories');
    }
  }
);

// Consultar repositorios disponibles en la cuenta GitHub
// conectada por el administrador de la comunidad.
router.get(
  '/groups/:groupId/github/repositories/available',
  async (req, res) => {
    try {
      await getActiveManagerIntegration(
        req.user.uid,
        req.params.groupId
      );

      const repositories = await listRepositories(
        req.user.uid
      );

      return res.status(200).json({
        success: true,
        result: repositories.map(sanitizeRepository)
      });
    } catch (error) {
      return sendError(res, error, 'available_repositories');
    }
  }
);

// Seleccionar repositorios para compartir con la comunidad.
// Los datos se verifican contra la API de GitHub,
// nunca se confía en los datos enviados por Android.
router.post(
  '/groups/:groupId/github/repositories/select',
  async (req, res) => {
    try {
      const body = getBody(req);

      if (
        !body ||
        !Array.isArray(body.repositories) ||
        body.repositories.length > 100
      ) {
        return res.status(400).json({
          success: false,
          error: 'La lista de repositorios no es válida.'
        });
      }

      await getActiveManagerIntegration(
        req.user.uid,
        req.params.groupId
      );

      const requestedNames = [];

      for (const item of body.repositories) {
        if (
          typeof item !== 'string' ||
          !/^[a-zA-Z0-9_.-]{1,100}\/[a-zA-Z0-9_.-]{1,100}$/.test(
            item.trim()
          )
        ) {
          return res.status(400).json({
            success: false,
            error: 'Uno de los repositorios seleccionados no es válido.'
          });
        }

        requestedNames.push(item.trim());
      }

      const availableRepositories = await listRepositories(
        req.user.uid
      );

      const repositoriesByName = new Map(
        availableRepositories.map(repository => [
          repository.fullName.toLowerCase(),
          repository
        ])
      );

      const selectedRepositories = [];
      const seen = new Set();

      for (const fullName of requestedNames) {
        const key = fullName.toLowerCase();

        if (seen.has(key)) {
          continue;
        }

        seen.add(key);

        const repository = repositoriesByName.get(key);

        if (!repository) {
          return res.status(400).json({
            success: false,
            error: 'Uno de los repositorios seleccionados no es válido.'
          });
        }

        selectedRepositories.push(repository);
      }

      const integration = await saveGroupGitHubRepositories(
        req.user.uid,
        req.params.groupId,
        selectedRepositories
      );

      return res.status(200).json({
        success: true,
        result: sanitizeIntegration(integration)
      });
    } catch (error) {
      return sendError(res, error, 'select_repositories');
    }
  }
);

// Desconectar GitHub de una comunidad.
// Solo OWNER y ADMIN pueden hacerlo.
router.post(
  '/groups/:groupId/github/disconnect',
  async (req, res) => {
    try {
      const result = await disconnectGroupGitHub(
        req.user.uid,
        req.params.groupId
      );

      return res.status(200).json({
        success: true,
        result
      });
    } catch (error) {
      return sendError(res, error, 'disconnect');
    }
  }
);

module.exports = router;
