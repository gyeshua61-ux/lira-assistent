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

const MAX_IMAGE_BYTES = 15 * 1024 * 1024;
const MAX_VIDEO_BYTES = 50 * 1024 * 1024;

const IMAGE_TYPES = new Set([
  'image/jpeg',
  'image/png',
  'image/webp'
]);

const VIDEO_TYPES = new Set([
  'video/mp4',
  'video/quicktime',
  'video/webm'
]);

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

  return crypto.createHash('sha1')
    .update(serialized + secret)
    .digest('hex');
}

function isConversationMember(conversation, uid) {
  return Array.isArray(conversation.participantUids) &&
    conversation.participantUids.includes(uid);
}

function validateFileSignature(buffer, contentType) {
  if (!Buffer.isBuffer(buffer) || buffer.length < 12) {
    return false;
  }

  if (contentType === 'image/jpeg') {
    return buffer[0] === 0xff &&
      buffer[1] === 0xd8 &&
      buffer[2] === 0xff;
  }

  if (contentType === 'image/png') {
    return buffer.subarray(0, 8).equals(
      Buffer.from([137, 80, 78, 71, 13, 10, 26, 10])
    );
  }

  if (contentType === 'image/webp') {
    return buffer.toString('ascii', 0, 4) === 'RIFF' &&
      buffer.toString('ascii', 8, 12) === 'WEBP';
  }

  if (contentType === 'video/mp4' ||
      contentType === 'video/quicktime') {
    return buffer.toString('ascii', 4, 8) === 'ftyp';
  }

  if (contentType === 'video/webm') {
    return buffer[0] === 0x1a &&
      buffer[1] === 0x45 &&
      buffer[2] === 0xdf &&
      buffer[3] === 0xa3;
  }

  return false;
}

async function destroyCloudinaryMedia(
  config,
  publicId,
  resourceType
) {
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

  await fetch(
    `https://api.cloudinary.com/v1_1/${config.cloudName}/${resourceType}/destroy`,
    {
      method: 'POST',
      body: form
    }
  );
}

// Subir una fotografía o un video a una conversación privada.
router.post(
  '/private-chat/conversations/:conversationId/media',
  express.raw({
    type: () => true,
    limit: '50mb'
  }),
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

    const contentType = String(
      req.headers['content-type'] || ''
    ).split(';')[0].trim().toLowerCase();

    const isImage = IMAGE_TYPES.has(contentType);
    const isVideo = VIDEO_TYPES.has(contentType);

    if (!isImage && !isVideo) {
      return res.status(415).json({
        success: false,
        error: 'Solo se permiten imágenes JPEG, PNG, WEBP y videos MP4, MOV o WEBM.'
      });
    }

    const maxBytes = isImage
      ? MAX_IMAGE_BYTES
      : MAX_VIDEO_BYTES;

    if (!Buffer.isBuffer(req.body) || req.body.length === 0) {
      return res.status(400).json({
        success: false,
        error: 'No se recibió ningún archivo.'
      });
    }

    if (req.body.length > maxBytes) {
      return res.status(413).json({
        success: false,
        error: isImage
          ? 'La imagen no puede superar los 15 MB.'
          : 'El video no puede superar los 50 MB.'
      });
    }

    if (!validateFileSignature(req.body, contentType)) {
      return res.status(415).json({
        success: false,
        error: 'El contenido del archivo no coincide con su formato.'
      });
    }

    let config = null;
    let uploadedPublicId = null;
    const resourceType = isImage ? 'image' : 'video';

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
          error: 'No tienes permiso para enviar archivos en esta conversación.'
        });
      }

      config = getCloudinaryConfig();

      const timestamp = String(Math.floor(Date.now() / 1000));
      const publicId = `chat_${req.user.uid}_${crypto.randomUUID()}`;
      const folder = 'lira/private-chat-media';

      const parameters = {
        folder,
        public_id: publicId,
        timestamp
      };

      const extension = contentType.split('/')[1];
      const form = new FormData();

      form.append(
        'file',
        new Blob([req.body], { type: contentType }),
        `lira-media.${extension}`
      );
      form.append('folder', folder);
      form.append('public_id', publicId);
      form.append('timestamp', timestamp);
      form.append('api_key', config.apiKey);
      form.append(
        'signature',
        createCloudinarySignature(parameters, config.apiSecret)
      );

      const uploadResponse = await fetch(
        `https://api.cloudinary.com/v1_1/${config.cloudName}/${resourceType}/upload`,
        {
          method: 'POST',
          body: form
        }
      );

      const uploaded = await uploadResponse.json();

      if (
        !uploadResponse.ok ||
        !uploaded.secure_url ||
        !uploaded.public_id
      ) {
        console.error('[PRIVATE_CHAT_MEDIA_UPLOAD_ERROR]', {
          status: uploadResponse.status,
          message: uploaded.error?.message || 'Cloudinary upload failed'
        });

        throw new Error('No se pudo guardar el archivo multimedia.');
      }

      uploadedPublicId = uploaded.public_id;

      const messageRef = conversationRef
        .collection('messages')
        .doc();

      const messageType = isImage ? 'image' : 'video';
      const lastMessage = isImage ? 'Fotografía' : 'Video';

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
            'No tienes permiso para enviar archivos en esta conversación.'
          );

          error.statusCode = 403;
          throw error;
        }

        transaction.set(messageRef, {
          senderUid: req.user.uid,
          text: '',
          messageType,
          mediaUrl: uploaded.secure_url,
          mediaPublicId: uploaded.public_id,
          contentType,
          fileSize: req.body.length,
          durationMs: isVideo && Number.isFinite(Number(uploaded.duration))
            ? Math.round(Number(uploaded.duration) * 1000)
            : null,
          createdAt: FieldValue.serverTimestamp()
        });

        transaction.update(conversationRef, {
          lastMessage,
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
          text: '',
          messageType: message.messageType,
          mediaUrl: message.mediaUrl,
          contentType: message.contentType,
          fileSize: message.fileSize,
          durationMs: message.durationMs,
          createdAt: message.createdAt?.toDate?.().toISOString() || null
        }
      });

    } catch (error) {
      if (uploadedPublicId && config) {
        try {
          await destroyCloudinaryMedia(
            config,
            uploadedPublicId,
            resourceType
          );
        } catch (cleanupError) {
          console.error(
            '[PRIVATE_CHAT_MEDIA_CLEANUP_ERROR]',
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

      console.error('[PRIVATE_CHAT_MEDIA_SEND_ERROR]', {
        code: error.code || 'PRIVATE_CHAT_MEDIA_SEND_ERROR',
        message: error.message
      });

      return res.status(error.statusCode || 500).json({
        success: false,
        error: error.statusCode === 503
          ? error.message
          : 'No se pudo enviar el archivo multimedia.'
      });
    }
  }
);

module.exports = router;
