'use strict';

const crypto = require('node:crypto');
const express = require('express');

const {
  getFirestore,
  FieldValue
} = require('firebase-admin/firestore');

const {
  getFirebaseApp,
  requireAuth
} = require('./auth');

const {
  getProjects,
  findProject,
  searchProjects,
  createProject
} = require('../memory/projects');

const { mutateMemory } = require('../memory/store');

const router = express.Router();

router.use(requireAuth);

let database = null;

const MAX_NAME_LENGTH = 200;
const MAX_DESCRIPTION_LENGTH = 5000;
const MAX_STATUS_LENGTH = 50;
const MAX_REPOSITORY_LENGTH = 500;
const MAX_SEARCH_LENGTH = 200;
const MAX_PROJECT_ID_LENGTH = 128;
const DEFAULT_DISCOVER_LIMIT = 24;
const MAX_DISCOVER_LIMIT = 50;

function getDatabase() {
  if (!database) {
    database = getFirestore(getFirebaseApp());
  }

  return database;
}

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
    value.length > MAX_PROJECT_ID_LENGTH
  ) {
    throw createError(
      'El identificador del proyecto no es válido.'
    );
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

function normalizeLiraId(value) {
  if (typeof value !== 'string') {
    return null;
  }

  const normalized = value
    .trim()
    .replace(/^@/, '')
    .toLowerCase();

  return /^[a-z0-9_]{3,20}$/.test(normalized)
    ? normalized
    : null;
}

function publicProjectDocumentId(uid, projectId) {
  return crypto
    .createHash('sha256')
    .update(`${uid}:${projectId}`)
    .digest('hex');
}

function getPublicProjectReference(db, uid, projectId) {
  return db
    .collection('publicProjects')
    .doc(publicProjectDocumentId(uid, projectId));
}

function timestampToIso(value) {
  if (!value) {
    return null;
  }

  if (typeof value.toDate === 'function') {
    return value.toDate().toISOString();
  }

  if (typeof value === 'string') {
    return value;
  }

  return null;
}

async function getPublicOwnerProfile(uid) {
  const db = getDatabase();

  const snapshot = await db
    .collection('users')
    .doc(uid)
    .get();

  if (!snapshot.exists) {
    throw createError(
      'No se encontró el perfil de esta cuenta LIRA.',
      409
    );
  }

  const profile = snapshot.data() || {};

  if (profile.isPrivate === true) {
    throw createError(
      'Una cuenta privada no puede publicar proyectos en Descubrir.',
      403
    );
  }

  const normalizedLiraId = normalizeLiraId(
    profile.liraId ||
    profile.normalizedLiraId ||
    ''
  );

  if (!normalizedLiraId) {
    throw createError(
      'La cuenta necesita un identificador LIRA válido para publicar proyectos.',
      409
    );
  }

  return {
    liraId: `@${normalizedLiraId}`,
    displayName: typeof profile.displayName === 'string'
      ? profile.displayName
      : '',
    photoUrl: typeof profile.photoUrl === 'string'
      ? profile.photoUrl
      : null
  };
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

// Listar proyectos de la cuenta autenticada.
// Admite búsqueda opcional mediante ?q=texto.
router.get('/projects', (req, res) => {
  try {
    const query = req.query.q;

    if (query !== undefined) {
      if (
        typeof query !== 'string' ||
        query.trim().length > MAX_SEARCH_LENGTH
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

// Crear un proyecto. Los proyectos nuevos son privados.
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

// Descubrir proyectos publicados por otras cuentas.
// El índice contiene identificadores, no datos privados del proyecto.
// Antes de devolver cada resultado se vuelve a comprobar:
// 1. Que el perfil del propietario exista y no sea privado.
// 2. Que el proyecto siga existiendo en su memoria.
// 3. Que el proyecto continúe marcado como público.
router.get('/projects/discover', async (req, res) => {
  try {
    const query = req.query.q;

    if (
      query !== undefined &&
      (
        typeof query !== 'string' ||
        query.trim().length > MAX_SEARCH_LENGTH
      )
    ) {
      throw createError(
        'El texto de búsqueda no es válido.'
      );
    }

    const requestedLimit = Number.parseInt(
      String(req.query.limit || DEFAULT_DISCOVER_LIMIT),
      10
    );

    const limit = Number.isFinite(requestedLimit)
      ? Math.min(
          Math.max(requestedLimit, 1),
          MAX_DISCOVER_LIMIT
        )
      : DEFAULT_DISCOVER_LIMIT;

    const db = getDatabase();

    const indexSnapshot = await db
      .collection('publicProjects')
      .orderBy('publishedAt', 'desc')
      .limit(Math.min(300, limit * 6))
      .get();

    if (indexSnapshot.empty) {
      return res.json({
        success: true,
        result: []
      });
    }

    const ownerUids = Array.from(
      new Set(
        indexSnapshot.docs
          .map(document => document.data()?.ownerUid)
          .filter(uid =>
            typeof uid === 'string' &&
            uid.trim() &&
            uid !== req.user.uid
          )
      )
    );

    const ownerSnapshots = await Promise.all(
      ownerUids.map(uid =>
        db.collection('users').doc(uid).get()
      )
    );

    const ownersByUid = new Map();

    for (const snapshot of ownerSnapshots) {
      if (!snapshot.exists) {
        continue;
      }

      const profile = snapshot.data() || {};

      if (profile.isPrivate === true) {
        continue;
      }

      const normalizedLiraId = normalizeLiraId(
        profile.liraId ||
        profile.normalizedLiraId ||
        ''
      );

      if (!normalizedLiraId) {
        continue;
      }

      ownersByUid.set(snapshot.id, {
        liraId: `@${normalizedLiraId}`,
        displayName: typeof profile.displayName === 'string'
          ? profile.displayName
          : '',
        photoUrl: typeof profile.photoUrl === 'string'
          ? profile.photoUrl
          : null
      });
    }

    const projectsByOwner = new Map();
    const normalizedQuery = typeof query === 'string'
      ? query.trim().toLowerCase()
      : '';

    const discoveredProjects = [];

    for (const document of indexSnapshot.docs) {
      const index = document.data() || {};
      const ownerUid = index.ownerUid;
      const projectId = index.projectId;

      if (
        typeof ownerUid !== 'string' ||
        !ownerUid ||
        ownerUid === req.user.uid ||
        typeof projectId !== 'string' ||
        !projectId
      ) {
        continue;
      }

      const owner = ownersByUid.get(ownerUid);

      if (!owner) {
        continue;
      }

      if (!projectsByOwner.has(ownerUid)) {
        projectsByOwner.set(
          ownerUid,
          getProjects(ownerUid)
        );
      }

      const ownProjects = projectsByOwner.get(ownerUid);

      const project = ownProjects.find(
        item => item.id === projectId
      );

      if (!project || project.isPublic !== true) {
        continue;
      }

      const searchableText = [
        project.name,
        project.description
      ]
        .filter(value => typeof value === 'string')
        .join(' ')
        .toLowerCase();

      if (
        normalizedQuery &&
        !searchableText.includes(normalizedQuery)
      ) {
        continue;
      }

      discoveredProjects.push({
        id: project.id,
        name: project.name,
        description: project.description || '',
        status: project.status || 'active',
        repository: project.repository || null,
        createdAt: project.createdAt || null,
        updatedAt: project.updatedAt || null,
        isPublic: true,
        ownerUid,
        ownerLiraId: owner.liraId,
        ownerDisplayName: owner.displayName,
        ownerPhotoUrl: owner.photoUrl,
        publishedAt:
          project.publishedAt ||
          timestampToIso(index.publishedAt)
      });

      if (discoveredProjects.length >= limit) {
        break;
      }
    }

    return res.json({
      success: true,
      result: discoveredProjects
    });
  } catch (error) {
    return handleError(res, error, 'DISCOVER');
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

// Publicar o retirar un proyecto de Descubrir.
// La publicación exige una acción explícita del propietario.
router.patch(
  '/projects/:projectId/publication',
  async (req, res) => {
    try {
      const projectId = validateProjectId(
        req.params.projectId
      );

      const body = getBody(req);

      if (!body) {
        throw createError(
          'Los datos de publicación no son válidos.'
        );
      }

      validateAllowedFields(body, ['isPublic']);

      if (typeof body.isPublic !== 'boolean') {
        throw createError(
          'Debes indicar si el proyecto será público o privado.'
        );
      }

      // Para publicar se comprueba primero que el perfil
      // exista, tenga un identificador LIRA válido y sea público.
      // Para retirar la publicación no se exige Firestore:
      // la privacidad debe poder aplicarse aunque el índice
      // remoto no esté disponible.
      if (body.isPublic) {
        await getPublicOwnerProfile(req.user.uid);
      }

      // El estado de privacidad se guarda primero en la memoria.
      // Descubrir vuelve a consultar esta propiedad antes de
      // devolver un proyecto, por lo que un índice antiguo no
      // puede hacer visible un proyecto que ya es privado.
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

          const now = new Date().toISOString();

          existing.isPublic = body.isPublic;
          existing.updatedAt = now;

          if (body.isPublic) {
            existing.publishedAt =
              existing.publishedAt || now;
          } else {
            delete existing.publishedAt;
          }

          return {
            changed: true,
            value: {
              ...existing
            }
          };
        }
      );

      if (!project) {
        throw createError(
          'El proyecto no existe.',
          404
        );
      }

      if (body.isPublic) {
        // Publicar en el índice después de guardar el estado
        // en memoria. Si falla Firestore, se revierte a privado.
        try {
          const db = getDatabase();

          const publicReference = getPublicProjectReference(
            db,
            req.user.uid,
            projectId
          );

          await publicReference.set({
            ownerUid: req.user.uid,
            projectId,
            publishedAt: FieldValue.serverTimestamp(),
            updatedAt: FieldValue.serverTimestamp()
          });
        } catch (error) {
          console.error('[PROJECTS_PUBLISH_INDEX_ERROR]', {
            code: error.code || 'PROJECTS_PUBLISH_INDEX_ERROR',
            message: error.message
          });

          // Si falla la publicación del índice, devolver
          // el proyecto al estado privado.
          try {
            mutateMemory(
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

                existing.isPublic = false;
                delete existing.publishedAt;
                existing.updatedAt = new Date().toISOString();

                return {
                  changed: true,
                  value: null
                };
              }
            );
          } catch (rollbackError) {
            console.error(
              '[PROJECTS_PUBLISH_ROLLBACK_ERROR]',
              {
                code: rollbackError.code ||
                  'PROJECTS_PUBLISH_ROLLBACK_ERROR',
                message: rollbackError.message
              }
            );
          }

          throw error;
        }
      } else {
        // La memoria ya contiene isPublic=false.
        // La eliminación del índice es una limpieza secundaria:
        // si Firestore falla, Descubrir igualmente excluirá
        // este proyecto porque vuelve a comprobar la memoria.
        try {
          const db = getDatabase();

          await getPublicProjectReference(
            db,
            req.user.uid,
            projectId
          ).delete();
        } catch (error) {
          console.error('[PROJECTS_UNPUBLISH_INDEX_ERROR]', {
            code: error.code || 'PROJECTS_UNPUBLISH_INDEX_ERROR',
            message: error.message
          });
        }
      }

      return res.json({
        success: true,
        result: project
      });
    } catch (error) {
      return handleError(res, error, 'PUBLICATION');
    }
  }
);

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
router.delete('/projects/:projectId', async (req, res) => {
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

    // El proyecto ya fue eliminado de la memoria.
    // La limpieza de Firestore es secundaria: si falla,
    // Descubrir no lo devolverá porque comprueba que el
    // proyecto siga existiendo y marcado como público.
    try {
      const db = getDatabase();

      await getPublicProjectReference(
        db,
        req.user.uid,
        projectId
      ).delete();
    } catch (error) {
      console.error('[PROJECTS_DELETE_INDEX_ERROR]', {
        code: error.code || 'PROJECTS_DELETE_INDEX_ERROR',
        message: error.message
      });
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
