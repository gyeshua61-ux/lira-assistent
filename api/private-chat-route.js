'use strict';

const express = require('express');
const crypto = require('crypto');

const {
  getFirestore,
  FieldValue
} = require('firebase-admin/firestore');

const {
  getFirebaseApp,
  requireAuth
} = require('./auth');

const router = express.Router();

router.use(requireAuth);

let database = null;

function getDatabase() {
  if (!database) {
    database = getFirestore(getFirebaseApp());
  }

  return database;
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

function createConversationId(uidA, uidB) {
  const participants = [uidA, uidB].sort();

  return crypto
    .createHash('sha256')
    .update(participants.join(':'))
    .digest('hex');
}

function timestampToIso(value) {
  if (!value) {
    return null;
  }

  if (typeof value.toDate === 'function') {
    return value.toDate().toISOString();
  }

  return null;
}

function buildParticipantProfile(uid, profile) {
  return {
    uid,
    liraId: profile.liraId || '',
    displayName: profile.displayName || 'Usuario LIRA',
    photoUrl: profile.photoUrl || null
  };
}

function isConversationMember(conversation, uid) {
  return Array.isArray(conversation.participantUids) &&
    conversation.participantUids.includes(uid);
}

function buildConversationResult(
  conversationId,
  conversation,
  currentUid,
  memberState = {}
) {
  const otherUid = conversation.participantUids.find(uid => uid !== currentUid);
  const profiles = conversation.participantProfiles || {};
  const otherProfile = profiles[otherUid] || {};
  const lastMessageAt = timestampToIso(conversation.lastMessageAt);
  const lastReadAt = timestampToIso(memberState.lastReadAt);
  const isUnread = Boolean(
    conversation.lastMessageSenderUid &&
    conversation.lastMessageSenderUid !== currentUid &&
    lastMessageAt &&
    (!lastReadAt || Date.parse(lastMessageAt) > Date.parse(lastReadAt))
  );
  return {
    conversationId,
    participant: {
      uid: otherUid,
      liraId: otherProfile.liraId || '',
      displayName: otherProfile.displayName || 'Usuario LIRA',
      photoUrl: otherProfile.photoUrl || null
    },
    lastMessage: conversation.lastMessage || '',
    lastMessageSenderUid: conversation.lastMessageSenderUid || null,
    lastMessageAt,
    createdAt: timestampToIso(conversation.createdAt),
    updatedAt: timestampToIso(conversation.updatedAt),
    isFavorite: memberState.isFavorite === true,
    isArchived: memberState.isArchived === true,
    isUnread
  };
}

// Listar conversaciones del usuario autenticado.
router.get('/private-chat/conversations', async (req, res) => {
  try {
    const db = getDatabase();

    const snapshot = await db
      .collection('privateConversations')
      .where('participantUids', 'array-contains', req.user.uid)
      .limit(100)
      .get();

    const conversations = await Promise.all(
      snapshot.docs.map(async document => {
        const memberStateSnapshot = await document.ref
          .collection('memberStates')
          .doc(req.user.uid)
          .get();
        return buildConversationResult(
          document.id,
          document.data(),
          req.user.uid,
          memberStateSnapshot.data() || {}
        );
      })
    );

    conversations.sort((a, b) => {
      return (b.lastMessageAt || b.createdAt || '')
        .localeCompare(a.lastMessageAt || a.createdAt || '');
    });

    return res.json({
      success: true,
      result: {
        conversations
      }
    });

  } catch (error) {
    console.error('[PRIVATE_CHAT_LIST_ERROR]', {
      code: error.code || 'PRIVATE_CHAT_LIST_ERROR',
      message: error.message
    });

    return res.status(500).json({
           success: false,
      error: 'No se pudieron consultar tus conversaciones.'
    });
  }
});

// Actualizar preferencias individuales y lectura.
router.post(
  '/private-chat/conversations/:conversationId/preferences',
  async (req, res) => {
    const conversationId = String(req.params.conversationId || '');
    if (!/^[a-f0-9]{64}$/.test(conversationId)) {
      return res.status(400).json({ success: false, error: 'El identificador de conversación no es válido.' });
    }
    const body = req.body || {};
    const updates = {};
    if (typeof body.isFavorite === 'boolean') updates.isFavorite = body.isFavorite;
    if (typeof body.isArchived === 'boolean') updates.isArchived = body.isArchived;
    if (body.markRead === true) updates.markRead = true;
    if (!Object.keys(updates).length) {
      return res.status(400).json({ success: false, error: 'No se indicó ninguna preferencia válida.' });
    }
    try {
      const db = getDatabase();
      const conversationRef = db.collection('privateConversations').doc(conversationId);
      const memberStateRef = conversationRef.collection('memberStates').doc(req.user.uid);
      await db.runTransaction(async transaction => {
        const conversationSnapshot = await transaction.get(conversationRef);
        if (!conversationSnapshot.exists) {
          const error = new Error('La conversación no existe.');
          error.statusCode = 404;
          throw error;
        }
        const conversation = conversationSnapshot.data() || {};
        if (!isConversationMember(conversation, req.user.uid)) {
          const error = new Error('No tienes permiso para modificar esta conversación.');
          error.statusCode = 403;
          throw error;
        }
        const stateSnapshot = await transaction.get(memberStateRef);
        const nextState = { ...(stateSnapshot.data() || {}) };
        if (typeof updates.isFavorite === 'boolean') nextState.isFavorite = updates.isFavorite;
        if (typeof updates.isArchived === 'boolean') nextState.isArchived = updates.isArchived;
        if (updates.markRead) nextState.lastReadAt = FieldValue.serverTimestamp();
        transaction.set(memberStateRef, nextState, { merge: true });
      });
      const [savedConversation, savedMemberState] = await Promise.all([
        conversationRef.get(),
        memberStateRef.get()
      ]);
      return res.json({
        success: true,
        result: buildConversationResult(
          conversationId,
          savedConversation.data() || {},
          req.user.uid,
          savedMemberState.data() || {}
        )
      });
    } catch (error) {
      if ([403, 404].includes(error.statusCode)) {
        return res.status(error.statusCode).json({ success: false, error: error.message });
      }
      console.error('[PRIVATE_CHAT_PREFERENCES_ERROR]', {
        code: error.code || 'PRIVATE_CHAT_PREFERENCES_ERROR',
        message: error.message
      });
      return res.status(500).json({
        success: false,
        error: 'No se pudieron guardar las preferencias de la conversación.'
      });
    }
  }
);

// Crear o recuperar una conversación mediante un identificador LIRA.
router.post('/private-chat/conversations', async (req, res) => {
  const normalizedLiraId = normalizeLiraId(
    req.body && req.body.recipientLiraId
  );

  if (!normalizedLiraId) {
    return res.status(400).json({
      success: false,
      error: 'Debes indicar un identificador LIRA válido.'
    });
  }

  try {
    const db = getDatabase();

    const identifierSnapshot = await db
      .collection('liraIds')
      .doc(normalizedLiraId)
      .get();

    if (!identifierSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró esa cuenta LIRA.'
      });
    }

    const identifier = identifierSnapshot.data() || {};
    const recipientUid = identifier.uid;

    if (!recipientUid || typeof recipientUid !== 'string') {
      return res.status(404).json({
        success: false,
        error: 'No se encontró esa cuenta LIRA.'
      });
    }

    if (recipientUid === req.user.uid) {
      return res.status(400).json({
        success: false,
        error: 'No puedes iniciar una conversación contigo mismo.'
      });
    }

    const currentProfileSnapshot = await db
      .collection('users')
      .doc(req.user.uid)
      .get();

    const recipientProfileSnapshot = await db
      .collection('users')
      .doc(recipientUid)
      .get();

    if (
      !currentProfileSnapshot.exists ||
      !recipientProfileSnapshot.exists
    ) {
      return res.status(404).json({
        success: false,
        error: 'No se pudieron recuperar los perfiles de ambas cuentas.'
      });
    }

    const currentProfile = currentProfileSnapshot.data() || {};
    const recipientProfile = recipientProfileSnapshot.data() || {};

    const conversationId = createConversationId(
      req.user.uid,
      recipientUid
    );

    const conversationRef = db
      .collection('privateConversations')
      .doc(conversationId);

    await db.runTransaction(async transaction => {
      const conversationSnapshot = await transaction.get(
        conversationRef
      );

      if (conversationSnapshot.exists) {
        const existing = conversationSnapshot.data() || {};
                if (
          !isConversationMember(existing, req.user.uid) ||
          !isConversationMember(existing, recipientUid)
        ) {
          const error = new Error(
            'La conversación existente no tiene participantes válidos.'
          );

          error.statusCode = 409;
          throw error;
        }

        return;
      }

      transaction.set(conversationRef, {
        participantUids: [
          req.user.uid,
          recipientUid
        ].sort(),

        participantProfiles: {
          [req.user.uid]: buildParticipantProfile(
            req.user.uid,
            currentProfile
          ),
          [recipientUid]: buildParticipantProfile(
            recipientUid,
            recipientProfile
          )
        },

        lastMessage: '',
        lastMessageSenderUid: null,
        lastMessageAt: null,
        createdAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp()
      });
    });

    const savedSnapshot = await conversationRef.get();
    const savedConversation = savedSnapshot.data() || {};

    return res.status(201).json({
      success: true,
      result: buildConversationResult(
        conversationId,
        savedConversation,
        req.user.uid
      )
    });

  } catch (error) {
    if (error.statusCode === 409) {
      return res.status(409).json({
        success: false,
        error: error.message
      });
    }

    console.error('[PRIVATE_CHAT_CREATE_ERROR]', {
      code: error.code || 'PRIVATE_CHAT_CREATE_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo iniciar la conversación.'
    });
  }
});

