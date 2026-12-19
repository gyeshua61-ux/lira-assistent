'use strict';

const express = require('express');

const { requireAuth } = require('./auth');

const {
  getProjects,
  findProject,
  searchProjects,
  createProject
} = require('../memory/projects');

const { mutateMemory } = require('../memory/store');

const router = express.Router();

router.use(requireAuth);

const MAX_NAME_LENGTH = 200;
const MAX_DESCRIPTION_LENGTH = 5000;
const MAX_STATUS_LENGTH = 50;
const MAX_REPOSITORY_LENGTH = 500;

function createError(message, statusCode = 400) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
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

function validateText(value, field, maxLength, required = false) {
  if (value === undefined || value === null) {
    if (required) {
      throw createError(`El campo ${field} es obligatorio.`);
    }

    return undefined;
  }

  if (typeof value !== 'string') {
    throw createError(`El campo ${field} no es válido.`);
  }

  const normalized = value.trim();

  if (required && !normalized) {
    throw createError(`El campo ${field} es obligatorio.`);
  }

  if (normalized.length > maxLength) {
    throw createError(
      `El campo ${field} supera el límite permitido.`
    );
  }

  return normalized;
}

function validateProjectId(value) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.length > 128
  ) {
    throw createError('El identificador del proyecto no es válido.');
  }

  return value.trim();
}

function validateAllowedFields(body, allowedFields) {
  for (const key of Object.keys(body)) {
    if (!allowedFields.includes(key)) {
      throw createError(
        `El campo ${key} no está permitido.`
      );
    }
  }
}

function normalizeCreateData(body) {
  validateAllowedFields(body, [
    'name',
    'description',
    'status',
    'repository'
  ]);

  const name = validateText(
    body.name,
    'name',
    MAX_NAME_LENGTH,
    true
  );

  const description = validateText(
    body.description,
    'description',
    MAX_DESCRIPTION_LENGTH
  );

  const status = validateText(
    body.status,
    'status',
    MAX_STATUS_LENGTH
  );

  const repository = validateText(
    body.repository,
    'repository',
    MAX_REPOSITORY_LENGTH
  );

  return {
    name,
    description: description || '',
    status: status || 'active',
    repository: repository || null
  };
}

function normalizeUpdateData(body) {
  validateAllowedFields(body, [
    'name',
    'description',
    'status',
    'repository'
  ]);

  const changes = {};

  if (Object.prototype.hasOwnProperty.call(body, 'name')) {
    changes.name = validateText(
      body.name,
      'name',
      MAX_NAME_LENGTH,
      true
    );
  }

  if (
    Object.prototype.hasOwnProperty.call(body, 'description')
  ) {
    changes.description = validateText(
      body.description,
      'description',
      MAX_DESCRIPTION_LENGTH
    );
  }

  if (Object.prototype.hasOwnProperty.call(body, 'status')) {
    changes.status = validateText(
      body.status,
      'status',
      MAX_STATUS_LENGTH,
      true
    );
  }

  if (
    Object.prototype.hasOwnProperty.call(body, 'repository')
  ) {
    if (body.repository === null) {
      changes.repository = null;
    } else {
      changes.repository = validateText(
        body.repository,
        'repository',
        MAX_REPOSITORY_LENGTH
      );
    }
  }

  if (Object.keys(changes).length === 0) {
    throw createError(
      'Debes indicar al menos un campo para actualizar.'
    );
  }

  return changes;
}

function handleError(res, error, operation) {
  const statusCode = Number.isInteger(error.statusCode)
    ? error.statusCode
    : 500;

  if (statusCode >= 500) {
    console.error(`[PROJECTS_${operation}_ERROR]`, {
      code: error.code || 'PROJECTS_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo completar la operación de proyectos.'
    });
  }

  return res.status(statusCode).json({
    success: false,
    error: error.message
  });
}

