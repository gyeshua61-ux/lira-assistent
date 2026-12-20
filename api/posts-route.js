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

const {
  uploadMedia,
  deleteMedia
} = require('./cloudinary-service');

const router = express.Router();
router.use(requireAuth);

const MAX_IMAGE_BYTES = 15 * 1024 * 1024;
const MAX_VIDEO_BYTES = 50 * 1024 * 1024;
const MAX_AUDIO_BYTES = 10 * 1024 * 1024;
const MAX_AUDIO_DURATION_MS = 5 * 60 * 1000;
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
const AUDIO_TYPES = new Set([
  'audio/mp4',
  'audio/m4a',
  'audio/webm'
]);
const PROFILE_POST_LIMIT = 30;

function getDatabase() {
  return getFirestore(getFirebaseApp());
}

function normalizeLiraId(value) {
  if (typeof value !== 'string') return null;

  const normalized = value.trim()
    .replace(/^@/, '')
    .toLowerCase();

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

  const identifierSnapshot = await db
    .collection('liraIds')
    .doc(normalized)
    .get();

  if (!identifierSnapshot.exists) return null;

  const uid = identifierSnapshot.data()?.uid;
  if (typeof uid !== 'string' || !uid) return null;

  const profileSnapshot = await db
    .collection('users')
    .doc(uid)
    .get();

  if (!profileSnapshot.exists) return null;

  const profile = profileSnapshot.data() || {};

  return {
    uid,
    liraId: `@${normalized}`,
    displayName: profile.displayName || '',
    photoUrl: profile.photoUrl || null,
    isPrivate: profile.isPrivate === true
  };
}

function getPostReference(db, ownerUid, postId) {
  return db.collection('users')
    .doc(ownerUid)
    .collection('posts')
    .doc(postId);
}

function getRelationId(ownerUid, postId) {
  return `${ownerUid}_${postId}`;
}

function serializePost(document) {
  const data = document.data() || {};
  const createdAt = data.createdAt;

  return {
    id: document.id,
    ...data,
    likesCount: Number(data.likesCount || 0),
    repostsCount: Number(data.repostsCount || 0),
    createdAt: createdAt && typeof createdAt.toDate === 'function'
      ? createdAt.toDate().toISOString()
      : createdAt || null
  };
}

async function canViewPosts(db, account, viewerUid) {
  if (!account || !viewerUid) return false;
  if (account.uid === viewerUid) return true;
  if (account.isPrivate !== true) return true;

  const followerSnapshot = await db
    .collection('users')
    .doc(account.uid)
    .collection('followers')
    .doc(viewerUid)
    .get();

  return followerSnapshot.exists;
}

async function loadRelationPosts(db, relationSnapshot, viewerUid) {
  const relations = relationSnapshot.docs.slice(
    0,
    PROFILE_POST_LIMIT
  );

  const results = await Promise.all(
    relations.map(async relation => {
      const data = relation.data() || {};
      if (!data.ownerUid || !data.postId) return null;

      const postSnapshot = await getPostReference(
        db,
        data.ownerUid,
        data.postId
      ).get();

      if (!postSnapshot.exists) return null;

      const ownerSnapshot = await db
        .collection('users')
        .doc(data.ownerUid)
        .get();

      if (!ownerSnapshot.exists) return null;

      const ownerProfile = ownerSnapshot.data() || {};
      const account = {
        uid: data.ownerUid,
        isPrivate: ownerProfile.isPrivate === true
      };

      if (!await canViewPosts(db, account, viewerUid)) {
        return null;
      }

      return serializePost(postSnapshot);
    })
  );

  return results.filter(Boolean);
}