// Consultar los mensajes de una conversación.
router.get(
  '/private-chat/conversations/:conversationId/messages',
  async (req, res) => {
    const conversationId = String(
      req.params.conversationId || ''
    );

    if (!/^[a-f0-9]{64}$/.test(conversationId)) {
      return res.status(400).json({
        success: false,
        error: 'El identificador de conversación no es válido.'
      });
    }

    try {
      const db = getDatabase();

      const conversationRef = db
        .collection('privateConversations')
        .doc(conversationId);

      const conversationSnapshot = await conversationRef.get();

      if (!conversationSnapshot.exists) {
        return res.status(404).json({
          success: false,
          error: 'La conversación no existe.'
        });
      }

      const conversation = conversationSnapshot.data() || {};

      if (!isConversationMember(conversation, req.user.uid)) {
        return res.status(403).json({
          success: false,
          error: 'No tienes permiso para consultar esta conversación.'
        });
      }

      const requestedLimit = Number(req.query.limit) || 50;
      const limit = Math.min(Math.max(requestedLimit, 1), 100);

      let messagesQuery = conversationRef
        .collection('messages')
        .orderBy('createdAt', 'desc')
        .limit(limit);

      if (req.query.cursor) {
        const cursorSnapshot = await conversationRef
          .collection('messages')
          .doc(String(req.query.cursor))
          .get();

        if (!cursorSnapshot.exists) {
          return res.status(400).json({
            success: false,
            error: 'El cursor de mensajes no es válido.'
          });
        }

        messagesQuery = conversationRef
          .collection('messages')
          .orderBy('createdAt', 'desc')
          .startAfter(cursorSnapshot)
          .limit(limit);
      }

      const snapshot = await messagesQuery.get();
      const documents = [...snapshot.docs].reverse();

      const messages = documents.map(document => {
        const message = document.data() || {};

        return {
          messageId: document.id,
          senderUid: message.senderUid,
          text: message.text || '',
          createdAt: timestampToIso(message.createdAt)
        };
      });

      return res.json({
        success: true,
        result: {
          messages,
          nextCursor: snapshot.docs.length
            ? snapshot.docs[snapshot.docs.length - 1].id
                        : null
        }
      });

    } catch (error) {
      console.error('[PRIVATE_CHAT_MESSAGES_GET_ERROR]', {
        code: error.code || 'PRIVATE_CHAT_MESSAGES_GET_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudieron consultar los mensajes.'
      });
    }
  }
);

