'use strict';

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
  NOTIFICATION_TYPES
} = require('./notifications-service');

const router = express.Router();

const DEFAULT_PAGE_SIZE = 20;
const MAX_PAGE_SIZE = 50;
const MAX_DOCUMENT_ID_LENGTH = 150;
const WRITE_BATCH_SIZE = 450;
const FIRESTORE_IN_LIMIT = 30;

router.use(requireAuth);

function getDatabase() {
  return getFirestore(getFirebaseApp());
}

function normalizePageSize(value) {
  const parsed = Number(value);

  if (!Number.isInteger(parsed) || parsed < 1) {
    return DEFAULT_PAGE_SIZE;
  }

  return Math.min(parsed, MAX_PAGE_SIZE);
}

function normalizeDocumentId(value) {
  if (
    typeof value !== 'string' ||
    !value.trim() ||
    value.trim().length > MAX_DOCUMENT_ID_LENGTH ||
    value.includes('/')
  ) {
    return null;
  }

  return value.trim();
}

function serializeTimestamp(value) {
  if (!value || typeof value.toDate !== 'function') {
    return null;
  }

  return value.toDate().toISOString();
}

function serializeNotification(document) {
  const data = document.data() || {};

  return {
    id: document.id,
    type: data.type || '',
    actor: data.actor || null,
    target: data.target || null,
    message: data.message || '',
    groupKey: data.groupKey || null,
    isRead: data.isRead === true,
    createdAt: serializeTimestamp(data.createdAt),
    updatedAt: serializeTimestamp(data.updatedAt),
    readAt: serializeTimestamp(data.readAt)
  };
}

/**
 * Agrupa los Me gusta de la página actual por publicación.
 * Conserva los IDs individuales de los eventos.
 */
function groupLikeNotifications(notifications) {
  const output = [];
  const groups = new Map();

  for (const notification of notifications) {
    if (
      notification.type !== 'like' ||
      !notification.groupKey
    ) {
      output.push(notification);
      continue;
    }

    let group = groups.get(notification.groupKey);

    if (!group) {
      group = {
        id: notification.groupKey,
        type: 'like',
        groupKey: notification.groupKey,
        target: notification.target,
        actors: [],
        notificationIds: [],
        actorCount: 0,
        unreadCount: 0,
        isRead: true,
        createdAt: notification.createdAt,
        updatedAt: notification.updatedAt
      };

      groups.set(notification.groupKey, group);
      output.push(group);
    }

    group.actors.push(notification.actor);
    group.notificationIds.push(notification.id);

    if (
      notification.createdAt &&
      (!group.createdAt ||
        notification.createdAt > group.createdAt)
    ) {
      group.createdAt = notification.createdAt;
    }

    if (
      notification.updatedAt &&
      (!group.updatedAt ||
        notification.updatedAt > group.updatedAt)
    ) {
      group.updatedAt = notification.updatedAt;
    }
  }

  return {
    notifications: output,
    groups
  };
}

/**
 * Completa los grupos con todos los eventos de esa publicación
 * pertenecientes al usuario autenticado.
 *
 * Firestore admite hasta 30 valores por consulta "in".
 */
async function enrichLikeGroups(collection, groups) {
  const groupKeys = [...groups.keys()];

  if (!groupKeys.length) {
    return;
  }

  for (
    let index = 0;
    index < groupKeys.length;
    index += FIRESTORE_IN_LIMIT
  ) {
    const chunk = groupKeys.slice(
      index,
      index + FIRESTORE_IN_LIMIT
    );

    const snapshot = await collection
      .where('type', '==', 'like')
      .where('groupKey', 'in', chunk)
      .get();

    for (const document of snapshot.docs) {
      const data = document.data() || {};
      const group = groups.get(data.groupKey);

      if (!group) continue;

      group.actorCount += 1;

      if (data.isRead !== true) {
        group.unreadCount += 1;
        group.isRead = false;
      }

      const actor = data.actor || null;

      if (
        actor &&
        group.actors.length < 5 &&
        !group.actors.some(item => item?.uid === actor.uid)
      ) {
        group.actors.push(actor);
      }

      const createdAt = serializeTimestamp(data.createdAt);

      if (
        createdAt &&
        (!group.createdAt || createdAt > group.createdAt)
      ) {
        group.createdAt = createdAt;
      }
    }
  }
}

