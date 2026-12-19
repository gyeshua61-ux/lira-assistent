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
  uploadProfileImage
} = require('./cloudinary-service');

const router = express.Router();

router.use(requireAuth);

let database = null;

function getDatabase() {
  if (!database) {
    database = getFirestore(getFirebaseApp());
  }

  return database;
}

// Normalizar identificadores LIRA.
function normalizeLiraId(value) {
  if (typeof value !== 'string') {
    return null;
  }

  const normalized = value
    .trim()
    .replace(/^@/, '')
    .toLowerCase();

  if (!/^[a-z0-9_]{3,20}$/.test(normalized)) {
    return null;
  }

  return normalized;
}

// Validar el nombre visible.
function normalizeDisplayName(value) {
  if (typeof value !== 'string') {
    return null;
  }

  const name = value.trim();

  if (name.length < 2 || name.length > 40) {
    return null;
  }

  return name;
}

// Normalizar texto para búsquedas parciales.
function normalizeSearchText(value) {
  if (typeof value !== 'string') {
    return '';
  }

  return value
    .trim()
    .replace(/^@/, '')
    .normalize('NFD')
    .replace(/\p{Diacritic}/gu, '')
    .toLowerCase()
    .replace(/\s+/g, ' ');
}

// Consultar el perfil de la cuenta autenticada.
router.get('/accounts/profile', async (req, res) => {
  try {
    const db = getDatabase();

    const profileSnapshot = await db
      .collection('users')
      .doc(req.user.uid)
      .get();

    if (!profileSnapshot.exists) {
      return res.json({
        success: true,
        result: {
          exists: false,
          profile: null
        }
      });
    }

    const profile = profileSnapshot.data() || {};

    const normalizedLiraId = normalizeLiraId(
      profile.liraId ||
      profile.normalizedLiraId ||
      ''
    );

    if (!normalizedLiraId) {
      return res.json({
        success: true,
        result: {
          exists: false,
          profile: null
        }
      });
    }

    return res.json({
      success: true,
      result: {
        exists: true,
        profile: {
          uid: req.user.uid,
          liraId: `@${normalizedLiraId}`,
          displayName: profile.displayName || '',
          email: profile.email || req.user.email || '',
          photoUrl: profile.photoUrl || null,
          isPrivate: profile.isPrivate === true
        }
      }
    });

  } catch (error) {
    console.error('[ACCOUNT_PROFILE_GET_ERROR]', {
      code: error.code || 'ACCOUNT_PROFILE_GET_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo consultar el perfil de LIRA.'
    });
  }
});

// Actualizar la privacidad de la cuenta autenticada.
router.patch('/accounts/profile/privacy', async (req, res) => {
  const body = req.body;

  if (
    !body ||
    typeof body !== 'object' ||
    Array.isArray(body) ||
    typeof body.isPrivate !== 'boolean'
  ) {
    return res.status(400).json({
      success: false,
      error: 'Debes indicar un estado de privacidad válido.'
    });
  }

  try {
    const db = getDatabase();

    const profileRef = db
      .collection('users')
      .doc(req.user.uid);

    const profileSnapshot = await profileRef.get();

    if (!profileSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró tu perfil de LIRA.'
      });
    }

    await profileRef.update({
      isPrivate: body.isPrivate,
      updatedAt: FieldValue.serverTimestamp()
    });

    return res.json({
      success: true,
      result: {
        isPrivate: body.isPrivate
      }
    });

  } catch (error) {
    console.error('[ACCOUNT_PRIVACY_UPDATE_ERROR]', {
      code: error.code || 'ACCOUNT_PRIVACY_UPDATE_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo actualizar la privacidad de la cuenta.'
    });
  }
});