// Enviar un mensaje de texto.
router.post(
  '/private-chat/conversations/:conversationId/messages',
  async (req, res) => {
    const conversationId = String(
      req.params.conversationId || ''
    );

    if (!/^[a-f0-9]{64}$/.test(conversationId)) {
      return res.status(400).json({
        success: false,
        error: 'El identificador de conversación no es válido.'
      });
    }

    const text = typeof req.body?.text === 'string'
      ? req.body.text.trim()
      : '';

    if (!text || text.length > 4000) {
      return res.status(400).json({
        success: false,
        error: 'El mensaje debe tener entre 1 y 4000 caracteres.'
      });
    }

    try {
      const db = getDatabase();

      const conversationRef = db
        .collection('privateConversations')
        .doc(conversationId);

      const messageRef = conversationRef
        .collection('messages')
        .doc();

      await db.runTransaction(async transaction => {
        const conversationSnapshot = await transaction.get(
          conversationRef
        );

        if (!conversationSnapshot.exists) {
          const error = new Error('La conversación no existe.');
          error.statusCode = 404;
          throw error;
        }

        const conversation = conversationSnapshot.data() || {};

        if (!isConversationMember(conversation, req.user.uid)) {
          const error = new Error(
            'No tienes permiso para enviar mensajes en esta conversación.'
          );

          error.statusCode = 403;
          throw error;
        }

        transaction.set(messageRef, {
          senderUid: req.user.uid,
          text,
          createdAt: FieldValue.serverTimestamp()
        });

        transaction.update(conversationRef, {
          lastMessage: text,
          lastMessageSenderUid: req.user.uid,
          lastMessageAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp()
        });
      });

      const savedMessage = await messageRef.get();
      const message = savedMessage.data() || {};

      return res.status(201).json({
        success: true,
        result: {
          messageId: messageRef.id,
          senderUid: message.senderUid,
          text: message.text,
          createdAt: timestampToIso(message.createdAt)
        }
      });

    } catch (error) {
      if ([403, 404].includes(error.statusCode)) {
        return res.status(error.statusCode).json({
          success: false,
          error: error.message
        });
      }

      console.error('[PRIVATE_CHAT_MESSAGE_SEND_ERROR]', {
        code: error.code || 'PRIVATE_CHAT_MESSAGE_SEND_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo enviar el mensaje.'
      });
    }
  }
);

module.exports = router;
