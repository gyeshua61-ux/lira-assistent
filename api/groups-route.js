'use strict';

const express = require('express');

const {
  requireAuth,
  getFirebaseApp
} = require('./auth');

const { getFirestore } = require('firebase-admin/firestore');

const groupsStore = require('../memory/groups');
const groupMessagesStore = require('../memory/group-messages');
const groupProjectsStore = require('../memory/group-projects');

const {
  createGroupAssistant
} = require('../lira-group-assistant');

const router = express.Router();

router.use(requireAuth);

// La autorización se consulta siempre en la fuente oficial de miembros.
// Nunca se utiliza un rol enviado por Android.
const groupAssistant = createGroupAssistant({
  authorize: async ({ groupId, actorId }) => {
    const members = await groupsStore.listGroupMembers(
      actorId,
      groupId
    );

    const actor = members.find(member =>
      member.userId === actorId
    );

    return {
      isMember: Boolean(actor),
      isAdmin: Boolean(
        actor && ['OWNER', 'ADMIN'].includes(actor.role)
      )
    };
  }
});

const FORBIDDEN_MESSAGES = [
  'No perteneces a esta comunidad.',
  'No tienes permisos para administrar esta comunidad.',
  'No tienes acceso a esta comunidad.',
  'Debes pertenecer al grupo.',
  'Debes pertenecer al grupo para hablar con LIRA.',
  'Debes pertenecer al grupo para completar sus tareas.',
  'Esta acción solo está disponible para administradores del grupo.',
  'No tienes permisos para administrar esta comunidad.'
];

const NOT_FOUND_MESSAGES = [
  'La comunidad no existe.'
];

const CLIENT_ERROR_MESSAGES = [
  'Se necesita una cuenta LIRA válida.',
  'La comunidad solicitada no es válida.',
  'El nombre no es válido.',
  'El nombre es obligatorio.',
  'El nombre es demasiado largo.',
  'La descripción es demasiado larga.',
  'La visibilidad seleccionada no es válida.',
  'Has alcanzado el límite de comunidades creadas.',
  'El límite de resultados no es válido.',
  'Esta comunidad es privada y requiere invitación.',
  'Ya perteneces a esta comunidad.',
  'Ya tienes una solicitud pendiente.',
  'La solicitud no es válida.',
  'La decisión no es válida.',
  'La solicitud no existe o ya fue atendida.',
  'No puedes invitarte a ti mismo.',
  'Esta cuenta ya pertenece a la comunidad.',
  'Esta cuenta ya tiene una invitación pendiente.',
  'La invitación no es válida.',
  'La respuesta no es válida.',
  'La invitación no existe o ya fue respondida.',
  'El canal de la comunidad no es válido.',
  'El mensaje no es válido.',
  'El mensaje es obligatorio.',
  'El mensaje es demasiado largo.',
  'El título del proyecto no es válido.',
  'El título del proyecto es obligatorio.',
  'El título del proyecto es demasiado largo.',
  'La descripción del proyecto es demasiado larga.',
  'Los cambios de configuración no son válidos.',
  'enabled debe ser booleano.',
  'keepConversationContext debe ser booleano.',
  'Las instrucciones del grupo superan el límite permitido.',
  'El asistente todavía no está inicializado en este grupo.',
  'LIRA todavía no está configurada en este grupo.',
  'El asistente no está activo en este grupo.',
  'La persona que quieres autorizar debe pertenecer al grupo.',
  'No se puede retirar al propietario del grupo.',
  'El campo groupId no es válido.',
  'El campo actorId no es válido.',
  'El campo message no es válido.',
  'El campo title no es válido.',
  'El campo name no es válido.',
  'El campo taskId no es válido.',
  'El campo groupName no es válido.',
  'El campo projectId no es válido.',
  'El campo newAdminId no es válido.',
  'El campo adminId no es válido.'
];

const GROUP_CHANNELS = new Set([
  'general',
  'ideas',
  'announcements',
  'projects',
  'lira'
]);

