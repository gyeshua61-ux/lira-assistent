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

const MAX_VIDEO_SECONDS = 6;
const MAX_UPLOAD_BYTES = 30 * 1024 * 1024;

function getDatabase() {
  return getFirestore(getFirebaseApp());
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

  if (
    !config.cloudName ||
    !config.apiKey ||
    !config.apiSecret
  ) {
    const error = new Error(
      'Cloudinary no está configurado.'
    );
    error.statusCode = 503;
    throw error;
  }

  return config;
}
async function deleteCloudinaryVideo(
  publicId,
  config
) {
  const timestamp = String(
    Math.floor(Date.now() / 1000)
  );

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
    createSignature(parameters, config.apiSecret)
  );

  await fetch(
    `https://api.cloudinary.com/v1_1/${config.cloudName}/video/destroy`,
    {
      method: 'POST',
      body: form
    }
  );
}

router.get('/accounts/profile/cover', async (req, res) => {
  try {
    const snapshot = await getDatabase()
      .collection('users')
      .doc(req.user.uid)
      .get();

    const profile = snapshot.exists
      ? snapshot.data()
      : {};

    return res.json({
      success: true,
      result: {
        coverUrl: profile.coverUrl || null,
        coverType: profile.coverType || null,
        duration: profile.coverDuration || null
      }
    });
  } catch (error) {
    console.error(
      '[PROFILE_COVER_GET_ERROR]',
      error.message
    );

    return res.status(500).json({
      success: false,
      error: 'No se pudo consultar la portada.'
    });
  }
});
router.put(
  '/accounts/profile/cover',
  express.raw({
    type: [
      'image/jpeg',
      'image/png',
      'image/webp',
      'video/mp4',
      'video/quicktime',
      'video/webm'
    ],
    limit: '30mb'
  }),
  async (req, res) => {
    const contentType = String(
      req.headers['content-type'] || ''
    ).split(';')[0].trim().toLowerCase();

    const imageTypes = [
      'image/jpeg',
      'image/png',
      'image/webp'
    ];

    const videoTypes = [
      'video/mp4',
      'video/quicktime',
      'video/webm'
    ];

    const isVideo = videoTypes.includes(contentType);

    if (
      !imageTypes.includes(contentType) &&
      !isVideo
    ) {
      return res.status(415).json({
        success: false,
        error: 'Formato de portada no permitido.'
      });
    }

    if (
      !Buffer.isBuffer(req.body) ||
      req.body.length === 0
    ) {
      return res.status(400).json({
        success: false,
        error: 'No se recibió un archivo válido.'
      });
    }

    if (req.body.length > MAX_UPLOAD_BYTES) {
      return res.status(413).json({
        success: false,
        error: 'El archivo no puede superar los 30 MB.'
      });
    }

    try {
      const config = getCloudinaryConfig();
      const resourceType = isVideo ? 'video' : 'image';
      const timestamp = String(
        Math.floor(Date.now() / 1000)
      );

      const parameters = {
        folder: 'lira/profile-covers',
        overwrite: 'true',
        public_id: `cover_${req.user.uid}`,
        timestamp
      };
            const form = new FormData();
      form.append(
        'file',
        new Blob([req.body], { type: contentType }),
        'profile-cover'
      );

      for (const [key, value] of Object.entries(parameters)) {
        form.append(key, value);
      }

      form.append('api_key', config.apiKey);
      form.append(
        'signature',
        createSignature(parameters, config.apiSecret)
      );

      const response = await fetch(
        `https://api.cloudinary.com/v1_1/${config.cloudName}/${resourceType}/upload`,
        { method: 'POST', body: form }
      );

      const uploaded = await response.json();

      if (!response.ok || !uploaded.secure_url) {
        throw new Error(
          'Cloudinary no pudo guardar la portada.'
        );
      }

      const duration = isVideo
        ? Number(uploaded.duration)
        : null;

      if (
        isVideo &&
        (
          !Number.isFinite(duration) ||
          duration <= 0 ||
          duration > MAX_VIDEO_SECONDS
        )
      ) {
        await deleteCloudinaryVideo(
          uploaded.public_id,
          config
        );

        return res.status(400).json({
          success: false,
          error: 'El video debe durar como máximo 6 segundos.'
        });
      }

      await getDatabase()
        .collection('users')
        .doc(req.user.uid)
        .set({
          coverUrl: uploaded.secure_url,
          coverType: isVideo ? 'video' : 'image',
          coverPublicId: uploaded.public_id,
          coverDuration: duration,
          updatedAt: FieldValue.serverTimestamp()
        }, { merge: true });

      return res.json({
        success: true,
        result: {
          coverUrl: uploaded.secure_url,
          coverType: isVideo ? 'video' : 'image',
          duration
        }
      });
    } catch (error) {
      console.error('[PROFILE_COVER_UPLOAD_ERROR]', {
        message: error.message
      });

      return res.status(error.statusCode || 500).json({
        success: false,
        error: error.message ||
          'No se pudo guardar la portada.'
      });
    }
  }
);

module.exports = router;