// Listar proyectos del usuario autenticado.
// Admite búsqueda opcional mediante ?q=texto.
router.get('/projects', (req, res) => {
  try {
    const query = req.query.q;

    if (query !== undefined) {
      if (
        typeof query !== 'string' ||
        query.trim().length > 200
      ) {
        throw createError(
          'El texto de búsqueda no es válido.'
        );
      }

      return res.json({
        success: true,
        result: searchProjects(
          req.user.uid,
          query
        )
      });
    }

    return res.json({
      success: true,
      result: getProjects(req.user.uid)
    });
  } catch (error) {
    return handleError(res, error, 'LIST');
  }
});

// Crear un proyecto.
router.post('/projects', (req, res) => {
  try {
    const body = getBody(req);

    if (!body) {
      throw createError(
        'Los datos del proyecto no son válidos.'
      );
    }

    const project = createProject(
      req.user.uid,
      normalizeCreateData(body)
    );

    return res.status(201).json({
      success: true,
      result: project
    });
  } catch (error) {
    return handleError(res, error, 'CREATE');
  }
});

// Consultar un proyecto propio.
router.get('/projects/:projectId', (req, res) => {
  try {
    const projectId = validateProjectId(
      req.params.projectId
    );

    const project = findProject(
      req.user.uid,
      projectId
    );

    if (!project) {
      throw createError(
        'El proyecto no existe.',
        404
      );
    }

    return res.json({
      success: true,
      result: project
    });
  } catch (error) {
    return handleError(res, error, 'GET');
  }
});

// Actualizar los datos de un proyecto propio.
router.patch('/projects/:projectId', (req, res) => {
  try {
    const projectId = validateProjectId(
      req.params.projectId
    );

    const body = getBody(req);

    if (!body) {
      throw createError(
        'Los datos para actualizar el proyecto no son válidos.'
      );
    }

    const changes = normalizeUpdateData(body);

    const project = mutateMemory(
      req.user.uid,
      memory => {
        const existing = memory.projects.find(
          item => item.id === projectId
        );

        if (!existing) {
          return {
            changed: false,
            value: null
          };
        }

        Object.assign(existing, changes);

        existing.updatedAt = new Date().toISOString();

        return {
          changed: true,
          value: existing
        };
      }
    );

    if (!project) {
      throw createError(
        'El proyecto no existe.',
        404
      );
    }

    return res.json({
      success: true,
      result: project
    });
  } catch (error) {
    return handleError(res, error, 'UPDATE');
  }
});

// Eliminar un proyecto propio.
// No permite eliminarlo mientras existan elementos vinculados.
router.delete('/projects/:projectId', (req, res) => {
  try {
    const projectId = validateProjectId(
      req.params.projectId
    );

    const result = mutateMemory(
      req.user.uid,
      memory => {
        const index = memory.projects.findIndex(
          item => item.id === projectId
        );

        if (index === -1) {
          return {
            changed: false,
            value: {
              notFound: true
            }
          };
        }

        const hasTasks = memory.tasks.some(
          item => item.projectId === projectId
        );

        const hasNotes = memory.notes.some(
          item => item.projectId === projectId
        );

        const hasMemories = memory.memories.some(
          item => item.projectId === projectId
        );

        if (hasTasks || hasNotes || hasMemories) {
          return {
            changed: false,
            value: {
              conflict: true
            }
          };
        }

        memory.projects.splice(index, 1);

        return {
          changed: true,
          value: {
            deleted: true,
            projectId
          }
        };
      }
    );

    if (result.notFound) {
      throw createError(
        'El proyecto no existe.',
        404
      );
    }

    if (result.conflict) {
      throw createError(
        'No puedes eliminar este proyecto porque todavía tiene tareas, notas o recuerdos vinculados.',
        409
      );
    }

    return res.json({
      success: true,
      result
    });
  } catch (error) {
    return handleError(res, error, 'DELETE');
  }
});

module.exports = router;
