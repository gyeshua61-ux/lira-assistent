'use strict';

const crypto = require('node:crypto');

const {
  getFirestore,
  FieldValue
} = require('firebase-admin/firestore');

const {
  getFirebaseApp
} = require('./auth');

const NOTIFICATION_TYPES = new Set([
  'follow',
  'follow_request',
  'like',
  'comment',
  'reply',
  'mention'
]);

const MAX_TEXT_LENGTH = 500;
const MAX_ID_LENGTH = 150;

function getDatabase() {
  return getFirestore(getFirebaseApp());
}

function normalizeText(value, maxLength = MAX_TEXT_LENGTH) {
  if (typeof value !== 'string') return '';

  return value.trim().slice(0, maxLength);
}

function normalizeUid(value) {
  if (typeof value !== 'string') return null;

  const uid = value.trim();

  return uid && uid.length <= MAX_ID_LENGTH
    ? uid
    : null;
}

function createStableId(value) {
  return crypto
    .createHash('sha256')
    .update(String(value))
    .digest('hex');
}

function normalizeActor(actor) {
  const source = actor || {};

  return {
    uid: normalizeUid(source.uid) || '',
    liraId: normalizeText(source.liraId, 40),
    displayName: normalizeText(source.displayName, 80),
    photoUrl: normalizeText(source.photoUrl, 512) || null
  };
}

function normalizeTarget(target) {
  const source = target || {};

  return {
    type: normalizeText(source.type, 40),
    id: normalizeText(source.id, MAX_ID_LENGTH),
    ownerUid: normalizeUid(source.ownerUid) || ''
  };
}

function validateNotification(input) {
  if (!input || typeof input !== 'object') {
    throw new TypeError(
      'Los datos de la notificación no son válidos.'
    );
  }

  const recipientUid = normalizeUid(input.recipientUid);
  const actor = normalizeActor(input.actor);
  const type = normalizeText(input.type, 40);
  const target = normalizeTarget(input.target);

  if (!recipientUid) {
    throw new TypeError(
      'El destinatario de la notificación no es válido.'
    );
  }

  if (!actor.uid) {
    throw new TypeError(
      'El autor de la notificación no es válido.'
    );
  }

  if (recipientUid === actor.uid) {
    return null;
  }

  if (!NOTIFICATION_TYPES.has(type)) {
    throw new TypeError(
      'El tipo de notificación no está permitido.'
    );
  }

  if (!target.type || !target.id) {
    throw new TypeError(
      'El destino de la notificación no es válido.'
    );
  }

  return {
    recipientUid,
    actor,
    type,
    target,
    message: normalizeText(input.message),
    groupKey: normalizeText(input.groupKey, 200)
  };
}

/**
 * Crea una notificación individual.
 *
 * notificationId permite que el mismo evento no se
 * almacene varias veces cuando una operación se repite.
 */
async function createNotification(input, options = {}) {
  const data = validateNotification(input);

  if (!data) {
    return {
      created: false,
      reason: 'self_notification'
    };
  }

  const db = options.db || getDatabase();

  const notificationId = normalizeText(
    options.notificationId,
    MAX_ID_LENGTH
  );

  const reference = notificationId
    ? db.collection('users')
        .doc(data.recipientUid)
        .collection('notifications')
        .doc(notificationId)
    : db.collection('users')
        .doc(data.recipientUid)
        .collection('notifications')
        .doc();

  const snapshot = await reference.get();

  if (snapshot.exists) {
    return {
      created: false,
      notificationId: reference.id
    };
  }

  await reference.create({
    type: data.type,
    actor: data.actor,
    target: data.target,
    message: data.message,
    groupKey: data.groupKey || null,
    isRead: false,
    createdAt: FieldValue.serverTimestamp(),
    updatedAt: FieldValue.serverTimestamp()
  });

  return {
    created: true,
    notificationId: reference.id
  };
}

/**
 * Registra un Me gusta.
 *
 * Cada autor genera un evento único por publicación.
 * groupKey permite agrupar los eventos de una misma
 * publicación en el centro de notificaciones.
 */
async function createLikeNotification(input, options = {}) {
  const data = validateNotification({
    ...input,
    type: 'like',
    target: {
      ...input?.target,
      type: 'post'
    }
  });

  if (!data) {
    return {
      created: false,
      reason: 'self_notification'
    };
  }

  const db = options.db || getDatabase();

  const groupKey = createStableId(
    `${data.recipientUid}:${data.target.ownerUid}:${data.target.id}`
  );

  const notificationId = createStableId(
    `${groupKey}:${data.actor.uid}`
  );

  return createNotification({
    ...input,
    type: 'like',
    target: data.target,
    groupKey
  }, {
    db,
    notificationId
  });
}

/**
 * Notificación de nuevo seguidor.
 */
async function createFollowNotification(input, options = {}) {
  return createNotification({
    ...input,
    type: 'follow',
    target: {
      type: 'profile',
      id: input?.actor?.uid || '',
      ownerUid: input?.actor?.uid || ''
    }
  }, options);
}

/**
 * Notificación de solicitud para seguir una cuenta privada.
 */
async function createFollowRequestNotification(input, options = {}) {
  return createNotification({
    ...input,
    type: 'follow_request',
    target: {
      type: 'profile',
      id: input?.actor?.uid || '',
      ownerUid: input?.actor?.uid || ''
    }
  }, options);
}

/**
 * Notificación de comentario.
 */
async function createCommentNotification(input, options = {}) {
  return createNotification({
    ...input,
    type: 'comment',
    target: {
      ...input?.target,
      type: 'post'
    }
  }, options);
}

/**
 * Notificación de respuesta a un comentario.
 */
async function createReplyNotification(input, options = {}) {
  return createNotification({
    ...input,
    type: 'reply',
    target: {
      ...input?.target,
      type: 'comment'
    }
  }, options);
}

/**
 * Notificaciones de menciones.
 *
 * Evita duplicar destinatarios y omite al propio autor.
 */
async function createMentionNotifications(input, options = {}) {
  const recipientUids = Array.isArray(input?.recipientUids)
    ? [...new Set(input.recipientUids.map(normalizeUid).filter(Boolean))]
    : [];

  const actor = normalizeActor(input?.actor);

  const recipients = recipientUids.filter(
    uid => uid !== actor.uid
  );

  const results = await Promise.all(
    recipients.map(recipientUid =>
      createNotification({
        recipientUid,
        actor,
        type: 'mention',
        target: input.target,
        message: input.message
      }, {
        ...options,
        notificationId: createStableId(
          `mention:${recipientUid}:${actor.uid}:${input.target?.id || ''}`
        )
      })
    )
  );

  return {
    total: results.length,
    created: results.filter(result => result.created).length,
    results
  };
}

module.exports = {
  NOTIFICATION_TYPES,
  createNotification,
  createLikeNotification,
  createFollowNotification,
  createFollowRequestNotification,
  createCommentNotification,
  createReplyNotification,
  createMentionNotifications
};
