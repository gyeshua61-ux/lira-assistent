'use strict';

const express = require('express');

const {
  getFirestore,
  FieldValue,
  Timestamp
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

const STORY_DURATION_MS = 24 * 60 * 60 * 1000;
const MAX_STORY_BYTES = 50 * 1024 * 1024;
const MAX_STORIES_PER_ACCOUNT = 50;
const MAX_FEED_ACCOUNTS = 100;
const MAX_CAPTION_LENGTH = 500;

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

function createError(message, statusCode = 500) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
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

function normalizeStoryId(value) {
  if (
    typeof value !== 'string' ||
    value.length < 1 ||
    value.length > 150 ||
    !/^[a-zA-Z0-9_-]+$/.test(value)
  ) {
    return null;
  }

  return value;
}

async function findUserId(db, value) {
  const normalized = normalizeLiraId(value);

  if (!normalized) {
    return null;
  }

  const snapshot = await db
    .collection('liraIds')
    .doc(normalized)
    .get();

  if (!snapshot.exists) {
    return null;
  }

  const uid = snapshot.data()?.uid;

  return typeof uid === 'string' && uid
    ? uid
    : null;
}

async function getAccount(db, uid) {
  const snapshot = await db
    .collection('users')
    .doc(uid)
    .get();

  if (!snapshot.exists) {
    return null;
  }

  const profile = snapshot.data() || {};

  const normalizedId = normalizeLiraId(
    profile.liraId ||
    profile.normalizedLiraId ||
    ''
  );

  if (!normalizedId) {
    return null;
  }

  return {
    uid,
    liraId: `@${normalizedId}`,
    displayName: profile.displayName || '',
    photoUrl: profile.photoUrl || null,
    isPrivate: profile.isPrivate === true
  };
}

async function canViewStories(db, account, viewerUid) {
  if (!account || !viewerUid) {
    return false;
  }

  if (account.uid === viewerUid) {
    return true;
  }

  if (account.isPrivate !== true) {
    return true;
  }

  const followerSnapshot = await db
    .collection('users')
    .doc(account.uid)
    .collection('followers')
    .doc(viewerUid)
    .get();

  return followerSnapshot.exists;
}

function serializeStory(document) {
  const data = document.data() || {};

  const createdAt = data.createdAt;
  const expiresAt = data.expiresAt;

  return {
    id: document.id,
    ownerUid: data.ownerUid || '',
    ownerLiraId: data.ownerLiraId || '',
    displayName: data.displayName || '',
    photoUrl: data.photoUrl || null,
    mediaUrl: data.mediaUrl || '',
    mediaType: data.mediaType || '',
    contentType: data.contentType || '',
    caption: data.caption || '',
    duration: Number(data.duration) || null,
    viewsCount: Number(data.viewsCount) || 0,
    createdAt: createdAt &&
      typeof createdAt.toDate === 'function'
      ? createdAt.toDate().toISOString()
      : null,
    expiresAt: expiresAt &&
      typeof expiresAt.toDate === 'function'
      ? expiresAt.toDate().toISOString()
      : null
  };
}

function getStoriesCollection(db, uid) {
  return db
    .collection('users')
    .doc(uid)
    .collection('stories');
}

async function getActiveStories(db, uid) {
  const snapshot = await getStoriesCollection(db, uid)
    .where('expiresAt', '>', Timestamp.now())
    .orderBy('expiresAt', 'desc')
    .limit(MAX_STORIES_PER_ACCOUNT)
    .get();

  const stories = snapshot.docs.map(serializeStory);

  return stories.sort((a, b) => {
    return new Date(b.createdAt).getTime() -
      new Date(a.createdAt).getTime();
  });
}

function sendServerError(res, error, tag, message) {
  console.error(`[${tag}]`, {
    code: error.code || tag,
    message: error.message
  });

  const statusCode = [
    400,
    401,
    403,
    404,
    409,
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
      ? message
      : error.message || message
  });
}

