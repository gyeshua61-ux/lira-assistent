'use strict';

const express = require('express');

const { requireAuth } = require('./auth');

const {
  listRepositoriesForInstallation,
  listRepositoryBranchesForInstallation,
  listRepositoryFilesForInstallation,
  readRepositoryFileForInstallation,
  listRepositoryCommitsForInstallation
} = require('./github');

const groupsStore = require('../memory/groups');

const {
  getGroupGitHubIntegration,
  getSelectedGroupGitHubRepository,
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
  'Este repositorio no está autorizado para la comunidad.'
];

const NOT_FOUND_MESSAGES = [
  'La comunidad no existe.'
];

const CLIENT_ERROR_MESSAGES = [
  'Se necesita una cuenta LIRA válida.',
  'La comunidad solicitada no es válida.',
  'La instalación GitHub no es válida.',
  'No se pudo verificar la cuenta GitHub.',
  'La cuenta GitHub no es válida.',
  'La lista de repositorios no es válida.',
  'No puedes autorizar más de 100 repositorios.',
  'Uno de los repositorios seleccionados no es válido.',
  'El identificador de un repositorio no es válido.',
  'Primero debes conectar tu cuenta GitHub con LIRA.',
  'Primero debes conectar GitHub con esta comunidad.',
  'Esta comunidad ya tiene otra instalación GitHub vinculada. Desconéctala antes de cambiarla.',
  'El propietario o repositorio no es válido.',
  'La rama indicada no es válida.',
  'La ruta del archivo no es válida.',
  'El repositorio no tiene una rama predeterminada.',
  'La ruta indicada no corresponde a un archivo.',
  'El archivo supera el límite de lectura de 1 MB.',
  'GitHub no devolvió el contenido del archivo en un formato compatible.',
  'El límite de commits debe estar entre 1 y 100.'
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

  if (error.status === 404) {
    return 404;
  }

  if (error.status === 403) {
    return 403;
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

  if (status === 403 || status === 404) {
    return res.status(status).json({
      success: false,
      error: status === 403
        ? 'No tienes autorización para consultar este recurso.'
        : 'El recurso solicitado no existe.'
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

function validateRepositoryParams(req) {
  const owner = req.params.owner;
  const repo = req.params.repo;

  const validName = /^[a-zA-Z0-9_.-]{1,100}$/;

  if (
    typeof owner !== 'string' ||
    typeof repo !== 'string' ||
    !validName.test(owner) ||
    !validName.test(repo)
  ) {
    throw new Error(
      'El propietario o repositorio no es válido.'
    );
  }

  return { owner, repo };
}

function validateOptionalString(value, maxLength, errorMessage) {
  if (value === undefined || value === null || value === '') {
    return undefined;
  }

  if (
    typeof value !== 'string' ||
    value.length > maxLength ||
    /[\u0000-\u001f\u007f]/.test(value)
  ) {
    throw new Error(errorMessage);
  }

  return value;
}

/**
 * Comprueba que el usuario sea OWNER o ADMIN.
 * No depende de quién conectó originalmente GitHub.
 */
async function requireGroupManager(userId, groupId) {
  const members = await groupsStore.listGroupMembers(
    userId,
    groupId
  );

  const member = members.find(
    item => item.userId === userId
  );

  if (!member) {
    throw new Error(
      'No perteneces a esta comunidad.'
    );
  }

  if (!['OWNER', 'ADMIN'].includes(member.role)) {
    throw new Error(
      'No tienes permisos para administrar esta comunidad.'
    );
  }
}

/**
 * Obtiene la instalación vinculada a la comunidad.
 * Solo debe utilizarse después de comprobar permisos
 * de administración cuando la operación lo requiera.
 */
async function getActiveManagerIntegration(userId, groupId) {
  await requireGroupManager(userId, groupId);

  const integration = await getGroupGitHubIntegration(
    userId,
    groupId
  );

  if (!integration) {
    throw new Error(
      'Primero debes conectar GitHub con esta comunidad.'
    );
  }

  if (
    !integration.installationId ||
    !/^\d{1,20}$/.test(String(integration.installationId))
  ) {
    throw new Error(
      'La instalación GitHub no es válida.'
    );
  }

  return integration;
}

/**
 * Comprueba la selección autorizada antes de consultar
 * cualquier contenido privado o público de GitHub.
 */
async function getAuthorizedRepository(
  userId,
  groupId,
  owner,
  repo
) {
  return getSelectedGroupGitHubRepository(
    userId,
    groupId,
    owner,
    repo
  );
}
// Conectar GitHub con una comunidad.
// Solo OWNER y ADMIN pueden hacerlo.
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

// Consultar únicamente los repositorios seleccionados.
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

// Consultar repositorios disponibles para la instalación
// GitHub vinculada a la comunidad.
// Solo OWNER y ADMIN pueden ver esta lista.
router.get(
  '/groups/:groupId/github/repositories/available',
  async (req, res) => {
    try {
      const integration = await getActiveManagerIntegration(
        req.user.uid,
        req.params.groupId
      );

      const repositories = await listRepositoriesForInstallation(
        integration.installationId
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
// Se verifica cada repositorio contra la instalación real.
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

      const integration = await getActiveManagerIntegration(
        req.user.uid,
        req.params.groupId
      );

      const requestedNames = [];

      for (const item of body.repositories) {
        if (
          typeof item !== 'string' ||
          !/^[a-zA-Z0-9_.-]{1,100}\\/[a-zA-Z0-9_.-]{1,100}$/.test(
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

      const availableRepositories =
        await listRepositoriesForInstallation(
          integration.installationId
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

      const updatedIntegration =
        await saveGroupGitHubRepositories(
          req.user.uid,
          req.params.groupId,
          selectedRepositories
        );

      return res.status(200).json({
        success: true,
        result: sanitizeIntegration(updatedIntegration)
      });
    } catch (error) {
      return sendError(res, error, 'select_repositories');
    }
  }
);

// Consultar ramas de un repositorio autorizado.
// Ser miembro no basta: el repositorio debe estar seleccionado.
router.get(
  '/groups/:groupId/github/repositories/:owner/:repo/branches',
  async (req, res) => {
    try {
      const { owner, repo } = validateRepositoryParams(req);

      const authorized = await getAuthorizedRepository(
        req.user.uid,
        req.params.groupId,
        owner,
        repo
      );

      const branches = await listRepositoryBranchesForInstallation(
        authorized.installationId,
        owner,
        repo
      );

      return res.status(200).json({
        success: true,
        result: branches
      });
    } catch (error) {
      return sendError(res, error, 'repository_branches');
    }
  }
);

// Consultar archivos de una rama de un repositorio autorizado.
// La rama es opcional: GitHub utilizará la predeterminada.
router.get(
  '/groups/:groupId/github/repositories/:owner/:repo/files',
  async (req, res) => {
    try {
      const { owner, repo } = validateRepositoryParams(req);

      const branch = validateOptionalString(
        req.query.branch,
        255,
        'La rama indicada no es válida.'
      );

      const authorized = await getAuthorizedRepository(
        req.user.uid,
        req.params.groupId,
        owner,
        repo
      );

      const result = await listRepositoryFilesForInstallation(
        authorized.installationId,
        owner,
        repo,
        branch
      );

      return res.status(200).json({
        success: true,
        result
      });
    } catch (error) {
      return sendError(res, error, 'repository_files');
    }
  }
);
// Leer el contenido de un archivo de un repositorio autorizado.
// Límite de lectura: 1 MB, aplicado también en api/github.js.
router.get(
  '/groups/:groupId/github/repositories/:owner/:repo/file',
  async (req, res) => {
    try {
      const { owner, repo } = validateRepositoryParams(req);

      const filePath = validateOptionalString(
        req.query.path,
        1024,
        'La ruta del archivo no es válida.'
      );

      if (!filePath) {
        return res.status(400).json({
          success: false,
          error: 'La ruta del archivo no es válida.'
        });
      }

      const ref = validateOptionalString(
        req.query.ref,
        255,
        'La rama indicada no es válida.'
      );

      const authorized = await getAuthorizedRepository(
        req.user.uid,
        req.params.groupId,
        owner,
        repo
      );

      const file = await readRepositoryFileForInstallation(
        authorized.installationId,
        owner,
        repo,
        filePath,
        ref
      );

      return res.status(200).json({
        success: true,
        result: file
      });
    } catch (error) {
      return sendError(res, error, 'repository_file');
    }
  }
);

// Consultar commits recientes de un repositorio autorizado.
router.get(
  '/groups/:groupId/github/repositories/:owner/:repo/commits',
  async (req, res) => {
    try {
      const { owner, repo } = validateRepositoryParams(req);

      const branch = validateOptionalString(
        req.query.branch,
        255,
        'La rama indicada no es válida.'
      );

      let limit = 30;

      if (req.query.limit !== undefined) {
        limit = Number(req.query.limit);

        if (
          !Number.isInteger(limit) ||
          limit < 1 ||
          limit > 100
        ) {
          return res.status(400).json({
            success: false,
            error: 'El límite de commits debe estar entre 1 y 100.'
          });
        }
      }

      const authorized = await getAuthorizedRepository(
        req.user.uid,
        req.params.groupId,
        owner,
        repo
      );

      const commits = await listRepositoryCommitsForInstallation(
        authorized.installationId,
        owner,
        repo,
        branch,
        limit
      );

      return res.status(200).json({
        success: true,
        result: commits
      });
    } catch (error) {
      return sendError(res, error, 'repository_commits');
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