function sendServerError(res, error, tag, message) {
  console.error(`[${tag}]`, {
    code: error.code || tag,
    message: error.message
  });

  return res.status(error.statusCode || 500).json({
    success: false,
    error: error.statusCode
      ? message
      : 'Ha ocurrido un error al procesar las notificaciones.'
  });
}

/**
 * GET /notifications
 *
 * Parámetros:
 * limit: cantidad de eventos por página (1-50).
 * cursor: ID del último documento de la página anterior.
 * type: tipo de notificación.
 * unreadOnly: true para mostrar solo las no leídas.
 */
router.get('/notifications', async (req, res) => {
  try {
    const db = getDatabase();
    const uid = req.user.uid;
    const pageSize = normalizePageSize(req.query.limit);

    const type = typeof req.query.type === 'string'
      ? req.query.type.trim()
      : 'all';

    const unreadOnly = req.query.unreadOnly === 'true';

    if (type !== 'all' && !NOTIFICATION_TYPES.has(type)) {
      return res.status(400).json({
        success: false,
        error: 'El filtro de notificaciones no es válido.'
      });
    }

    const collection = db
      .collection('users')
      .doc(uid)
      .collection('notifications');

    let query = collection.orderBy('createdAt', 'desc');

    if (type !== 'all') {
      query = query.where('type', '==', type);
    }

    if (unreadOnly) {
      query = query.where('isRead', '==', false);
    }

    const cursor = req.query.cursor
      ? normalizeDocumentId(req.query.cursor)
      : null;

    if (req.query.cursor && !cursor) {
      return res.status(400).json({
        success: false,
        error: 'El cursor de paginación no es válido.'
      });
    }

    if (cursor) {
      const cursorSnapshot = await collection
        .doc(cursor)
        .get();

      if (!cursorSnapshot.exists) {
        return res.status(400).json({
          success: false,
          error: 'El cursor de paginación ya no existe.'
        });
      }
      
      query = query.startAfter(cursorSnapshot);
    }

    const snapshot = await query
      .limit(pageSize + 1)
      .get();

    const hasMore = snapshot.docs.length > pageSize;

    const pageDocuments = hasMore
      ? snapshot.docs.slice(0, pageSize)
      : snapshot.docs;

    const events = pageDocuments.map(serializeNotification);

    const grouped = groupLikeNotifications(events);

    await enrichLikeGroups(
      collection,
      grouped.groups
    );

    return res.json({
      success: true,
      result: {
        notifications: grouped.notifications,
        pagination: {
          limit: pageSize,
          hasMore,
          nextCursor: hasMore
            ? pageDocuments[pageDocuments.length - 1].id
            : null
        },
        filters: {
          type,
          unreadOnly
        }
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'NOTIFICATIONS_LIST_ERROR',
      'No se pudieron consultar las notificaciones.'
    );
  }
});

/**
 * GET /notifications/unread-count
 *
 * Devuelve el total de eventos no leídos.
 */
router.get('/notifications/unread-count', async (req, res) => {
  try {
    const unreadQuery = getDatabase()
      .collection('users')
      .doc(req.user.uid)
      .collection('notifications')
      .where('isRead', '==', false);

    const snapshot = await unreadQuery.count().get();

    return res.json({
      success: true,
      result: {
        unreadCount: snapshot.data().count
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'NOTIFICATIONS_UNREAD_COUNT_ERROR',
      'No se pudo consultar el contador de notificaciones.'
    );
  }
});

/**
 * PATCH /notifications/:notificationId/read
 *
 * Marca un evento individual como leído.
 */
router.patch(
  '/notifications/:notificationId/read',
  async (req, res) => {
    try {
      const notificationId = normalizeDocumentId(
        req.params.notificationId
      );

      if (!notificationId) {
        return res.status(400).json({
          success: false,
          error: 'El identificador de la notificación no es válido.'
        });
      }

      const reference = getDatabase()
        .collection('users')
        .doc(req.user.uid)
        .collection('notifications')
        .doc(notificationId);

      const snapshot = await reference.get();

      if (!snapshot.exists) {
        return res.status(404).json({
          success: false,
          error: 'No se encontró la notificación.'
        });
      }

      if (snapshot.data()?.isRead !== true) {
        await reference.update({
          isRead: true,
          readAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp()
        });
      }

      return res.json({
        success: true,
        result: {
          notificationId,
          isRead: true
        }
      });
    } catch (error) {
      return sendServerError(
        res,
        error,
        'NOTIFICATION_MARK_READ_ERROR',
        'No se pudo marcar la notificación como leída.'
      );
    }
  }
);

/**
 * PATCH /notifications/groups/:groupKey/read
 *
 * Marca como leídos todos los eventos de un grupo de Me gusta.
 */
router.patch(
  '/notifications/groups/:groupKey/read',
  async (req, res) => {
    try {
      const groupKey = normalizeDocumentId(
        req.params.groupKey
      );

      if (!groupKey) {
        return res.status(400).json({
          success: false,
          error: 'El identificador del grupo no es válido.'
        });
      }

      const collection = getDatabase()
        .collection('users')
        .doc(req.user.uid)
        .collection('notifications');

      let updatedCount = 0;

      while (true) {
        const snapshot = await collection
          .where('type', '==', 'like')
          .where('groupKey', '==', groupKey)
          .where('isRead', '==', false)
          .limit(WRITE_BATCH_SIZE)
          .get();

        if (snapshot.empty) {
          break;
        }

        const batch = getDatabase().batch();
        const timestamp = FieldValue.serverTimestamp();

        for (const document of snapshot.docs) {
          batch.update(document.ref, {
            isRead: true,
            readAt: timestamp,
            updatedAt: timestamp
          });
        }

        await batch.commit();
        updatedCount += snapshot.size;

        if (snapshot.size < WRITE_BATCH_SIZE) {
          break;
        }
      }

      return res.json({
        success: true,
        result: {
          groupKey,
          updatedCount,
          isRead: true
        }
      });
    } catch (error) {
      return sendServerError(
        res,
        error,
        'NOTIFICATION_GROUP_MARK_READ_ERROR',
        'No se pudo marcar el grupo como leído.'
      );
    }
  }
);

/**
 * PATCH /notifications/read-all
 *
 * Marca todas las notificaciones de la cuenta como leídas.
 * Utiliza lotes de 450 escrituras para respetar el límite
 * de Firestore.
 */
router.patch('/notifications/read-all', async (req, res) => {
  try {
    const db = getDatabase();

    const collection = db
      .collection('users')
      .doc(req.user.uid)
      .collection('notifications');

    let updatedCount = 0;

    while (true) {
      const snapshot = await collection
        .where('isRead', '==', false)
        .limit(WRITE_BATCH_SIZE)
        .get();

      if (snapshot.empty) {
        break;
      }

      const batch = db.batch();
      const timestamp = FieldValue.serverTimestamp();

      for (const document of snapshot.docs) {
        batch.update(document.ref, {
          isRead: true,
          readAt: timestamp,
          updatedAt: timestamp
        });
      }

      await batch.commit();
      updatedCount += snapshot.size;

      if (snapshot.size < WRITE_BATCH_SIZE) {
        break;
      }
    }

    return res.json({
      success: true,
      result: {
        updatedCount,
        allRead: true
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'NOTIFICATIONS_MARK_ALL_READ_ERROR',
      'No se pudieron marcar todas las notificaciones como leídas.'
    );
  }
});

module.exports = router;
