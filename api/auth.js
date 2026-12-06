'use strict';

const {
  initializeApp,
  cert,
  getApps
} = require('firebase-admin/app');

const {
  getAuth
} = require('firebase-admin/auth');

const { readConfig } = require('./config');

let firebaseAuth = null;

function getFirebaseAuth() {
  if (firebaseAuth) {
    return firebaseAuth;
  }

  const config = readConfig().security.firebase;

  if (
    !config.projectId ||
    !config.clientEmail ||
    !config.privateKey
  ) {
    const error = new Error(
      'La autenticación de Firebase no está configurada.'
    );

    error.statusCode = 503;
    throw error;
  }

  const app = getApps().length
    ? getApps()[0]
    : initializeApp({
        credential: cert({
          projectId: config.projectId,
          clientEmail: config.clientEmail,
          privateKey: config.privateKey
        })
      });

  firebaseAuth = getAuth(app);

  return firebaseAuth;
}

async function requireAuth(req, res, next) {
  const authorization = req.headers.authorization || '';
  const match = authorization.match(/^Bearer\s+(.+)$/i);

  if (!match) {
    return res.status(401).json({
      error: 'Debes iniciar sesión para continuar.'
    });
  }

  try {
    const decodedToken = await getFirebaseAuth()
      .verifyIdToken(match[1], true);

    if (!decodedToken.uid) {
      return res.status(401).json({
        error: 'La sesión no es válida.'
      });
    }

    req.user = {
      uid: decodedToken.uid,
      email: decodedToken.email || null,
      emailVerified: decodedToken.email_verified === true
    };

    return next();
  } catch (error) {
    if (error.statusCode === 503) {
      return res.status(503).json({
        error: 'El servicio de autenticación no está disponible.'
      });
    }

    console.error(
      'Error verificando autenticación:',
      error.code || 'AUTH_ERROR'
    );

    return res.status(401).json({
      error: 'Tu sesión no es válida o ha expirado.'
    });
  }
}

module.exports = {
  requireAuth
};