// Publicaciones del perfil consultado.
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

    if (!await canViewPosts(db, account, req.user.uid)) {
      return res.status(403).json({
        success: false,
        error: 'Esta cuenta es privada. Debes tener autorización para ver sus publicaciones.',
        result: {
          account: {
            liraId: account.liraId,
            displayName: account.displayName,
            photoUrl: account.photoUrl,
            isPrivate: true
          },
          posts: [],
          total: 0
        }
      });
    }

    const postsRef = db.collection('users')
      .doc(account.uid)
      .collection('posts');

    const [snapshot, countSnapshot] = await Promise.all([
      postsRef.orderBy('createdAt', 'desc')
        .limit(PROFILE_POST_LIMIT)
        .get(),
      postsRef.count().get()
    ]);

    return res.json({
      success: true,
      result: {
        account,
        posts: snapshot.docs.map(serializePost),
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

// Me gusta del perfil autenticado.
router.get('/posts/profile/:liraId/likes', async (req, res) => {
  try {
    const db = getDatabase();
    const account = await findAccount(db, req.params.liraId);

    if (!account) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    if (account.uid !== req.user.uid) {
      return res.status(403).json({
        success: false,
        error: 'No puedes consultar los Me gusta privados de otra cuenta.'
      });
    }

    const relationsRef = db.collection('users')
      .doc(req.user.uid)
      .collection('likedPosts');

    const [snapshot, countSnapshot] = await Promise.all([
      relationsRef.orderBy('createdAt', 'desc')
        .limit(PROFILE_POST_LIMIT)
        .get(),
      relationsRef.count().get()
    ]);

    const posts = await loadRelationPosts(
      db,
      snapshot,
      req.user.uid
    );
        return res.json({
      success: true,
      result: {
        posts,
        total: countSnapshot.data().count
      }
    });
  } catch (error) {
    console.error('[POSTS_PROFILE_LIKES_ERROR]', {
      code: error.code || 'POSTS_PROFILE_LIKES_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudieron cargar los Me gusta.'
    });
  }
});

// Reposteos del perfil autenticado.
router.get('/posts/profile/:liraId/reposts', async (req, res) => {
  try {
    const db = getDatabase();
    const account = await findAccount(db, req.params.liraId);

    if (!account) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    if (account.uid !== req.user.uid) {
      return res.status(403).json({
        success: false,
        error: 'No puedes consultar los Reposteos privados de otra cuenta.'
      });
    }

    const relationsRef = db.collection('users')
      .doc(req.user.uid)
      .collection('reposts');

    const [snapshot, countSnapshot] = await Promise.all([
      relationsRef.orderBy('createdAt', 'desc')
        .limit(PROFILE_POST_LIMIT)
        .get(),
      relationsRef.count().get()
    ]);

    const posts = await loadRelationPosts(
      db,
      snapshot,
      req.user.uid
    );

    return res.json({
      success: true,
      result: {
        posts,
        total: countSnapshot.data().count
      }
    });
  } catch (error) {
    console.error('[POSTS_PROFILE_REPOSTS_ERROR]', {
      code: error.code || 'POSTS_PROFILE_REPOSTS_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudieron cargar los Reposteos.'
    });
  }
});

// Activar o retirar un Me gusta o un Reposteo.
async function updatePostRelation(req, res, relationType, shouldExist) {
  try {
    const ownerLiraId = normalizeLiraId(req.params.ownerLiraId);
    const postId = typeof req.params.postId === 'string'
      ? req.params.postId.trim()
      : '';

    if (!ownerLiraId || !postId || postId.length > 150) {
      return res.status(400).json({
        success: false,
        error: 'La publicación indicada no es válida.'
      });
    }

    const db = getDatabase();
    const owner = await findAccount(db, ownerLiraId);

    if (!owner) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró la cuenta de esta publicación.'
      });
    }

    const postRef = getPostReference(db, owner.uid, postId);
    const ownerProfileRef = db.collection('users').doc(owner.uid);
    const followerRef = ownerProfileRef
      .collection('followers')
      .doc(req.user.uid);

    const relationCollection = relationType === 'like'
      ? 'likedPosts'
      : 'reposts';
        const relationRef = db.collection('users')
      .doc(req.user.uid)
      .collection(relationCollection)
      .doc(getRelationId(owner.uid, postId));

    const result = await db.runTransaction(async transaction => {
      const [
        postSnapshot,
        relationSnapshot,
        ownerProfileSnapshot,
        followerSnapshot
      ] = await Promise.all([
        transaction.get(postRef),
        transaction.get(relationRef),
        transaction.get(ownerProfileRef),
        transaction.get(followerRef)
      ]);

      if (!postSnapshot.exists) {
        return { notFound: true };
      }

      if (!ownerProfileSnapshot.exists) {
        return { notFound: true };
      }

      const ownerProfile = ownerProfileSnapshot.data() || {};

      if (
        owner.uid !== req.user.uid &&
        ownerProfile.isPrivate === true &&
        !followerSnapshot.exists
      ) {
        return { forbidden: true };
      }

      const alreadyExists = relationSnapshot.exists;

      if (alreadyExists === shouldExist) {
        const post = postSnapshot.data() || {};

        return {
          changed: false,
          active: alreadyExists,
          count: Number(
            relationType === 'like'
              ? post.likesCount || 0
              : post.repostsCount || 0
          )
        };
      }

      const counterField = relationType === 'like'
        ? 'likesCount'
        : 'repostsCount';

      if (shouldExist) {
        transaction.set(relationRef, {
          ownerUid: owner.uid,
          ownerLiraId: owner.liraId,
          postId,
          uid: req.user.uid,
          createdAt: FieldValue.serverTimestamp()
        });

        transaction.update(postRef, {
          [counterField]: FieldValue.increment(1)
        });
      } else {
        transaction.delete(relationRef);
        transaction.update(postRef, {
          [counterField]: FieldValue.increment(-1)
        });
      }

      const post = postSnapshot.data() || {};
      const currentCount = Number(post[counterField] || 0);

      return {
        changed: true,
        active: shouldExist,
        count: Math.max(
          0,
          currentCount + (shouldExist ? 1 : -1)
        )
      };
    });

    if (result.notFound) {
      return res.status(404).json({
        success: false,
        error: 'La publicación ya no existe.'
      });
    }

    if (result.forbidden) {
      return res.status(403).json({
        success: false,
        error: 'No tienes autorización para interactuar con esta publicación privada.'
      });
    }

    return res.json({
      success: true,
      result: {
        active: result.active,
        changed: result.changed,
        count: result.count
      }
    });
  } catch (error) {
    console.error(`[POST_${relationType.toUpperCase()}_ERROR]`, {
      code: error.code || 'POST_RELATION_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: relationType === 'like'
        ? 'No se pudo actualizar el Me gusta.'
        : 'No se pudo actualizar el Reposteo.'
    });
  }
}