// Subir y guardar la foto de perfil.
router.put(
  '/accounts/profile/photo',
  express.raw({
    type: [
      'image/jpeg',
      'image/png',
      'image/webp'
    ],
    limit: '5mb'
  }),
  async (req, res) => {
    const contentType = String(
      req.headers['content-type'] || ''
    )
      .split(';')[0]
      .trim()
      .toLowerCase();

    const allowedTypes = [
      'image/jpeg',
      'image/png',
      'image/webp'
    ];

    if (!allowedTypes.includes(contentType)) {
      return res.status(415).json({
        success: false,
        error: 'Solo se permiten imágenes JPG, PNG o WEBP.'
      });
    }

    if (!Buffer.isBuffer(req.body) || req.body.length === 0) {
      return res.status(400).json({
        success: false,
        error: 'No se recibió ninguna imagen válida.'
      });
    }

    try {
      const uploaded = await uploadProfileImage({
        buffer: req.body,
        contentType,
        uid: req.user.uid
      });

      const db = getDatabase();

      await db
        .collection('users')
        .doc(req.user.uid)
        .set({
          uid: req.user.uid,
          photoUrl: uploaded.photoUrl,
          photoPublicId: uploaded.publicId,
          updatedAt: FieldValue.serverTimestamp()
        }, {
          merge: true
        });

      return res.json({
        success: true,
        result: {
          photoUrl: uploaded.photoUrl
        }
      });

    } catch (error) {
      console.error('[ACCOUNT_PROFILE_PHOTO_ERROR]', {
        code: error.code || 'ACCOUNT_PROFILE_PHOTO_ERROR',
        message: error.message
      });

      const statusCode = [
        400,
        413,
        415,
        502,
        503
      ].includes(error.statusCode)
        ? error.statusCode
        : 500;

      return res.status(statusCode).json({
        success: false,
        error: error.message ||
          'No se pudo actualizar la foto de perfil.'
      });
    }
  }
);

// Registrar el identificador único de una cuenta.
router.post('/accounts/profile', async (req, res) => {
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

  const normalizedLiraId = normalizeLiraId(body.liraId);
  const displayName = normalizeDisplayName(body.displayName);
  const normalizedDisplayName = normalizeSearchText(displayName);

  if (!normalizedLiraId) {
    return res.status(400).json({
      success: false,
      error: 'El identificador LIRA debe tener entre 3 y 20 caracteres y utilizar solo letras, números o guion bajo.'
    });
  }

  if (!displayName) {
    return res.status(400).json({
      success: false,
      error: 'El nombre visible debe tener entre 2 y 40 caracteres.'
    });
  }

  const uid = req.user.uid;
  const liraId = `@${normalizedLiraId}`;

  try {
    const db = getDatabase();

    const profileRef = db
      .collection('users')
      .doc(uid);

    const identifierRef = db
      .collection('liraIds')
      .doc(normalizedLiraId);

    const result = await db.runTransaction(async transaction => {
      const profileSnapshot = await transaction.get(profileRef);
      const identifierSnapshot = await transaction.get(identifierRef);

      const existingProfile = profileSnapshot.exists
        ? profileSnapshot.data()
        : {};

      const existingIdentifier = identifierSnapshot.exists
        ? identifierSnapshot.data()
        : null;

      // No permitir que otra cuenta utilice el identificador.
      if (
        existingIdentifier &&
        existingIdentifier.uid !== uid
      ) {
        const error = new Error(
          'Ese identificador LIRA ya está ocupado.'
        );

        error.statusCode = 409;
        throw error;
      }

      // Evitar que una cuenta cambie su identificador
      // mediante una segunda reserva.
      const previousId = normalizeLiraId(
        existingProfile.liraId ||
        existingProfile.normalizedLiraId ||
        ''
      );

      if (
        previousId &&
        previousId !== normalizedLiraId
      ) {
        const error = new Error(
          'Esta cuenta ya tiene un identificador LIRA asignado.'
        );

        error.statusCode = 409;
        throw error;
      }

      transaction.set(identifierRef, {
        uid,
        liraId,
        normalizedLiraId,
        createdAt: existingIdentifier
          ? existingIdentifier.createdAt ||
            FieldValue.serverTimestamp()
          : FieldValue.serverTimestamp()
      });

      transaction.set(profileRef, {
        uid,
        displayName,
        normalizedDisplayName,
        email: req.user.email || existingProfile.email || '',
        liraId,
        normalizedLiraId,
        updatedAt: FieldValue.serverTimestamp()
      }, {
        merge: true
      });
            return {
        liraId,
        displayName
      };
    });

    return res.status(201).json({
      success: true,
      result
    });

  } catch (error) {
    if (error.statusCode === 409) {
      return res.status(409).json({
        success: false,
        error: error.message
      });
    }

    console.error('[ACCOUNT_PROFILE_ERROR]', {
      code: error.code || 'ACCOUNT_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo registrar el perfil de LIRA.'
    });
  }
});

