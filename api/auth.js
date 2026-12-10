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

let firebaseApp = null;
let firebaseAuth = null;

function getFirebaseApp() {
  if (firebaseApp) {
    return firebaseApp;
  }

  const config = readConfig().security.firebase;

  if (
    !config.projectId ||
    !config.clientEmail ||
    !config.privateKey
  ) {
    const error = new Error(
      'Firebase Admin no está configurado correctamente.'
    );

    error.statusCode = 503;
    throw error;
  }

  firebaseApp = getApps().length
    ? getApps()[0]
    : initializeApp({
        credential: cert({
          projectId: config.projectId,
          clientEmail: config.clientEmail,
          privateKey: config.privateKey
        })
      });

  return firebaseApp;
}

function getFirebaseAuth() {
  if (firebaseAuth) {
    return firebaseAuth;
  }

  firebaseAuth = getAuth(getFirebaseApp());

  return firebaseAuth;
}

async function requireAuth(req, res, next) {
  console.info('[AUTH_REQUEST_RECEIVED]', {
    method: req.method,
    path: req.originalUrl || req.url,
    hasAuthorizationHeader: Boolean(req.headers.authorization)
  });

  const authorization = req.headers.authorization || '';
  const match = authorization.match(/^Bearer\s+(.+)$/i);

  if (!match) {
    console.warn('[AUTH_TOKEN_MISSING]', {
      path: req.originalUrl || req.url
    });

    return res.status(401).json({
      error: 'Debes iniciar sesión para continuar.'
    });
  }

  let stage = 'Inicializando Firebase Admin';

  try {
    const auth = getFirebaseAuth();

    console.info('[AUTH_FIREBASE_READY]');

    stage = 'Verificando token de Firebase';

    const decodedToken = await auth.verifyIdToken(
      match[1],
      true
    );

    console.info('[AUTH_TOKEN_VERIFIED]', {
      hasUid: Boolean(decodedToken.uid)
    });

    if (!decodedToken.uid) {
      console.error('[AUTH_UID_MISSING]');

      return res.status(401).json({
        error: 'La sesión no es válida.'
      });
    }

    req.user = {
      uid: decodedToken.uid,
      email: decodedToken.email || null,
      emailVerified: decodedToken.email_verified === true
    };

    console.info('[AUTH_SUCCESS]', {
      authenticated: true
    });

    return next();

  } catch (error) {
    console.error('[AUTH_FAILED]', {
      etapa: stage,
      codigo: error.code || 'AUTH_ERROR',
      statusCode: error.statusCode || null,
      mensaje: error.message || 'Sin mensaje adicional'
    });

    if (error.statusCode === 503) {
      return res.status(503).json({
        error: 'El servicio de autenticación no está disponible.'
      });
    }

    return res.status(401).json({
      error: 'Tu sesión no es válida o ha expirado.'
    });
  }
}

module.exports = {
  getFirebaseApp,
  getFirebaseAuth,
  requireAuth
};