// Dar Me gusta.
router.post(
  '/posts/:ownerLiraId/:postId/like',
  (req, res) => updatePostRelation(req, res, 'like', true)
);

// Quitar Me gusta.
router.delete(
  '/posts/:ownerLiraId/:postId/like',
  (req, res) => updatePostRelation(req, res, 'like', false)
);

// Repostear.
router.post(
  '/posts/:ownerLiraId/:postId/repost',
  (req, res) => updatePostRelation(req, res, 'repost', true)
);

// Retirar Reposteo.
router.delete(
  '/posts/:ownerLiraId/:postId/repost',
  (req, res) => updatePostRelation(req, res, 'repost', false)
);

// Crear publicación con imagen o video.
router.post(
  '/posts',
  express.raw({
    type: [...IMAGE_TYPES, ...VIDEO_TYPES],
    limit: '50mb'
  }),
  async (req, res) => {
    const contentType = String(req.headers['content-type'] || '')
      .split(';')[0]
      .trim()
      .toLowerCase();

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

    const maxBytes = isVideo
      ? MAX_VIDEO_BYTES
      : MAX_IMAGE_BYTES;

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
        .doc(req.user.uid)
        .get();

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

      form.append(
        'file',
        new Blob([req.body], { type: contentType }),
        'lira-post'
      );
      form.append('folder', parameters.folder);
      form.append('public_id', parameters.public_id);
      form.append('timestamp', timestamp);
      form.append('api_key', config.apiKey);
      form.append(
        'signature',
        createSignature(parameters, config.apiSecret)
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
        console.error('[POST_MEDIA_UPLOAD_ERROR]', {
          status: uploadResponse.status,
          message: uploaded.error?.message || 'Upload failed'
        });

        throw new Error('No se pudo subir el archivo multimedia.');
      }

      const postRef = db.collection('users')
        .doc(req.user.uid)
        .collection('posts')
        .doc();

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
        likesCount: 0,
        repostsCount: 0,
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

// Resolver una publicación y comprobar los permisos de lectura.
async function resolveAccessiblePost(
  db,
  ownerLiraIdValue,
  postIdValue,
  viewerUid
) {
  const ownerLiraId = normalizeLiraId(ownerLiraIdValue);
  const postId = typeof postIdValue === 'string'
    ? postIdValue.trim()
    : '';

  if (!ownerLiraId || !postId || postId.length > 150) {
    return { error: 'invalid' };
  }

  const owner = await findAccount(db, ownerLiraId);

  if (!owner) {
    return { error: 'owner_not_found' };
  }

  const postRef = getPostReference(db, owner.uid, postId);
  const postSnapshot = await postRef.get();

  if (!postSnapshot.exists) {
    return { error: 'post_not_found' };
  }

  if (!await canViewPosts(db, owner, viewerUid)) {
    return { error: 'forbidden' };
  }

  return {
    owner,
    postRef,
    post: serializePost(postSnapshot)
  };
}

function sendPostAccessError(res, error) {
  if (error === 'invalid') {
    return res.status(400).json({
      success: false,
      error: 'La publicación indicada no es válida.'
    });
  }

  if (error === 'owner_not_found') {
    return res.status(404).json({
      success: false,
      error: 'No se encontró la cuenta de esta publicación.'
    });
  }

  if (error === 'post_not_found') {
    return res.status(404).json({
      success: false,
      error: 'La publicación ya no existe.'
    });
  }

  if (error === 'forbidden') {
    return res.status(403).json({
      success: false,
      error: 'No tienes autorización para acceder a esta publicación.'
    });
  }

  return res.status(500).json({
    success: false,
    error: 'No se pudo completar la operación.'
  });
}
function serializeComment(document) {
  const data = document.data() || {};
  const createdAt = data.createdAt;

  return {
    id: document.id,
    uid: data.uid || '',
    liraId: data.liraId || '',
    displayName: data.displayName || '',
    photoUrl: data.photoUrl || null,
    text: data.text || '',
    mediaType: data.mediaType || 'text',
    mediaUrl: data.mediaUrl || null,
    durationMs: Number(data.durationMs) || null,
    createdAt: createdAt && typeof createdAt.toDate === 'function'
      ? createdAt.toDate().toISOString()
      : createdAt || null
  };
}

// Consultar comentarios de una publicación.
router.get(
  '/posts/:ownerLiraId/:postId/comments',
  async (req, res) => {
    try {
      const db = getDatabase();
      const access = await resolveAccessiblePost(
        db,
        req.params.ownerLiraId,
        req.params.postId,
        req.user.uid
      );

      if (access.error) {
        return sendPostAccessError(res, access.error);
      }

      const snapshot = await access.postRef
        .collection('comments')
        .orderBy('createdAt', 'desc')
        .limit(50)
        .get();

      return res.json({
        success: true,
        result: {
          comments: snapshot.docs.map(serializeComment),
          total: snapshot.size
        }
      });
    } catch (error) {
      console.error('[POST_COMMENTS_GET_ERROR]', {
        code: error.code || 'POST_COMMENTS_GET_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudieron cargar los comentarios.'
      });
    }
  }
);

// Crear un comentario persistente.
router.post(
  '/posts/:ownerLiraId/:postId/comments',
  async (req, res) => {
    try {
      const text = typeof req.body?.text === 'string'
        ? req.body.text.trim()
        : '';

      if (!text || text.length > 1000) {
        return res.status(400).json({
          success: false,
          error: 'El comentario debe tener entre 1 y 1000 caracteres.'
        });
      }

      const db = getDatabase();
      const access = await resolveAccessiblePost(
        db,
        req.params.ownerLiraId,
        req.params.postId,
        req.user.uid
      );

      if (access.error) {
        return sendPostAccessError(res, access.error);
      }

      const profileSnapshot = await db.collection('users')
              .doc(req.user.uid)
        .get();

      if (!profileSnapshot.exists) {
        return res.status(404).json({
          success: false,
          error: 'No se encontró tu perfil.'
        });
      }

      const profile = profileSnapshot.data() || {};
      const normalizedId = normalizeLiraId(
        profile.liraId || profile.normalizedLiraId || ''
      );

      const commentRef = access.postRef
        .collection('comments')
        .doc();

      const comment = {
        uid: req.user.uid,
        liraId: normalizedId ? `@${normalizedId}` : '',
        displayName: profile.displayName || '',
        photoUrl: profile.photoUrl || null,
        text,
        createdAt: FieldValue.serverTimestamp()
      };

      await db.runTransaction(async transaction => {
        const postSnapshot = await transaction.get(access.postRef);

        if (!postSnapshot.exists) {
          throw new Error('POST_NOT_FOUND');
        }

        transaction.set(commentRef, comment);
        transaction.update(access.postRef, {
          commentsCount: FieldValue.increment(1)
        });
      });

      return res.status(201).json({
        success: true,
        result: {
          comment: {
            id: commentRef.id,
            ...comment,
            createdAt: new Date().toISOString()
          }
        }
      });
    } catch (error) {
      if (error.message === 'POST_NOT_FOUND') {
        return res.status(404).json({
          success: false,
          error: 'La publicación ya no existe.'
        });
      }

      console.error('[POST_COMMENT_CREATE_ERROR]', {
        code: error.code || 'POST_COMMENT_CREATE_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo publicar el comentario.'
      });
    }
  }
);

// Crear un comentario de audio y almacenarlo en Cloudinary.
router.post(
  '/posts/:ownerLiraId/:postId/comments/audio',
  express.raw({
    type: [...AUDIO_TYPES],
    limit: '10mb'
  }),
  async (req, res) => {
    const contentType = String(
      req.headers['content-type'] || ''
    )
      .split(';')[0]
      .trim()
      .toLowerCase();

    if (!AUDIO_TYPES.has(contentType)) {
      return res.status(415).json({
        success: false,
        error: 'El formato de audio no es compatible.'
      });
    }

    if (!Buffer.isBuffer(req.body) || req.body.length === 0) {
      return res.status(400).json({
        success: false,
        error: 'No se recibió un archivo de audio válido.'
      });
    }

    if (req.body.length > MAX_AUDIO_BYTES) {
      return res.status(413).json({
        success: false,
        error: 'El audio no puede superar los 10 MB.'
      });
    }

    const durationMs = Number(req.query.durationMs);

    if (
      !Number.isSafeInteger(durationMs) ||
      durationMs < 1000 ||
      durationMs > MAX_AUDIO_DURATION_MS
    ) {
      return res.status(400).json({
        success: false,
        error: 'El audio debe durar entre 1 segundo y 5 minutos.'
      });
    }

    let uploaded = null;

    try {
      const db = getDatabase();
      const access = await resolveAccessiblePost(
        db,
        req.params.ownerLiraId,
        req.params.postId,
        req.user.uid
      );

      if (access.error) {
        return sendPostAccessError(res, access.error);
      }

      const profileSnapshot = await db.collection('users')
        .doc(req.user.uid)
        .get();

      if (!profileSnapshot.exists) {
        return res.status(404).json({
          success: false,
          error: 'No se encontró tu perfil.'
        });
      }

      const profile = profileSnapshot.data() || {};
      const normalizedId = normalizeLiraId(
        profile.liraId || profile.normalizedLiraId || ''
      );

      uploaded = await uploadMedia({
        buffer: req.body,
        contentType,
        uid: req.user.uid,
        folder: 'lira/comments',
        resourceType: 'video',
        maxBytes: MAX_AUDIO_BYTES,
        fileName: 'lira-post-comment-audio'
      });

      const commentRef = access.postRef
        .collection('comments')
        .doc();

      const comment = {
        uid: req.user.uid,
        liraId: normalizedId ? `@${normalizedId}` : '',
        displayName: profile.displayName || '',
        photoUrl: profile.photoUrl || null,
        text: '',
        mediaType: 'audio',
        mediaUrl: uploaded.secureUrl,
        mediaPublicId: uploaded.publicId,
        contentType,
        durationMs,
        createdAt: FieldValue.serverTimestamp()
      };

      await db.runTransaction(async transaction => {
        const postSnapshot = await transaction.get(access.postRef);

        if (!postSnapshot.exists) {
          const error = new Error('POST_NOT_FOUND');
          error.statusCode = 404;
          throw error;
        }

        transaction.set(commentRef, comment);
        transaction.update(access.postRef, {
          commentsCount: FieldValue.increment(1)
        });
      });

      const savedSnapshot = await commentRef.get();

      return res.status(201).json({
        success: true,
        result: {
          comment: serializeComment(savedSnapshot)
        }
      });
    } catch (error) {
      if (uploaded?.publicId) {
        try {
          await deleteMedia({
            publicId: uploaded.publicId,
            resourceType: uploaded.resourceType || 'video'
          });
        } catch (cleanupError) {
          console.error('[POST_COMMENT_AUDIO_CLEANUP_ERROR]', {
            message: cleanupError.message
          });
        }
      }

      if (error.message === 'POST_NOT_FOUND') {
        return res.status(404).json({
          success: false,
          error: 'La publicación ya no existe.'
        });
      }

      console.error('[POST_COMMENT_AUDIO_CREATE_ERROR]', {
        code: error.code || 'POST_COMMENT_AUDIO_CREATE_ERROR',
        message: error.message
      });

      const statusCode = [
        400,
        401,
        403,
        404,
        413,
        415,
        502,
        503
      ].includes(error.statusCode)
        ? error.statusCode
        : 500;

      return res.status(statusCode).json({
        success: false,
        error: statusCode === 500
          ? 'No se pudo publicar el comentario de audio.'
          : error.message || 'No se pudo publicar el comentario de audio.'
      });
    }
  }
);

// Guardar una publicación.
router.post(
  '/posts/:ownerLiraId/:postId/save',
  async (req, res) => {
    try {
      const db = getDatabase();
      const access = await resolveAccessiblePost(
        db,
        req.params.ownerLiraId,
        req.params.postId,
        req.user.uid
      );

      if (access.error) {
        return sendPostAccessError(res, access.error);
      }

      const savedRef = db.collection('users')
        .doc(req.user.uid)
        .collection('savedPosts')
        .doc(getRelationId(access.owner.uid, req.params.postId));

      await savedRef.set({
        ownerUid: access.owner.uid,
        ownerLiraId: access.owner.liraId,
        postId: req.params.postId,
        uid: req.user.uid,
        createdAt: FieldValue.serverTimestamp()
      }, { merge: true });

      return res.json({
        success: true,
        result: {
          saved: true
        }
      });
    } catch (error) {
      console.error('[POST_SAVE_ERROR]', {
        code: error.code || 'POST_SAVE_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo guardar la publicación.'
      });
    }
  }
   );

// Quitar una publicación de guardados.
router.delete(
  '/posts/:ownerLiraId/:postId/save',
  async (req, res) => {
    try {
      const db = getDatabase();
      const access = await resolveAccessiblePost(
        db,
        req.params.ownerLiraId,
        req.params.postId,
        req.user.uid
      );

      if (access.error) {
        return sendPostAccessError(res, access.error);
      }

      const savedRef = db.collection('users')
        .doc(req.user.uid)
        .collection('savedPosts')
        .doc(getRelationId(access.owner.uid, req.params.postId));

      await savedRef.delete();

      return res.json({
        success: true,
        result: {
          saved: false
        }
      });
    } catch (error) {
      console.error('[POST_UNSAVE_ERROR]', {
        code: error.code || 'POST_UNSAVE_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo quitar la publicación de guardados.'
      });
    }
  }
);

// Consultar publicaciones guardadas por la cuenta autenticada.
router.get('/posts/saved', async (req, res) => {
  try {
    const db = getDatabase();
    const savedRef = db.collection('users')
      .doc(req.user.uid)
      .collection('savedPosts');

    const snapshot = await savedRef
      .orderBy('createdAt', 'desc')
      .limit(PROFILE_POST_LIMIT)
      .get();

    const posts = await loadRelationPosts(
      db,
      snapshot,
      req.user.uid
    );

    return res.json({
      success: true,
      result: {
        posts,
        total: snapshot.size
      }
    });
  } catch (error) {
    console.error('[POSTS_SAVED_GET_ERROR]', {
      code: error.code || 'POSTS_SAVED_GET_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudieron cargar las publicaciones guardadas.'
    });
  }
});

// Reportar una publicación.
router.post(
  '/posts/:ownerLiraId/:postId/report',
  async (req, res) => {
    try {
      const allowedReasons = new Set([
        'spam',
        'harassment',
        'inappropriate',
        'violence',
        'false_information',
        'other'
      ]);

      const reason = typeof req.body?.reason === 'string'
        ? req.body.reason.trim()
        : '';

      const details = typeof req.body?.details === 'string'
        ? req.body.details.trim()
        : '';

      if (!allowedReasons.has(reason)) {
        return res.status(400).json({
          success: false,
          error: 'Selecciona un motivo válido para el reporte.'
        });
      }

      if (details.length > 500) {
        return res.status(400).json({
          success: false,
          error: 'Los detalles no pueden superar los 500 caracteres.'
        });
      }

      const db = getDatabase();
      const access = await resolveAccessiblePost(
        db,
        req.params.ownerLiraId,
        req.params.postId,
        req.user.uid
      );

      if (access.error) {
        return sendPostAccessError(res, access.error);
      }

      const reportId = crypto.createHash('sha256')
        .update([
          req.user.uid,
          access.owner.uid,
          req.params.postId
        ].join('_'))
        .digest('hex');

      const reportRef = db.collection('postReports')
        .doc(reportId);

      const existingReport = await reportRef.get();

      if (existingReport.exists) {
        return res.json({
          success: true,
          result: {
            reported: true,
            alreadyReported: true
          }
        });
      }

      await reportRef.create({
        reporterUid: req.user.uid,
        ownerUid: access.owner.uid,
        ownerLiraId: access.owner.liraId,
        postId: req.params.postId,
        reason,
        details,
        status: 'pending',
        createdAt: FieldValue.serverTimestamp()
      });

      return res.status(201).json({
        success: true,
        result: {
          reported: true,
          alreadyReported: false
        }
      });
    } catch (error) {
      console.error('[POST_REPORT_ERROR]', {
        code: error.code || 'POST_REPORT_ERROR',
        message: error.message
      });

      return res.status(500).json({
        success: false,
        error: 'No se pudo enviar el reporte.'
      });
    }
  }
);

module.exports = router;