// Consultar las historias de las cuentas seguidas
// y las historias propias de la cuenta autenticada.
router.get('/stories/feed', async (req, res) => {
  try {
    const db = getDatabase();
    const currentUid = req.user.uid;

    const followingSnapshot = await db
      .collection('users')
      .doc(currentUid)
      .collection('following')
      .limit(MAX_FEED_ACCOUNTS - 1)
      .get();

    const accountUids = new Set([currentUid]);

    for (const document of followingSnapshot.docs) {
      accountUids.add(document.id);
    }

    const accountResults = await Promise.all(
      [...accountUids].map(async uid => {
        const account = await getAccount(db, uid);

        if (!account) {
          return null;
        }

        const canView = await canViewStories(
          db,
          account,
          currentUid
        );

        if (!canView) {
          return null;
        }

        const stories = await getActiveStories(db, uid);

        if (stories.length === 0) {
          return null;
        }

        return {
          account: {
            uid: account.uid,
            liraId: account.liraId,
            displayName: account.displayName,
            photoUrl: account.photoUrl
          },
          stories
        };
      })
    );

    const groups = accountResults
      .filter(Boolean)
      .sort((a, b) => {
        const latestA = new Date(
          a.stories[0].createdAt
        ).getTime();

        const latestB = new Date(
          b.stories[0].createdAt
        ).getTime();

        return latestB - latestA;
      });

    return res.json({
      success: true,
      result: {
        groups,
        totalAccounts: groups.length
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'STORIES_FEED_ERROR',
      'No se pudieron cargar las historias.'
    );
  }
});

// Consultar las historias activas de un perfil.
router.get('/stories/:liraId', async (req, res) => {
  try {
    const db = getDatabase();

    const targetUid = await findUserId(
      db,
      req.params.liraId
    );

    if (!targetUid) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    const account = await getAccount(db, targetUid);

    if (!account) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    const allowed = await canViewStories(
      db,
      account,
      req.user.uid
    );

    if (!allowed) {
      return res.status(403).json({
        success: false,
        error: 'Esta cuenta es privada. Necesitas autorización para ver sus historias.',
        result: {
          stories: [],
          isPrivate: true
        }
      });
    }

    const stories = await getActiveStories(
      db,
      targetUid
    );

    return res.json({
      success: true,
      result: {
        account: {
          uid: account.uid,
          liraId: account.liraId,
          displayName: account.displayName,
          photoUrl: account.photoUrl
        },
        stories,
        total: stories.length
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'STORIES_ACCOUNT_GET_ERROR',
      'No se pudieron consultar las historias del perfil.'
    );
  }
});

// Crear una historia con imagen o video.
router.post(
  '/stories',
  express.raw({
    type: [...IMAGE_TYPES, ...VIDEO_TYPES],
    limit: '50mb'
  }),
  async (req, res) => {
    const contentType = String(
      req.headers['content-type'] || ''
    )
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
        error: 'No se recibió un archivo multimedia válido.'
      });
    }

    if (req.body.length > MAX_STORY_BYTES) {
      return res.status(413).json({
        success: false,
        error: 'La historia no puede superar los 50 MB.'
      });
    }

    const caption = typeof req.query.caption === 'string'
      ? req.query.caption.trim()
      : '';

    if (caption.length > MAX_CAPTION_LENGTH) {
      return res.status(400).json({
        success: false,
        error: 'El texto de la historia no puede superar los 500 caracteres.'
      });
    }

    let uploaded = null;

    try {
      const db = getDatabase();
      const uid = req.user.uid;

      const account = await getAccount(db, uid);

      if (!account) {
        return res.status(409).json({
          success: false,
          error: 'Primero debes configurar tu perfil LIRA.'
        });
      }

      const resourceType = isVideo ? 'video' : 'image';

      uploaded = await uploadMedia({
        buffer: req.body,
        contentType,
        uid,
        folder: 'lira/stories',
        resourceType,
        maxBytes: MAX_STORY_BYTES,
        fileName: isVideo
          ? 'lira-story-video'
          : 'lira-story-image'
      });

      const storyRef = getStoriesCollection(db, uid).doc();

      const expiresAt = Timestamp.fromMillis(
        Date.now() + STORY_DURATION_MS
      );

      const storyData = {
        ownerUid: uid,
        ownerLiraId: account.liraId,
        displayName: account.displayName,
        photoUrl: account.photoUrl,
        mediaUrl: uploaded.secureUrl,
        mediaPublicId: uploaded.publicId,
        mediaType: resourceType,
        contentType,
        caption,
        duration: uploaded.duration || null,
        viewsCount: 0,
        createdAt: FieldValue.serverTimestamp(),
        expiresAt
      };

      await storyRef.set(storyData);

      const savedSnapshot = await storyRef.get();

      return res.status(201).json({
        success: true,
        result: {
          story: serializeStory(savedSnapshot)
        }
      });
    } catch (error) {
      if (uploaded?.publicId) {
        try {
          await deleteMedia({
            publicId: uploaded.publicId,
            resourceType: uploaded.resourceType || (
              isVideo ? 'video' : 'image'
            )
          });
        } catch (cleanupError) {
          console.error('[STORIES_UPLOAD_CLEANUP_ERROR]', {
            message: cleanupError.message
          });
        }
      }

      return sendServerError(
        res,
        error,
        'STORIES_CREATE_ERROR',
        'No se pudo publicar la historia.'
      );
    }
  }
);

// Registrar una visualización sin duplicar el contador.
router.post(
  '/stories/:storyId/view',
  async (req, res) => {
    try {
      const storyId = normalizeStoryId(
        req.params.storyId
      );

      if (!storyId) {
        return res.status(400).json({
          success: false,
          error: 'El identificador de la historia no es válido.'
        });
      }

      const db = getDatabase();
      const viewerUid = req.user.uid;

      const ownerUid = typeof req.body?.ownerUid === 'string'
        ? req.body.ownerUid.trim()
        : '';

      if (
        !ownerUid ||
        !/^[a-zA-Z0-9_-]{1,128}$/.test(ownerUid)
      ) {
        return res.status(400).json({
          success: false,
          error: 'No se indicó una cuenta propietaria válida.'
        });
      }

      const account = await getAccount(db, ownerUid);

      if (!account) {
        return res.status(404).json({
          success: false,
          error: 'No se encontró la cuenta propietaria.'
        });
      }

      const allowed = await canViewStories(
        db,
        account,
        viewerUid
      );

      if (!allowed) {
        return res.status(403).json({
          success: false,
          error: 'No tienes autorización para ver esta historia.'
        });
      }

      const storyRef = getStoriesCollection(
        db,
        ownerUid
      ).doc(storyId);

      const viewRef = storyRef
        .collection('views')
        .doc(viewerUid);

      const result = await db.runTransaction(
        async transaction => {
          const storySnapshot = await transaction.get(
            storyRef
          );

          if (!storySnapshot.exists) {
            return { notFound: true };
          }

          const story = storySnapshot.data() || {};

          if (
            !story.expiresAt ||
            typeof story.expiresAt.toMillis !== 'function' ||
            story.expiresAt.toMillis() <= Date.now()
          ) {
            return { expired: true };
          }

          if (story.ownerUid !== ownerUid) {
            return { notFound: true };
          }

          if (viewerUid === ownerUid) {
            return {
              recorded: false,
              viewsCount: Number(story.viewsCount) || 0
            };
          }

          const viewSnapshot = await transaction.get(
            viewRef
          );

          if (viewSnapshot.exists) {
            return {
              recorded: false,
              viewsCount: Number(story.viewsCount) || 0
            };
          }

          transaction.set(viewRef, {
            uid: viewerUid,
            createdAt: FieldValue.serverTimestamp()
          });

          transaction.update(storyRef, {
            viewsCount: FieldValue.increment(1)
          });

          return {
            recorded: true,
            viewsCount: (Number(story.viewsCount) || 0) + 1
          };
        }
      );

      if (result.notFound) {
        return res.status(404).json({
          success: false,
          error: 'La historia no existe.'
        });
      }

      if (result.expired) {
        return res.status(410).json({
          success: false,
          error: 'Esta historia ya expiró.'
        });
      }

      return res.json({
        success: true,
        result
      });
    } catch (error) {
      return sendServerError(
        res,
        error,
        'STORIES_VIEW_ERROR',
        'No se pudo registrar la visualización.'
      );
    }
  }
);

// Eliminar una historia propia.
router.delete(
  '/stories/:storyId',
  async (req, res) => {
    try {
      const storyId = normalizeStoryId(
        req.params.storyId
      );

      if (!storyId) {
        return res.status(400).json({
          success: false,
          error: 'El identificador de la historia no es válido.'
        });
      }

      const db = getDatabase();
      const storyRef = getStoriesCollection(
        db,
        req.user.uid
      ).doc(storyId);

      const snapshot = await storyRef.get();

      if (!snapshot.exists) {
        return res.status(404).json({
          success: false,
          error: 'No se encontró esta historia.'
        });
      }

      const story = snapshot.data() || {};

      if (story.ownerUid !== req.user.uid) {
        return res.status(403).json({
          success: false,
          error: 'Solo puedes eliminar tus propias historias.'
        });
      }

      await storyRef.delete();

      if (
        typeof story.mediaPublicId === 'string' &&
        story.mediaPublicId
      ) {
        try {
          await deleteMedia({
            publicId: story.mediaPublicId,
            resourceType: story.mediaType === 'video'
              ? 'video'
              : 'image'
          });
        } catch (cleanupError) {
          console.error('[STORIES_MEDIA_DELETE_ERROR]', {
            storyId,
            message: cleanupError.message
          });
        }
      }

      return res.json({
        success: true,
        result: {
          deleted: true,
          storyId
        }
      });
    } catch (error) {
      return sendServerError(
        res,
        error,
        'STORIES_DELETE_ERROR',
        'No se pudo eliminar la historia.'
      );
    }
  }
);

module.exports = router;
