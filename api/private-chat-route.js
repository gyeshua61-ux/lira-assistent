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

const MAX_VOICE_NOTE_BYTES = 10 * 1024 * 1024;
const MAX_VOICE_NOTE_SECONDS = 300;
const MIN_VOICE_NOTE_SECONDS = 1;
const VOICE_CONTENT_TYPE = 'audio/mp4';

function getCloudinaryConfig() {
  const config = {
    cloudName: process.env.CLOUDINARY_CLOUD_NAME,
    apiKey: process.env.CLOUDINARY_API_KEY,
    apiSecret: process.env.CLOUDINARY_API_SECRET
  };

  if (!config.cloudName || !config.apiKey || !config.apiSecret) {
    const error = new Error('Cloudinary no está configurado.');
    error.statusCode = 503;
    throw error;
  }

  return config;
}

function createCloudinarySignature(parameters, secret) {
  const serialized = Object.keys(parameters)
    .sort()
    .map(key => `${key}=${parameters[key]}`)
    .join('&');

  return crypto
    .createHash('sha1')
    .update(serialized + secret)
    .digest('hex');
}

async function destroyCloudinaryVoiceNote(config, publicId) {
  const timestamp = String(Math.floor(Date.now() / 1000));

  const parameters = {
    public_id: publicId,
    timestamp
  };

  const form = new FormData();

  form.append('public_id', publicId);
  form.append('timestamp', timestamp);
  form.append('api_key', config.apiKey);
  form.append(
    'signature',
    createCloudinarySignature(parameters, config.apiSecret)
  );

  const response = await fetch(
    `https://api.cloudinary.com/v1_1/${config.cloudName}/video/destroy`,
    {
      method: 'POST',
      body: form
    }
  );

  if (!response.ok) {
    throw new Error('No se pudo eliminar el audio almacenado.');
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
  memberState = {},
  liveOtherProfile = null
) {
  const participants = Array.isArray(conversation.participantUids)
    ? conversation.participantUids
    : [];

  const otherUid = participants.find(uid => uid !== currentUid);
  const profiles = conversation.participantProfiles || {};
  const cachedOtherProfile = profiles[otherUid] || {};
  const otherProfile = liveOtherProfile || cachedOtherProfile;

  const lastMessageAt = timestampToIso(conversation.lastMessageAt);
  const lastReadAt = timestampToIso(memberState.lastReadAt);

  const isUnread = Boolean(
    conversation.lastMessageSenderUid &&
    conversation.lastMessageSenderUid !== currentUid &&
    lastMessageAt &&
    (
      !lastReadAt ||
      Date.parse(lastMessageAt) > Date.parse(lastReadAt)
    )
  );

  return {
    conversationId,
    participant: {
      uid: otherUid || '',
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

function buildPrivateMessageResult(messageId, message) {
  const deletedForUids = Array.isArray(message.deletedForUids)
    ? message.deletedForUids.filter(uid => typeof uid === 'string')
    : [];

  const deletedForEveryone = message.deletedForEveryone === true;
  const durationValue = message.durationMs;

  return {
        messageId,
    senderUid: message.senderUid || '',
    text: deletedForEveryone
      ? 'Este mensaje fue eliminado'
      : message.text || '',
    messageType: deletedForEveryone
      ? 'text'
      : message.messageType || 'text',
    mediaUrl: deletedForEveryone
      ? null
      : message.mediaUrl || null,
    durationMs:
      !deletedForEveryone &&
      durationValue !== null &&
      durationValue !== undefined &&
      Number.isFinite(Number(durationValue))
        ? Number(durationValue)
        : null,
    contentType: deletedForEveryone
      ? null
      : message.contentType || null,
    createdAt: timestampToIso(message.createdAt),
    editedAt: timestampToIso(message.editedAt),
    replyToMessageId: message.replyToMessageId || null,
    replyToText: message.replyToText || null,
    replyToSenderUid: message.replyToSenderUid || null,
    deletedForUids,
    deletedForEveryone
  };
}

function getPrivateMessagePreview(message) {
  if (message.deletedForEveryone === true) {
    return 'Este mensaje fue eliminado';
  }

  const messageType = String(message.messageType || 'text')
    .toLowerCase();

  switch (messageType) {
    case 'voice':
      return 'Nota de voz';

    case 'sticker':
      return 'Sticker';

    case 'image':
      return 'Imagen';

    case 'video':
      return 'Vídeo';

    default:
      return message.text || '';
  }
}

// Listar conversaciones con los perfiles actuales de cada participante.
router.get('/private-chat/conversations', async (req, res) => {
  try {
    const db = getDatabase();

    const snapshot = await db
      .collection('privateConversations')
      .where('participantUids', 'array-contains', req.user.uid)
      .limit(100)
      .get();

    const documents = snapshot.docs;
    const otherParticipantUids = Array.from(new Set(
      documents.flatMap(document => {
        const conversation = document.data() || {};
        const participants = Array.isArray(conversation.participantUids)
          ? conversation.participantUids
          : [];

        return participants.filter(uid =>
          typeof uid === 'string' &&
          uid.length > 0 &&
          uid !== req.user.uid
        );
      })
    ));

    const profileSnapshots = await Promise.all(
      otherParticipantUids.map(uid =>
        db.collection('users').doc(uid).get()
      )
    );

    const latestProfiles = new Map();

    profileSnapshots.forEach((profileSnapshot, index) => {
      if (profileSnapshot.exists) {
        latestProfiles.set(
          otherParticipantUids[index],
          profileSnapshot.data() || {}
        );
      }
    });

    const conversations = await Promise.all(
      documents.map(async document => {
        const conversation = document.data() || {};
        const participants = Array.isArray(conversation.participantUids)
          ? conversation.participantUids
          : [];
        const otherUid = participants.find(uid => uid !== req.user.uid);

        const memberStateSnapshot = await document.ref
          .collection('memberStates')
          .doc(req.user.uid)
          .get();

        return buildConversationResult(
          document.id,
          conversation,
          req.user.uid,
          memberStateSnapshot.data() || {},
          latestProfiles.get(otherUid) || null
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
      return res.status(400).json({
        success: false,
        error: 'El identificador de conversación no es válido.'
      });
    }

    const body = req.body || {};
    const updates = {};

    if (typeof body.isFavorite === 'boolean') {
      updates.isFavorite = body.isFavorite;
    }

    if (typeof body.isArchived === 'boolean') {
      updates.isArchived = body.isArchived;
    }

    if (body.markRead === true) {
      updates.markRead = true;
    }

    if (!Object.keys(updates).length) {
      return res.status(400).json({
        success: false,
        error: 'No se indicó ninguna preferencia válida.'
      });
    }

    try {
      const db = getDatabase();

      const conversationRef = db
        .collection('privateConversations')
        .doc(conversationId);

      const memberStateRef = conversationRef
        .collection('memberStates')
        .doc(req.user.uid);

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
            'No tienes permiso para modificar esta conversación.'
          );
          error.statusCode = 403;
          throw error;
        }

        const stateSnapshot = await transaction.get(memberStateRef);
        const nextState = { ...(stateSnapshot.data() || {}) };

        if (typeof updates.isFavorite === 'boolean') {
          nextState.isFavorite = updates.isFavorite;
        }

        if (typeof updates.isArchived === 'boolean') {
          nextState.isArchived = updates.isArchived;
        }

        if (updates.markRead) {
          nextState.lastReadAt = FieldValue.serverTimestamp();
        }

        transaction.set(
          memberStateRef,
          nextState,
          { merge: true }
        );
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
        return res.status(error.statusCode).json({
          success: false,
          error: error.message
        });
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
        req.user.uid,
        {},
        recipientProfile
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
// Recibir y guardar una nota de voz.
router.post(
  '/private-chat/conversations/:conversationId/voice-notes',
  express.raw({
    type: VOICE_CONTENT_TYPE,
    limit: '10mb'
  }),
  async (req, res) => {
    const conversationId = String(req.params.conversationId || '');

    if (!/^[a-f0-9]{64}$/.test(conversationId)) {
      return res.status(400).json({
        success: false,
        error: 'El identificador de conversación no es válido.'
      });
    }

    const contentType = String(req.headers['content-type'] || '')
      .split(';')[0]
      .trim()
      .toLowerCase();

    if (contentType !== VOICE_CONTENT_TYPE) {
      return res.status(415).json({
        success: false,
        error: 'El formato de audio no está permitido.'
      });
    }

    if (!Buffer.isBuffer(req.body) || req.body.length < 12) {
      return res.status(400).json({
        success: false,
        error: 'No se recibió una nota de voz válida.'
      });
    }

    if (req.body.length > MAX_VOICE_NOTE_BYTES) {
      return res.status(413).json({
        success: false,
        error: 'La nota de voz no puede superar los 10 MB.'
      });
    }

    if (req.body.toString('ascii', 4, 8) !== 'ftyp') {
      return res.status(415).json({
        success: false,
        error: 'El archivo no contiene audio MP4/M4A válido.'
      });
    }

    let config = null;
    let uploadedPublicId = null;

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
          error: 'No tienes permiso para enviar audio en esta conversación.'
        });
      }

      config = getCloudinaryConfig();

      const timestamp = String(Math.floor(Date.now() / 1000));
      const publicId = `voice_${req.user.uid}_${crypto.randomUUID()}`;

      const parameters = {
        folder: 'lira/private-voice-notes',
        public_id: publicId,
        timestamp
      };

      const form = new FormData();

      form.append(
        'file',
        new Blob([req.body], { type: VOICE_CONTENT_TYPE }),
        'lira-voice-note.m4a'
      );

      form.append('folder', parameters.folder);
      form.append('public_id', parameters.public_id);
      form.append('timestamp', timestamp);
      form.append('api_key', config.apiKey);
      form.append(
        'signature',
        createCloudinarySignature(parameters, config.apiSecret)
      );

      const uploadResponse = await fetch(
        `https://api.cloudinary.com/v1_1/${config.cloudName}/video/upload`,
        {
          method: 'POST',
          body: form
        }
      );

      const uploaded = await uploadResponse.json();

      if (
        !uploadResponse.ok ||
        !uploaded.secure_url ||
        !uploaded.public_id ||
        !Number.isFinite(Number(uploaded.duration))
      ) {
        console.error('[PRIVATE_CHAT_VOICE_UPLOAD_ERROR]', {
          status: uploadResponse.status,
          message: uploaded.error?.message || 'Cloudinary upload failed'
        });

        throw new Error('No se pudo guardar la nota de voz.');
      }

      uploadedPublicId = uploaded.public_id;

      const durationSeconds = Number(uploaded.duration);

      if (
        durationSeconds < MIN_VOICE_NOTE_SECONDS ||
        durationSeconds > MAX_VOICE_NOTE_SECONDS
      ) {
        await destroyCloudinaryVoiceNote(
          config,
          uploadedPublicId
        );

        uploadedPublicId = null;

        return res.status(400).json({
          success: false,
          error: 'La nota de voz debe durar entre 1 segundo y 5 minutos.'
        });
      }

      const messageRef = conversationRef
        .collection('messages')
        .doc();

      const durationMs = Math.round(durationSeconds * 1000);

      await db.runTransaction(async transaction => {
        const currentSnapshot = await transaction.get(
          conversationRef
        );

        if (!currentSnapshot.exists) {
          const error = new Error('La conversación ya no existe.');
          error.statusCode = 404;
          throw error;
        }

        const currentConversation = currentSnapshot.data() || {};
                if (!isConversationMember(currentConversation, req.user.uid)) {
          const error = new Error(
            'No tienes permiso para enviar audio en esta conversación.'
          );
          error.statusCode = 403;
          throw error;
        }

        transaction.set(messageRef, {
          senderUid: req.user.uid,
          text: '',
          messageType: 'voice',
          mediaUrl: uploaded.secure_url,
          mediaPublicId: uploaded.public_id,
          durationMs,
          contentType: VOICE_CONTENT_TYPE,
          createdAt: FieldValue.serverTimestamp()
        });

        transaction.update(conversationRef, {
          lastMessage: 'Nota de voz',
          lastMessageSenderUid: req.user.uid,
          lastMessageAt: FieldValue.serverTimestamp(),
          updatedAt: FieldValue.serverTimestamp()
        });
      });

      const savedMessage = await messageRef.get();

      return res.status(201).json({
        success: true,
        result: buildPrivateMessageResult(
          messageRef.id,
          savedMessage.data() || {}
        )
      });
    } catch (error) {
      if (uploadedPublicId && config) {
        try {
          await destroyCloudinaryVoiceNote(
            config,
            uploadedPublicId
          );
        } catch (cleanupError) {
          console.error(
            '[PRIVATE_CHAT_VOICE_CLEANUP_ERROR]',
            cleanupError.message
          );
        }
      }

      if ([403, 404].includes(error.statusCode)) {
        return res.status(error.statusCode).json({
          success: false,
          error: error.message
        });
      }

      if (error.statusCode === 503) {
        return res.status(503).json({
          success: false,
          error: error.message
        });
      }

      console.error('[PRIVATE_CHAT_VOICE_SEND_ERROR]', {
        code: error.code || 'PRIVATE_CHAT_VOICE_SEND_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo enviar la nota de voz.'
      });
    }
  }
);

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
      const limit = Math.min(
        Math.max(requestedLimit, 1),
        100
      );

      let messagesQuery = conversationRef
        .collection('messages')
        .orderBy('createdAt', 'desc')
        .limit(limit);

      if (req.query.cursor) {
        const cursorId = String(req.query.cursor);

        if (!/^[A-Za-z0-9_-]{1,128}$/.test(cursorId)) {
          return res.status(400).json({
            success: false,
            error: 'El cursor de mensajes no es válido.'
          });
        }

        const cursorSnapshot = await conversationRef
          .collection('messages')
          .doc(cursorId)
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

      const messages = documents
        .filter(document => {
          const message = document.data() || {};
          const deletedForUids = Array.isArray(message.deletedForUids)
            ? message.deletedForUids
            : [];

          return !deletedForUids.includes(req.user.uid);
        })
        .map(document => {
          return buildPrivateMessageResult(
            document.id,
            document.data() || {}
          );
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
// Enviar un mensaje de texto, opcionalmente como respuesta.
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

    const replyToMessageId = req.body?.replyToMessageId
      ? String(req.body.replyToMessageId)
      : null;

    if (
      replyToMessageId &&
      !/^[A-Za-z0-9_-]{1,128}$/.test(replyToMessageId)
    ) {
      return res.status(400).json({
        success: false,
        error: 'El mensaje seleccionado para responder no es válido.'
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

      const replyRef = replyToMessageId
        ? conversationRef
            .collection('messages')
            .doc(replyToMessageId)
        : null;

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

        let replyMessage = null;

        if (replyRef) {
          const replySnapshot = await transaction.get(replyRef);

          if (!replySnapshot.exists) {
            const error = new Error(
              'El mensaje seleccionado para responder ya no existe.'
            );

            error.statusCode = 404;
            throw error;
          }

          replyMessage = replySnapshot.data() || {};

          const deletedForUids = Array.isArray(
            replyMessage.deletedForUids
          )
            ? replyMessage.deletedForUids
            : [];

          if (
            replyMessage.deletedForEveryone === true ||
            deletedForUids.includes(req.user.uid)
          ) {
            const error = new Error(
              'El mensaje seleccionado ya no está disponible.'
            );

            error.statusCode = 409;
            throw error;
          }
        }

        transaction.set(messageRef, {
          senderUid: req.user.uid,
          text,
          messageType: 'text',
          replyToMessageId: replyToMessageId || null,
          replyToText: replyMessage
            ? getPrivateMessagePreview(replyMessage)
            : null,
          replyToSenderUid: replyMessage
            ? replyMessage.senderUid || null
            : null,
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

      return res.status(201).json({
        success: true,
        result: buildPrivateMessageResult(
          messageRef.id,
          savedMessage.data() || {}
        )
      });
    } catch (error) {
      if ([403, 404, 409].includes(error.statusCode)) {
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

// Editar un mensaje de texto propio.
router.post(
  '/private-chat/conversations/:conversationId/messages/:messageId/edit',
  async (req, res) => {
    const conversationId = String(
      req.params.conversationId || ''
    );

    const messageId = String(
      req.params.messageId || ''
    );

    if (!/^[a-f0-9]{64}$/.test(conversationId)) {
      return res.status(400).json({
        success: false,
        error: 'El identificador de conversación no es válido.'
      });
    }

    if (!/^[A-Za-z0-9_-]{1,128}$/.test(messageId)) {
      return res.status(400).json({
        success: false,
        error: 'El identificador del mensaje no es válido.'
      });
    }

    const newText = typeof req.body?.text === 'string'
      ? req.body.text.trim()
      : '';

    if (!newText || newText.length > 4000) {
      return res.status(400).json({
        success: false,
        error: 'El texto debe tener entre 1 y 4000 caracteres.'
                });
    }

    try {
      const db = getDatabase();

      const conversationRef = db
        .collection('privateConversations')
        .doc(conversationId);

      const messageRef = conversationRef
        .collection('messages')
        .doc(messageId);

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
            'No tienes permiso para modificar esta conversación.'
          );

          error.statusCode = 403;
          throw error;
        }

        const messageSnapshot = await transaction.get(messageRef);

        if (!messageSnapshot.exists) {
          const error = new Error('El mensaje no existe.');
          error.statusCode = 404;
          throw error;
        }

        const message = messageSnapshot.data() || {};
        const messageType = String(message.messageType || 'text')
          .toLowerCase();

        if (message.senderUid !== req.user.uid) {
          const error = new Error(
            'Solo puedes editar tus propios mensajes.'
          );

          error.statusCode = 403;
          throw error;
        }

        if (
          messageType !== 'text' ||
          message.deletedForEveryone === true
        ) {
          const error = new Error(
            'Este tipo de mensaje no se puede editar.'
          );

          error.statusCode = 409;
          throw error;
        }

        transaction.update(messageRef, {
          text: newText,
          editedAt: FieldValue.serverTimestamp()
        });

        if (
          conversation.lastMessageSenderUid === req.user.uid &&
          conversation.lastMessage === message.text
        ) {
          transaction.update(conversationRef, {
            lastMessage: newText,
            updatedAt: FieldValue.serverTimestamp()
          });
        }
      });

      const savedMessage = await messageRef.get();

      return res.json({
        success: true,
        result: buildPrivateMessageResult(
          messageId,
          savedMessage.data() || {}
        )
      });
    } catch (error) {
      if ([403, 404, 409].includes(error.statusCode)) {
        return res.status(error.statusCode).json({
          success: false,
          error: error.message
        });
      }

      console.error('[PRIVATE_CHAT_MESSAGE_EDIT_ERROR]', {
        code: error.code || 'PRIVATE_CHAT_MESSAGE_EDIT_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo editar el mensaje.'
      });
    }
  }
);

// Eliminar un mensaje para la cuenta actual o para todos.
router.post(
  '/private-chat/conversations/:conversationId/messages/:messageId/delete',
  async (req, res) => {
    const conversationId = String(
      req.params.conversationId || ''
    );

    const messageId = String(
      req.params.messageId || ''
    );

    if (!/^[a-f0-9]{64}$/.test(conversationId)) {
      return res.status(400).json({
        success: false,
        error: 'El identificador de conversación no es válido.'
      });
    }

    if (!/^[A-Za-z0-9_-]{1,128}$/.test(messageId)) {
      return res.status(400).json({
        success: false,
        error: 'El identificador del mensaje no es válido.'
      });
    }

    if (typeof req.body?.deleteForEveryone !== 'boolean') {
      return res.status(400).json({
        success: false,
        error: 'Debes indicar el tipo de eliminación.'
      });
    }

    const deleteForEveryone = req.body.deleteForEveryone;

    try {
      const db = getDatabase();

      const conversationRef = db
        .collection('privateConversations')
        .doc(conversationId);

      const messageRef = conversationRef
        .collection('messages')
        .doc(messageId);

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
            'No tienes permiso para modificar esta conversación.'
          );

          error.statusCode = 403;
          throw error;
        }

        const messageSnapshot = await transaction.get(messageRef);

        if (!messageSnapshot.exists) {
          const error = new Error('El mensaje no existe.');
          error.statusCode = 404;
          throw error;
        }

        const message = messageSnapshot.data() || {};

        if (message.deletedForEveryone === true) {
          const error = new Error(
            'Este mensaje ya fue eliminado para todos.'
          );

          error.statusCode = 409;
          throw error;
        }

        if (deleteForEveryone) {
          if (message.senderUid !== req.user.uid) {
            const error = new Error(
              'Solo quien envió el mensaje puede eliminarlo para todos.'
            );

            error.statusCode = 403;
            throw error;
          }

          transaction.update(messageRef, {
            deletedForEveryone: true,
            deletedAt: FieldValue.serverTimestamp(),
            text: 'Este mensaje fue eliminado',
            messageType: 'text',
            mediaUrl: null,
            durationMs: null,
            contentType: null
          });

          const oldPreview = getPrivateMessagePreview(message);

          if (
            conversation.lastMessageSenderUid === message.senderUid &&
            conversation.lastMessage === oldPreview
          ) {
            transaction.update(conversationRef, {
              lastMessage: 'Este mensaje fue eliminado',
              updatedAt: FieldValue.serverTimestamp()
            });
          }
        } else {
          transaction.update(messageRef, {
            deletedForUids: FieldValue.arrayUnion(req.user.uid)
          });
        }
      });

      return res.json({
        success: true,
        result: {
          messageId,
          deletedForEveryone: deleteForEveryone
        }
      });
    } catch (error) {
      if ([403, 404, 409].includes(error.statusCode)) {
        return res.status(error.statusCode).json({
          success: false,
          error: error.message
        });
      }

      console.error('[PRIVATE_CHAT_MESSAGE_DELETE_ERROR]', {
        code: error.code || 'PRIVATE_CHAT_MESSAGE_DELETE_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo eliminar el mensaje.'
      });
    }
  }
);

module.exports = router;