// Buscar una cuenta mediante su identificador exacto.
router.get('/accounts/search', async (req, res) => {
  const normalizedLiraId = normalizeLiraId(req.query.liraId);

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
        error: 'No se encontró ninguna cuenta con ese identificador LIRA.'
      });
    }

    const identifier = identifierSnapshot.data();

    if (
      !identifier ||
      typeof identifier.uid !== 'string' ||
      !identifier.uid
    ) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró ninguna cuenta con ese identificador LIRA.'
      });
    }

    const profileSnapshot = await db
      .collection('users')
      .doc(identifier.uid)
      .get();

    if (!profileSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró ninguna cuenta con ese identificador LIRA.'
      });
    }

    const profile = profileSnapshot.data() || {};

    // Solo devolver información necesaria para identificar
    // la cuenta y permitir posteriormente una invitación.
    return res.json({
      success: true,
      result: {
        uid: identifier.uid,
        liraId: profile.liraId || `@${normalizedLiraId}`,
        displayName: profile.displayName || '',
        photoUrl: profile.photoUrl || null
      }
    });

  } catch (error) {
    console.error('[ACCOUNT_SEARCH_ERROR]', {
      code: error.code || 'ACCOUNT_SEARCH_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo completar la búsqueda de cuentas.'
    });
  }
});

// Buscar varias cuentas por prefijo de nombre visible
// o identificador LIRA.
router.get('/accounts/search-many', async (req, res) => {
  const query = normalizeSearchText(req.query.q);

  const requestedLimit = Number.parseInt(
    String(req.query.limit || '20'),
    10
  );

  const limit = Number.isFinite(requestedLimit)
    ? Math.min(Math.max(requestedLimit, 1), 20)
    : 20;

  if (query.length < 2 || query.length > 40) {
    return res.status(400).json({
      success: false,
      error: 'La búsqueda debe tener entre 2 y 40 caracteres.'
    });
  }

  try {
    const db = getDatabase();

    const accountsByUid = new Map();

    // Buscar coincidencias por nombre visible.
    const displayNameQuery = db
      .collection('users')
      .orderBy('normalizedDisplayName')
      .startAt(query)
      .endAt(`${query}\uf8ff`)
      .limit(limit);

    // Buscar coincidencias por identificador.
    // La búsqueda exacta existente permanece intacta.
    const liraIdQuery = db
      .collection('liraIds')
      .orderBy('normalizedLiraId')
      .startAt(query)
      .endAt(`${query}\uf8ff`)
      .limit(limit);

    const [
      displayNameSnapshot,
      liraIdSnapshot
    ] = await Promise.all([
      displayNameQuery.get(),
      liraIdQuery.get()
    ]);

    // Incorporar primero los resultados por nombre visible.
    for (const document of displayNameSnapshot.docs) {
      const profile = document.data() || {};
      const uid = profile.uid || document.id;

      if (
        typeof uid !== 'string' ||
        !uid ||
        uid === req.user.uid
      ) {
        continue;
      }

      const normalizedLiraId = normalizeLiraId(
        profile.liraId ||
        profile.normalizedLiraId ||
        ''
      );

      if (!normalizedLiraId) {
        continue;
      }

      accountsByUid.set(uid, {
        uid,
        liraId: `@${normalizedLiraId}`,
        displayName: profile.displayName || '',
        photoUrl: profile.photoUrl || null
      });
    }

    // Incorporar los resultados por identificador.
    // Si una cuenta ya apareció por nombre, no se duplica.
    const missingProfiles = [];

    for (const document of liraIdSnapshot.docs) {
      const identifier = document.data() || {};
      const uid = identifier.uid;

      if (
        typeof uid !== 'string' ||
        !uid ||
        uid === req.user.uid ||
        accountsByUid.has(uid)
      ) {
        continue;
      }

      missingProfiles.push({
        uid,
        normalizedLiraId: normalizeLiraId(
          identifier.normalizedLiraId ||
          document.id
        )
      });
    }

    // Recuperar los perfiles correspondientes a los
    // identificadores encontrados.
    const profileSnapshots = await Promise.all(
      missingProfiles.map(item =>
        db.collection('users').doc(item.uid).get()
      )
    );

    for (let index = 0; index < profileSnapshots.length; index += 1) {
      const profileSnapshot = profileSnapshots[index];
      const identifier = missingProfiles[index];

      if (!profileSnapshot.exists) {
        continue;
      }

      const profile = profileSnapshot.data() || {};

      const normalizedLiraId = normalizeLiraId(
        profile.liraId ||
        profile.normalizedLiraId ||
        identifier.normalizedLiraId ||
        ''
      );

      if (!normalizedLiraId) {
        continue;
      }

      accountsByUid.set(identifier.uid, {
        uid: identifier.uid,
        liraId: `@${normalizedLiraId}`,
        displayName: profile.displayName || '',
        photoUrl: profile.photoUrl || null
      });
    }

    const accounts = Array.from(accountsByUid.values())
      .slice(0, limit);

    return res.json({
      success: true,
      result: {
        query,
        accounts
      }
    });

  } catch (error) {
    console.error('[ACCOUNT_SEARCH_MANY_ERROR]', {
      code: error.code || 'ACCOUNT_SEARCH_MANY_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo completar la búsqueda de cuentas.'
    });
  }
});