function getErrorStatus(error) {
  if (
    Number.isInteger(error.statusCode) &&
    error.statusCode >= 400 &&
    error.statusCode < 500
  ) {
    return error.statusCode;
  }

  if (FORBIDDEN_MESSAGES.includes(error.message)) return 403;
  if (NOT_FOUND_MESSAGES.includes(error.message)) return 404;

  if (
    error.message === 'El asistente todavía no está inicializado en este grupo.' ||
    error.message === 'LIRA todavía no está configurada en este grupo.' ||
    error.message === 'El asistente no está activo en este grupo.'
  ) {
    return 409;
  }

  if (CLIENT_ERROR_MESSAGES.includes(error.message)) return 400;

  if (
    typeof error.message === 'string' &&
    error.message.startsWith('El campo ')
  ) {
    return 400;
  }

  return 500;
}

async function execute(res, operation, successStatus = 200) {
  try {
    const result = await operation();

    return res.status(successStatus).json({
      success: true,
      result
    });
  } catch (error) {
    const status = getErrorStatus(error);

    if (status === 500) {
      console.error('[GROUPS_API_ERROR]', {
        code: error.code || 'GROUPS_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo completar la operación de grupos.'
      });
    }

    return res.status(status).json({
      success: false,
      error: error.message
    });
  }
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

function parseLimit(value) {
  if (value === undefined) return 50;

  if (typeof value !== 'string' || !/^\d+$/.test(value)) {
    return null;
  }

  const limit = Number(value);

  if (!Number.isInteger(limit) || limit < 1 || limit > 100) {
    return null;
  }

  return limit;
}

function parseChannel(value) {
  const channel = value === undefined ? 'general' : value;

  return typeof channel === 'string' && GROUP_CHANNELS.has(channel)
    ? channel
    : null;
}

async function getGroupMemberProfile(userId) {
  try {
    const db = getFirestore(getFirebaseApp());
    const snapshot = await db.collection('users').doc(userId).get();
    const data = snapshot.exists ? snapshot.data() || {} : {};

    return {
      displayName:
        typeof data.displayName === 'string' && data.displayName.trim()
          ? data.displayName.trim().slice(0, 100)
          : 'Miembro',
      liraId:
        typeof data.liraId === 'string'
          ? data.liraId.trim().slice(0, 64)
          : ''
    };
  } catch (error) {
    console.error('[GROUPS_PROFILE_LOOKUP_ERROR]', {
      code: error.code || 'PROFILE_LOOKUP_ERROR',
      message: error.message
    });

    return {
      displayName: 'Miembro',
      liraId: ''
    };
  }
}

// Crear una comunidad.
router.post('/groups', (req, res) => {
  const body = getBody(req);

  if (!body) {
    return res.status(400).json({
      success: false,
      error: 'Los datos de la comunidad no son válidos.'
    });
  }

  return execute(
    res,
    () => groupsStore.createGroup(req.user.uid, {
      name: body.name,
      description: body.description,
      visibility: body.visibility
    }),
    201
  );
});

// Consultar las comunidades del usuario autenticado.
router.get('/groups/mine', (req, res) =>
  execute(res, () => groupsStore.listMyGroups(req.user.uid))
);

// Explorar comunidades públicas.
router.get('/groups/public', (req, res) => {
  const limit = parseLimit(req.query.limit);

  if (limit === null) {
    return res.status(400).json({
      success: false,
      error: 'El límite de resultados no es válido.'
    });
  }

  return execute(res, () => groupsStore.listPublicGroups({ limit }));
});

// Consultar invitaciones recibidas.
router.get('/groups/invitations/mine', (req, res) =>
  execute(res, () => groupsStore.listMyInvitations(req.user.uid))
);

// Consultar una comunidad.
router.get('/groups/:groupId', (req, res) =>
  execute(
    res,
    () => groupsStore.getGroup(req.user.uid, req.params.groupId)
  )
);

// Solicitar ingreso a una comunidad pública.
router.post('/groups/:groupId/join-requests', (req, res) =>
  execute(
    res,
    () => groupsStore.requestJoin(req.user.uid, req.params.groupId),
    201
  )
);

// Consultar solicitudes pendientes con perfiles públicos básicos.
router.get('/groups/:groupId/join-requests', async (req, res) => {
  try {
    const requests = await groupsStore.listJoinRequests(
      req.user.uid,
      req.params.groupId
    );

    if (!requests.length) {
      return res.status(200).json({
        success: true,
        result: []
      });
    }

    const db = getFirestore(getFirebaseApp());
    const profileRefs = requests.map(request =>
      db.collection('users').doc(request.userId)
    );
    const profileSnapshots = await db.getAll(...profileRefs);
    const profilesById = new Map();

    for (const snapshot of profileSnapshots) {
      const data = snapshot.exists ? snapshot.data() : {};

      profilesById.set(snapshot.id, {
        displayName:
          typeof data.displayName === 'string'
            ? data.displayName
            : '',
        liraId:
          typeof data.liraId === 'string'
            ? data.liraId
            : '',
        photoUrl:
          typeof data.photoUrl === 'string'
            ? data.photoUrl
            : null
      });
    }

    const result = requests.map(request => ({
      id: request.id,
      userId: request.userId,
      status: request.status,
      createdAt: request.createdAt,
      profile: profilesById.get(request.userId) || {
        displayName: '',
        liraId: '',
        photoUrl: null
      }
    }));

    return res.status(200).json({
      success: true,
      result
    });
  } catch (error) {
    const status = getErrorStatus(error);

    if (status === 500) {
      console.error('[GROUPS_JOIN_REQUESTS_ERROR]', {
        code: error.code || 'GROUPS_JOIN_REQUESTS_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudieron consultar las solicitudes de ingreso.'
      });
    }

    return res.status(status).json({
      success: false,
      error: error.message
    });
  }
});

// Aprobar o rechazar una solicitud.
router.post(
  '/groups/:groupId/join-requests/:requestId/review',
  (req, res) => {
    const body = getBody(req);

    if (!body || !['approved', 'rejected'].includes(body.decision)) {
      return res.status(400).json({
        success: false,
        error: 'Debes indicar approved o rejected.'
      });
    }

    return execute(
      res,
      () => groupsStore.reviewJoinRequest(
        req.user.uid,
        req.params.groupId,
        req.params.requestId,
        body.decision
      )
    );
  }
);

// Crear una invitación para un usuario.
router.post('/groups/:groupId/invitations', (req, res) => {
  const body = getBody(req);

  if (
    !body ||
    typeof body.targetUserId !== 'string' ||
    !body.targetUserId.trim()
  ) {
    return res.status(400).json({
      success: false,
      error: 'Debes indicar el identificador del usuario invitado.'
    });
  }

  return execute(
    res,
    () => groupsStore.inviteUser(
      req.user.uid,
      req.params.groupId,
      body.targetUserId
    ),
    201
  );
});

// Responder a una invitación recibida.
router.post(
  '/groups/:groupId/invitations/:invitationId/respond',
  (req, res) => {
    const body = getBody(req);

    if (!body || !['accepted', 'declined'].includes(body.decision)) {
      return res.status(400).json({
        success: false,
        error: 'Debes indicar accepted o declined.'
      });
    }

    return execute(
      res,
      () => groupsStore.respondToInvitation(
        req.user.uid,
        req.params.groupId,
        req.params.invitationId,
        body.decision
      )
    );
  }
);

// Consultar miembros. Solo los miembros tienen acceso.
router.get('/groups/:groupId/members', (req, res) =>
  execute(
    res,
    () => groupsStore.listGroupMembers(req.user.uid, req.params.groupId)
  )
);

// Consultar mensajes persistentes de un canal.
router.get('/groups/:groupId/messages', (req, res) => {
  const channelId = parseChannel(req.query.channel);
  const limit = parseLimit(req.query.limit);

  if (channelId === null) {
    return res.status(400).json({
      success: false,
      error: 'El canal de la comunidad no es válido.'
    });
  }

  if (limit === null) {
    return res.status(400).json({
      success: false,
      error: 'El límite de resultados no es válido.'
    });
  }

  return execute(res, async () => {
    await groupsStore.listGroupMembers(
      req.user.uid,
      req.params.groupId
    );

    return groupMessagesStore.listMessages(
      req.params.groupId,
      channelId,
      limit
    );
  });
});

// Enviar un mensaje. El autor se obtiene del perfil autenticado.
router.post('/groups/:groupId/messages', (req, res) => {
  const body = getBody(req);

  if (!body || typeof body.message !== 'string') {
    return res.status(400).json({
      success: false,
      error: 'El mensaje no es válido.'
    });
  }

  const channelId = parseChannel(body.channelId);

  if (channelId === null) {
    return res.status(400).json({
      success: false,
      error: 'El canal de la comunidad no es válido.'
    });
  }

  if (channelId === 'lira') {
    return res.status(400).json({
      success: false,
      error: 'Los mensajes del canal LIRA deben enviarse mediante su conversación específica.'
    });
  }

  return execute(res, async () => {
    await groupsStore.listGroupMembers(
      req.user.uid,
      req.params.groupId
    );

    const profile = await getGroupMemberProfile(req.user.uid);

    return groupMessagesStore.createMessage({
      groupId: req.params.groupId,
      channelId,
      userId: req.user.uid,
      author: profile.displayName,
      liraId: profile.liraId,
      message: body.message
    });
  }, 201);
});

// Consultar los proyectos compartidos de una comunidad.
router.get('/groups/:groupId/community-projects', (req, res) =>
  execute(res, async () => {
    await groupsStore.listGroupMembers(
      req.user.uid,
      req.params.groupId
    );

    return groupProjectsStore.listProjects(req.params.groupId);
  })
);

// Crear un proyecto comunitario. Solo OWNER y ADMIN pueden publicarlo.
router.post('/groups/:groupId/community-projects', (req, res) => {
  const body = getBody(req);

  if (!body || typeof body.title !== 'string') {
    return res.status(400).json({
      success: false,
      error: 'El título del proyecto no es válido.'
    });
  }

  return execute(res, async () => {
    const members = await groupsStore.listGroupMembers(
      req.user.uid,
      req.params.groupId
    );

    const currentMember = members.find(member =>
      member.userId === req.user.uid
    );

    if (
      !currentMember ||
      !['OWNER', 'ADMIN'].includes(currentMember.role)
    ) {
      const error = new Error(
        'No tienes permisos para administrar esta comunidad.'
      );
      error.statusCode = 403;
      throw error;
    }

    const profile = await getGroupMemberProfile(req.user.uid);

    return groupProjectsStore.createProject({
      groupId: req.params.groupId,
      userId: req.user.uid,
      creatorName: profile.displayName,
      title: body.title,
      description: body.description
    });
  }, 201);
});
// ============================================================
// LIRA GROUP ASSISTANT
// Rutas del asistente compartido de cada comunidad.
// ============================================================

// Inicializar LIRA en una comunidad.
// El nombre se obtiene desde el servidor, no desde Android.
router.post('/groups/:groupId/lira/initialize', (req, res) =>
  execute(res, async () => {
    const group = await groupsStore.getGroup(
      req.user.uid,
      req.params.groupId
    );

    return groupAssistant.initializeGroup({
      groupId: req.params.groupId,
      groupName: group.name,
      actorId: req.user.uid
    });
  }, 201)
);

// Consultar ajustes de LIRA.
// El módulo exige autorización administrativa.
router.get('/groups/:groupId/lira/settings', (req, res) =>
  execute(res, () =>
    groupAssistant.getGroupSettings({
      groupId: req.params.groupId,
      actorId: req.user.uid
    })
  )
);

// Actualizar ajustes de LIRA.
// Solo se aceptan los campos permitidos por el módulo.
router.patch('/groups/:groupId/lira/settings', (req, res) => {
  const body = getBody(req);

  if (!body) {
    return res.status(400).json({
      success: false,
      error: 'Los cambios de configuración no son válidos.'
    });
  }

  return execute(res, () =>
    groupAssistant.updateGroupSettings({
      groupId: req.params.groupId,
      actorId: req.user.uid,
      changes: body
    })
  );
});

// Enviar un mensaje a LIRA dentro del canal público #lira.
// El mensaje y la respuesta se guardan en el historial compartido.
router.post('/groups/:groupId/lira/messages', (req, res) => {
  const body = getBody(req);

  if (
    !body ||
    typeof body.message !== 'string' ||
    !body.message.trim() ||
    body.message.length > 10000
  ) {
    return res.status(400).json({
      success: false,
      error: 'El mensaje no es válido.'
    });
  }

  return execute(res, async () => {
    const groupId = req.params.groupId;
    const actorId = req.user.uid;

    // El motor verifica la membresía y procesa el mensaje.
    const result = await groupAssistant.processMessage({
      groupId,
      actorId,
      message: body.message
    });

    // Si LIRA está desactivada, no se registra un intercambio
    // que no llegó a procesarse.
    if (!result || result.enabled !== true) {
      return result;
    }

    // La identidad del miembro procede de Firebase.
    const profile = await getGroupMemberProfile(actorId);

    // Se guarda la intervención del miembro en #lira.
    await groupMessagesStore.createLiraMemberMessage({
      groupId,
      userId: actorId,
      author: profile.displayName,
      message: body.message
    });

    // Se guarda la respuesta de la inteligencia central.
    await groupMessagesStore.createLiraMessage({
      groupId,
      message: result.reply
    });

    // Se conserva el formato que espera el cliente Android.
    return result;
  });
});

// ============================================================
// CONVERSACIÓN PRIVADA DEL PANEL ADMINISTRATIVO
// ============================================================

// Consultar el historial privado del panel de administración.
// Este historial nunca se publica en el canal #lira.
router.get('/groups/:groupId/lira/admin/messages', (req, res) =>
  execute(res, () =>
    groupAssistant.getGroupAdminHistory({
      groupId: req.params.groupId,
      actorId: req.user.uid
    })
  )
);

// Enviar un mensaje a LIRA desde el panel administrativo.
router.post('/groups/:groupId/lira/admin/messages', (req, res) => {
  const body = getBody(req);

  if (
    !body ||
    typeof body.message !== 'string' ||
    !body.message.trim() ||
    body.message.length > 10000
  ) {
    return res.status(400).json({
      success: false,
      error: 'El mensaje no es válido.'
    });
  }

  return execute(res, () =>
    groupAssistant.processAdminMessage({
      groupId: req.params.groupId,
      actorId: req.user.uid,
      message: body.message
    })
  );
});

// ============================================================
// ADMINISTRADORES AUTORIZADOS DE LIRA
// ============================================================

// Autorizar a un miembro para administrar LIRA.
// El motor comprueba que quien ejecuta la acción tenga permisos
// y que la persona autorizada pertenezca a la comunidad.
router.post('/groups/:groupId/lira/admins', (req, res) => {
  const body = getBody(req);

  if (
    !body ||
    typeof body.newAdminId !== 'string' ||
    !body.newAdminId.trim() ||
    body.newAdminId.trim().length > 128
  ) {
    return res.status(400).json({
      success: false,
      error: 'El identificador del nuevo administrador no es válido.'
    });
  }

  return execute(res, () =>
    groupAssistant.addGroupAdmin({
      groupId: req.params.groupId,
      actorId: req.user.uid,
      newAdminId: body.newAdminId
    }),
    201
  );
});

// Retirar la autorización administrativa de LIRA.
// No elimina a la persona de la comunidad ni modifica su rol general.
router.delete(
  '/groups/:groupId/lira/admins/:adminId',
  (req, res) =>
    execute(res, () =>
      groupAssistant.removeGroupAdmin({
        groupId: req.params.groupId,
        actorId: req.user.uid,
        adminId: req.params.adminId
      })
    )
);

// Consultar el espacio compartido de trabajo de LIRA.
router.get('/groups/:groupId/lira/workspace', (req, res) =>
  execute(res, () =>
    groupAssistant.getGroupWorkspace({
      groupId: req.params.groupId,
      actorId: req.user.uid
    })
  )
);

// Crear una tarea compartida mediante LIRA.
router.post('/groups/:groupId/lira/tasks', (req, res) => {
  const body = getBody(req);

  if (
    !body ||
    typeof body.title !== 'string' ||
    !body.title.trim()
  ) {
    return res.status(400).json({
      success: false,
      error: 'El título de la tarea es obligatorio.'
    });
  }

  if (body.title.trim().length > 200) {
    return res.status(400).json({
      success: false,
      error: 'El título de la tarea es demasiado largo.'
    });
  }

  if (
    body.description !== undefined &&
    typeof body.description !== 'string'
  ) {
    return res.status(400).json({
      success: false,
      error: 'La descripción de la tarea no es válida.'
    });
  }

  if (
    typeof body.description === 'string' &&
    body.description.length > 5000
  ) {
    return res.status(400).json({
      success: false,
      error: 'La descripción de la tarea es demasiado larga.'
    });
  }

  if (
    body.projectId !== undefined &&
    body.projectId !== null &&
    typeof body.projectId !== 'string'
  ) {
    return res.status(400).json({
      success: false,
      error: 'El identificador del proyecto no es válido.'
    });
  }

  return execute(res, () =>
    groupAssistant.createGroupTask({
      groupId: req.params.groupId,
      actorId: req.user.uid,
      title: body.title,
      description: body.description,
      projectId: body.projectId
    }),
    201
  );
});

// Marcar una tarea compartida como completada.
router.patch(
  '/groups/:groupId/lira/tasks/:taskId/complete',
  (req, res) =>
    execute(res, () =>
      groupAssistant.completeGroupTask({
        groupId: req.params.groupId,
        actorId: req.user.uid,
        taskId: req.params.taskId
      })
    )
);

// Crear un proyecto compartido mediante LIRA.
router.post('/groups/:groupId/lira/projects', (req, res) => {
  const body = getBody(req);

  if (
    !body ||
    typeof body.name !== 'string' ||
    !body.name.trim()
  ) {
    return res.status(400).json({
      success: false,
      error: 'El nombre del proyecto es obligatorio.'
    });
  }

  if (body.name.trim().length > 200) {
    return res.status(400).json({
      success: false,
      error: 'El nombre del proyecto es demasiado largo.'
    });
  }

  if (
    body.description !== undefined &&
    typeof body.description !== 'string'
  ) {
    return res.status(400).json({
      success: false,
      error: 'La descripción del proyecto no es válida.'
    });
  }

  if (
    typeof body.description === 'string' &&
    body.description.length > 5000
  ) {
    return res.status(400).json({
      success: false,
      error: 'La descripción del proyecto es demasiado larga.'
    });
  }

  if (
    body.repository !== undefined &&
    body.repository !== null &&
    typeof body.repository !== 'string'
  ) {
    return res.status(400).json({
      success: false,
      error: 'El repositorio del proyecto no es válido.'
    });
  }

  return execute(res, () =>
    groupAssistant.createGroupProject({
      groupId: req.params.groupId,
      actorId: req.user.uid,
      name: body.name,
      description: body.description,
      repository: body.repository
    }),
    201
  );
});

module.exports = router;
