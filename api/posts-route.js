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

function getDatabase() {
  return getFirestore(getFirebaseApp());
}

function normalizeLiraId(value) {
  if (typeof value !== 'string') return null;
  const normalized = value.trim().replace(/^@/, '').toLowerCase();
  return /^[a-z0-9_]{3,20}$/.test(normalized)
    ? normalized
    : null;
}

function createSignature(parameters, secret) {
  const serialized = Object.keys(parameters)
    .sort()
    .map(key => `${key}=${parameters[key]}`)
    .join('&');
  return crypto.createHash('sha1')
    .update(serialized + secret)
    .digest('hex');
}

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

async function findAccount(db, liraId) {
  const normalized = normalizeLiraId(liraId);
  if (!normalized) return null;
  const identifier = await db.collection('liraIds').doc(normalized).get();
  if (!identifier.exists) return null;
  const uid = identifier.data()?.uid;
  if (typeof uid !== 'string' || !uid) return null;
  const profileSnapshot = await db.collection('users').doc(uid).get();
  if (!profileSnapshot.exists) return null;
  const profile = profileSnapshot.data() || {};
  return {
    uid,
    liraId: `@${normalized}`,
    displayName: profile.displayName || '',
    photoUrl: profile.photoUrl || null
  };
}

router.get('/posts/profile/:liraId', async (req, res) => {
  try {
    const db = getDatabase();
    const account = await findAccount(db, req.params.liraId);
    if (!account) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    const postsRef = db.collection('users').doc(account.uid)
      .collection('posts');
    const [snapshot, countSnapshot] = await Promise.all([
      postsRef.orderBy('createdAt', 'desc').limit(30).get(),
      postsRef.count().get()
    ]);

    const posts = snapshot.docs.map(doc => ({
      id: doc.id,
      ...doc.data()
    }));

    return res.json({
      success: true,
      result: {
        account: {
          liraId: account.liraId,
          displayName: account.displayName,
          photoUrl: account.photoUrl
        },
        posts,
        total: countSnapshot.data().count
      }
    });
  } catch (error) {
    console.error('[POSTS_PROFILE_GET_ERROR]', {
      code: error.code || 'POSTS_PROFILE_GET_ERROR',
      message: error.message
    });
    return res.status(500).json({
      success: false,
      error: 'No se pudieron cargar las publicaciones.'
    });
  }
});

router.post(
  '/posts',
  express.raw({
    type: [...IMAGE_TYPES, ...VIDEO_TYPES],
    limit: '50mb'
  }),
  async (req, res) => {
    const contentType = String(req.headers['content-type'] || '')
      .split(';')[0].trim().toLowerCase();
    const isImage = IMAGE_TYPES.has(contentType);
    const isVideo = VIDEO_TYPES.has(contentType);
    if (!isImage && !isVideo) {
      return res.status(415).json({
        success: false,
        error: 'Solo se permiten imágenes JPG, PNG, WEBP o videos MP4, MOV y WEBM.'
      });
    }

    if (!Buffer.isBuffer(req.body) || req.body.length === 0) {
      return res.status(400).json({
        success: false,
        error: 'No se recibió un archivo válido.'
      });
    }
    const maxBytes = isVideo ? MAX_VIDEO_BYTES : MAX_IMAGE_BYTES;
    if (req.body.length > maxBytes) {
      return res.status(413).json({
        success: false,
        error: isVideo
          ? 'El video no puede superar los 50 MB.'
          : 'La imagen no puede superar los 15 MB.'
      });
    }

    const caption = typeof req.query.caption === 'string'
      ? req.query.caption.trim()
      : '';
    if (caption.length > 2200) {
      return res.status(400).json({
        success: false,
        error: 'El texto de la publicación no puede superar los 2200 caracteres.'
      });
    }

    try {
      const db = getDatabase();
      const profileSnapshot = await db.collection('users')
        .doc(req.user.uid).get();
      if (!profileSnapshot.exists) {
        return res.status(404).json({
                    success: false,
          error: 'No se encontró el perfil de tu cuenta.'
        });
      }
      const profile = profileSnapshot.data() || {};
      const normalizedId = normalizeLiraId(
        profile.liraId || profile.normalizedLiraId || ''
      );
      if (!normalizedId) {
        return res.status(409).json({
          success: false,
          error: 'Primero debes configurar tu identificador LIRA.'
        });
      }

      const config = getCloudinaryConfig();
      const resourceType = isVideo ? 'video' : 'image';
      const timestamp = String(Math.floor(Date.now() / 1000));
      const publicId = `post_${req.user.uid}_${crypto.randomUUID()}`;
      const parameters = {
        folder: 'lira/posts',
        public_id: publicId,
        timestamp
      };
      const form = new FormData();
      form.append('file', new Blob([req.body], { type: contentType }), 'lira-post');
      form.append('folder', parameters.folder);
      form.append('public_id', parameters.public_id);
      form.append('timestamp', timestamp);
      form.append('api_key', config.apiKey);
      form.append('signature', createSignature(parameters, config.apiSecret));

      const uploadResponse = await fetch(
        `https://api.cloudinary.com/v1_1/${config.cloudName}/${resourceType}/upload`,
        { method: 'POST', body: form }
      );
      const uploaded = await uploadResponse.json();
      if (!uploadResponse.ok || !uploaded.secure_url || !uploaded.public_id) {
        console.error('[POST_MEDIA_UPLOAD_ERROR]', {
          status: uploadResponse.status,
          message: uploaded.error?.message || 'Upload failed'
        });
        throw new Error('No se pudo subir el archivo multimedia.');
      }

      const postRef = db.collection('users').doc(req.user.uid)
        .collection('posts').doc();
      const post = {
        uid: req.user.uid,
        liraId: `@${normalizedId}`,
        displayName: profile.displayName || '',
        photoUrl: profile.photoUrl || null,
        caption,
        mediaUrl: uploaded.secure_url,
        mediaPublicId: uploaded.public_id,
        mediaType: isVideo ? 'video' : 'image',
        contentType,
        createdAt: FieldValue.serverTimestamp()
      };
      await postRef.set(post);

      return res.status(201).json({
        success: true,
        result: {
          id: postRef.id,
          ...post,
          createdAt: new Date().toISOString()
        }
      });
    } catch (error) {
      console.error('[POST_CREATE_ERROR]', {
        code: error.code || 'POST_CREATE_ERROR',
        message: error.message
      });
      return res.status(error.statusCode || 500).json({
        success: false,
        error: error.message || 'No se pudo crear la publicación.'
      });
    }
  }
);

module.exports = router;