// Consultar el perfil público de otra cuenta LIRA.
router.get('/accounts/public/:liraId', async (req, res) => {
  const normalizedLiraId = normalizeLiraId(req.params.liraId);

  if (!normalizedLiraId) {
    return res.status(400).json({
      success: false,
      error: 'El identificador LIRA no es válido.'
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
        error: 'No se encontró este perfil.'
      });
    }

    const identifier = identifierSnapshot.data();

    if (!identifier || !identifier.uid) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    const profileSnapshot = await db
      .collection('users')
      .doc(identifier.uid)
      .get();

    if (!profileSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    const profile = profileSnapshot.data() || {};

    const publicLiraId = normalizeLiraId(
      profile.liraId ||
      profile.normalizedLiraId ||
      normalizedLiraId
    );

    if (!publicLiraId) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    return res.json({
      success: true,
      result: {
        liraId: `@${publicLiraId}`,
        displayName: profile.displayName || '',
        photoUrl: profile.photoUrl || null,
        coverUrl: profile.coverUrl || null,
        coverType: profile.coverType || null,
        bio: typeof profile.bio === 'string'
          ? profile.bio
          : '',
        externalLink: typeof profile.externalLink === 'string'
          ? profile.externalLink
          : '',
        pronouns: typeof profile.pronouns === 'string'
          ? profile.pronouns
          : ''
      }
    });

  } catch (error) {
    console.error('[PUBLIC_PROFILE_ERROR]', {
      code: error.code || 'PUBLIC_PROFILE_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudo consultar el perfil público.'
    });
  }
});
// Recomendar cuentas públicas según conexiones en común.
// Las cuentas privadas, ya seguidas y con solicitud pendiente
// quedan excluidas de los resultados.
router.get('/accounts/recommendations', async (req, res) => {
  const requestedLimit = Number.parseInt(
    String(req.query.limit || '12'),
    10
  );

  const limit = Number.isFinite(requestedLimit)
    ? Math.min(Math.max(requestedLimit, 1), 20)
    : 12;

  try {
    const db = getDatabase();

    const currentUserRef = db
      .collection('users')
      .doc(req.user.uid);

    const currentUserSnapshot = await currentUserRef.get();

    if (!currentUserSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró tu perfil de LIRA.'
      });
    }

    const followedSnapshot = await currentUserRef
      .collection('following')
      .limit(30)
      .get();

    const followedUids = followedSnapshot.docs
      .map(document => document.id)
      .filter(uid => uid && uid !== req.user.uid);

    const followedSet = new Set(followedUids);
    const candidateScores = new Map();

    if (followedUids.length > 0) {
      const seedProfiles = await db.getAll(
        ...followedUids.map(uid =>
          db.collection('users').doc(uid)
        )
      );

      const publicSeedUids = seedProfiles
        .filter(snapshot =>
          snapshot.exists &&
          snapshot.data()?.isPrivate !== true
        )
        .map(snapshot => snapshot.id);

      const seedFollowingSnapshots = await Promise.all(
        publicSeedUids.map(uid =>
          db.collection('users')
            .doc(uid)
            .collection('following')
            .limit(20)
            .get()
        )
      );

      for (const snapshot of seedFollowingSnapshots) {
        for (const document of snapshot.docs) {
          const candidateUid = document.id;

          if (
            !candidateUid ||
            candidateUid === req.user.uid ||
            followedSet.has(candidateUid)
          ) {
            continue;
          }

          candidateScores.set(
            candidateUid,
            (candidateScores.get(candidateUid) || 0) + 1
          );
        }
      }
    }

    // Completar con perfiles públicos recientes cuando
    // todavía no haya suficientes conexiones sugeridas.
    if (candidateScores.size < limit * 2) {
      const recentSnapshot = await db
        .collection('users')
        .orderBy('updatedAt', 'desc')
        .limit(Math.min(100, limit * 6))
        .get();

      for (const document of recentSnapshot.docs) {
        const uid = document.id;

        if (
          uid === req.user.uid ||
          followedSet.has(uid) ||
          candidateScores.has(uid)
        ) {
          continue;
        }

        candidateScores.set(uid, 0);
      }
    }

    const candidateUids = Array.from(candidateScores.keys())
      .sort((first, second) =>
        (candidateScores.get(second) || 0) -
        (candidateScores.get(first) || 0)
      )
      .slice(0, Math.min(100, limit * 5));

    if (candidateUids.length === 0) {
      return res.json({
        success: true,
        result: {
          accounts: []
        }
      });
    }

    const profileRefs = candidateUids.map(uid =>
      db.collection('users').doc(uid)
    );

    const requestRefs = candidateUids.map(uid =>
      db.collection('users')
        .doc(uid)
        .collection('followRequests')
        .doc(req.user.uid)
    );

    const candidateSnapshots = await db.getAll(
      ...profileRefs,
      ...requestRefs
    );

    const accounts = [];

    for (let index = 0; index < candidateUids.length; index += 1) {
      const profileSnapshot = candidateSnapshots[index];
      const requestSnapshot = candidateSnapshots[
        candidateUids.length + index
      ];

      if (
        !profileSnapshot.exists ||
        requestSnapshot.exists
      ) {
        continue;
      }

      const profile = profileSnapshot.data() || {};

      if (profile.isPrivate === true) {
        continue;
      }

      const normalizedLiraId = normalizeLiraId(
        profile.liraId ||
        profile.normalizedLiraId ||
        ''
      );

      if (!normalizedLiraId) {
        continue;
      }

      accounts.push({
        uid: candidateUids[index],
        liraId: `@${normalizedLiraId}`,
        displayName: typeof profile.displayName === 'string'
          ? profile.displayName
          : '',
        photoUrl: typeof profile.photoUrl === 'string'
          ? profile.photoUrl
          : null
      });

      if (accounts.length >= limit) {
        break;
      }
    }

    return res.json({
      success: true,
      result: {
        accounts
      }
    });

  } catch (error) {
    console.error('[ACCOUNT_RECOMMENDATIONS_ERROR]', {
      code: error.code || 'ACCOUNT_RECOMMENDATIONS_ERROR',
      message: error.message
    });

    return res.status(500).json({
      success: false,
      error: 'No se pudieron cargar las recomendaciones de personas.'
    });
  }
});

module.exports = router;
