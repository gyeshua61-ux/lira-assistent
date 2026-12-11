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

const router = express.Router();

router.use(requireAuth);

function getDatabase() {
  return getFirestore(getFirebaseApp());
}

function normalizeText(value, maxLength) {
  if (value === undefined || value === null) {
    return '';
  }

  if (typeof value !== 'string') {
    return null;
  }

  const normalized = value.trim();

  if (normalized.length > maxLength) {
    return null;
  }

  return normalized;
}

function normalizeExternalLink(value) {
  const normalized = normalizeText(value, 200);

  if (normalized === null) {
    return null;
  }

  if (!normalized) {
    return '';
  }

  const candidate = /^https?:\/\//i.test(normalized)
    ? normalized
    : `https://${normalized}`;

  try {
    const parsed = new URL(candidate);

    if (
      !['http:', 'https:'].includes(parsed.protocol) ||
      !parsed.hostname.includes('.')
    ) {
      return null;
    }

    return parsed.toString();
  } catch (_) {
    return null;
  }
}

// Consultar los datos adicionales del perfil propio.
router.get('/accounts/profile/details', async (req, res) => {
  try {
    const snapshot = await getDatabase()
      .collection('users')
      .doc(req.user.uid)
      .get();

    const profile = snapshot.exists
      ? snapshot.data() || {}
      : {};

    return res.json({
      success: true,
      result: {
        bio: profile.bio || '',
        externalLink: profile.externalLink || '',
        pronouns: profile.pronouns || ''
      }
    });
  } catch (error) {
    console.error('[PROFILE_DETAILS_GET_ERROR]', {
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudieron consultar los datos del perfil.'
    });
  }
});

// Guardar la biografía, el enlace externo y los pronombres.
router.put('/accounts/profile/details', async (req, res) => {
  const body = req.body;

  if (
    !body ||
    typeof body !== 'object' ||
    Array.isArray(body)
  ) {
    return res.status(400).json({
      success: false,
      error: 'Los datos del perfil no son válidos.'
    });
  }

  const bio = normalizeText(body.bio, 300);
  const pronouns = normalizeText(body.pronouns, 60);
  const externalLink = normalizeExternalLink(
    body.externalLink
  );

  if (bio === null) {
    return res.status(400).json({
      success: false,
      error: 'La biografía no puede superar los 300 caracteres.'
    });
  }

  if (pronouns === null) {
    return res.status(400).json({
      success: false,
      error: 'Los pronombres no pueden superar los 60 caracteres.'
    });
  }

  if (externalLink === null) {
    return res.status(400).json({
      success: false,
      error: 'El enlace externo no es válido.'
    });
  }

  try {
    await getDatabase()
      .collection('users')
      .doc(req.user.uid)
      .set({
        bio,
        externalLink,
        pronouns,
        updatedAt: FieldValue.serverTimestamp()
      }, {
        merge: true
      });

    return res.json({
      success: true,
      result: {
        bio,
        externalLink,
        pronouns
      }
    });
  } catch (error) {
    console.error('[PROFILE_DETAILS_SAVE_ERROR]', {
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudieron guardar los datos del perfil.'
    });
  }
});

module.exports = router;
