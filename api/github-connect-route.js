
'use strict';

const express = require('express');
const crypto = require('crypto');
const { Octokit } = require('@octokit/rest');
const { createAppAuth } = require('@octokit/auth-app');

const { requireAuth } = require('./auth');
const { readConfig } = require('./config');

const {
  getGitHubAppConfig,
  createGitHubClientForInstallation
} = require('./github');

const {
  saveGitHubConnection,
  getGitHubConnection,
  deleteGitHubConnection
} = require('../integrations/github-connections');

const router = express.Router();

const APP_KEY = 'repositoryAgent';
const STATE_TTL_MS = 10 * 60 * 1000;
const MAX_USED_STATES = 500;

const usedStates = new Map();

function getStateKey() {
  const encodedKey =
    process.env.LIRA_GITHUB_CONNECTIONS_KEY;

  if (!encodedKey) {
    throw new Error(
      'La clave de seguridad de GitHub no está configurada.'
    );
  }

  const key = Buffer.from(encodedKey, 'base64');

  if (key.length !== 32) {
    throw new Error(
      'La clave de seguridad de GitHub no es válida.'
    );
  }

  return key;
}

function signStatePayload(payload) {
  const encodedPayload = Buffer
    .from(JSON.stringify(payload), 'utf8')
    .toString('base64url');

  const signature = crypto
    .createHmac('sha256', getStateKey())
    .update(encodedPayload)
    .digest('base64url');

  return `${encodedPayload}.${signature}`;
}

function verifyStateToken(token) {
  if (
    typeof token !== 'string' ||
    token.length > 4096
  ) {
    throw new Error('El estado de autorización no es válido.');
  }

  const parts = token.split('.');

  if (parts.length !== 2) {
    throw new Error('El estado de autorización no es válido.');
  }

  const [encodedPayload, receivedSignature] = parts;

  const expectedSignature = crypto
    .createHmac('sha256', getStateKey())
    .update(encodedPayload)
    .digest();

  let actualSignature;

  try {
    actualSignature = Buffer.from(
      receivedSignature,
      'base64url'
    );
  } catch (_) {
    throw new Error('La firma de autorización no es válida.');
  }

  if (
    actualSignature.length !== expectedSignature.length ||
    !crypto.timingSafeEqual(
      actualSignature,
      expectedSignature
    )
  ) {
    throw new Error('La firma de autorización no es válida.');
  }

  let payload;

  try {
    payload = JSON.parse(
      Buffer.from(encodedPayload, 'base64url').toString('utf8')
    );
  } catch (_) {
    throw new Error('El estado de autorización está dañado.');
  }

  if (
    !payload ||
    typeof payload.userId !== 'string' ||
    !payload.userId.trim() ||
    typeof payload.nonce !== 'string' ||
    !payload.nonce ||
    !Number.isSafeInteger(payload.createdAt)
  ) {
    throw new Error('El estado de autorización está incompleto.');
  }

  const age = Date.now() - payload.createdAt;

  if (age < 0 || age > STATE_TTL_MS) {
    throw new Error('La autorización de GitHub ha expirado.');
  }

  return payload;
}

function cleanUsedStates() {
  const now = Date.now();

  for (const [nonce, expiresAt] of usedStates) {
    if (expiresAt <= now) {
      usedStates.delete(nonce);
    }
  }

  while (usedStates.size > MAX_USED_STATES) {
    const oldestNonce = usedStates.keys().next().value;

    if (!oldestNonce) {
      break;
    }

    usedStates.delete(oldestNonce);
  }
}

function consumeState(nonce) {
  cleanUsedStates();

  if (usedStates.has(nonce)) {
    throw new Error(
      'Esta autorización de GitHub ya fue utilizada.'
    );
  }

  usedStates.set(
    nonce,
    Date.now() + STATE_TTL_MS
  );
}

function getRepositoryAgentConfig() {
  const config = readConfig();
  const github = config.github || {};
  const app = github.repositoryAgent || {};

  const appSlug =
    app.appSlug ||
    process.env.LIRA_REPOSITORY_AGENT_APP_SLUG ||
    null;

  if (
    typeof appSlug !== 'string' ||
    !/^[a-zA-Z0-9-]+$/.test(appSlug)
  ) {
    throw new Error(
      'El identificador de LIRA Repository Agent no está configurado.'
    );
  }

  const appConfig = getGitHubAppConfig(APP_KEY);

  if (!appConfig.appId || !appConfig.privateKey) {
    throw new Error(
      'LIRA Repository Agent no está configurada correctamente.'
    );
  }

  return {
    appSlug,
    appId: String(appConfig.appId),
    privateKey: appConfig.privateKey
  };
}

function createInstallationUrl(appSlug, state) {
  const url = new URL(
    `https://github.com/apps/${encodeURIComponent(appSlug)}/installations/new`
  );

  url.searchParams.set('state', state);

  return url.toString();
}

function createAppClient(config) {
  return new Octokit({
    authStrategy: createAppAuth,
    auth: {
      appId: config.appId,
      privateKey: config.privateKey
    }
  });
}

function validateInstallationId(value) {
  const installationId = String(value || '');

  if (!/^\d{1,20}$/.test(installationId)) {
    throw new Error(
      'GitHub no devolvió un identificador de instalación válido.'
    );
  }

  return installationId;
}

function sendError(res, error, fallback) {
  console.error('[GITHUB_CONNECT_ERROR]', {
    message: error.message || fallback
  });

  const statusCode =
    Number.isInteger(error.statusCode) &&
    error.statusCode >= 400 &&
    error.statusCode <= 599
      ? error.statusCode
      : 400;

  return res.status(statusCode).json({
    success: false,
    error: error.message || fallback
  });
}

// Iniciar autorización de Repository Agent.
// Android espera recibir { success: true, installUrl: "..." }.
router.post(
  '/github/connect/start',
  requireAuth,
  async (req, res) => {
    try {
      const userId = req.user && req.user.uid;

      if (!userId) {
        return res.status(401).json({
          success: false,
          error: 'Debes iniciar sesión para conectar GitHub.'
        });
      }

      const config = getRepositoryAgentConfig();

      const payload = {
        userId,
        createdAt: Date.now(),
        nonce: crypto.randomBytes(24).toString('hex')
      };

      const state = signStatePayload(payload);

      const installUrl = createInstallationUrl(
        config.appSlug,
        state
      );

      return res.json({
        success: true,
        installUrl
      });
    } catch (error) {
      return sendError(
        res,
        error,
        'No se pudo iniciar la conexión con GitHub.'
      );
    }
  }
);

// Finalizar autorización.
// GitHub redirige aquí mediante el Setup URL de la GitHub App.
router.get(
  '/github/connect/callback',
  async (req, res) => {
    try {
      const installationId = validateInstallationId(
        req.query.installation_id
      );

      const state = verifyStateToken(req.query.state);

      // Evitar reutilizar el mismo estado en este proceso.
      consumeState(state.nonce);

      const config = getRepositoryAgentConfig();
      const appClient = createAppClient(config);

      const { data: installation } =
        await appClient.apps.getInstallation({
          installation_id: Number(installationId)
        });

      if (
        !installation ||
        String(installation.app_id) !== config.appId
      ) {
        throw new Error(
          'La instalación no pertenece a LIRA Repository Agent.'
        );
      }

      const account = installation.account || {};

      const connection = {
        installationId,
        accountId: account.id || null,
        accountLogin: account.login || null,
        connectedAt: new Date().toISOString()
      };

      // Verificar que la instalación puede generar un cliente.
      createGitHubClientForInstallation(
        installationId,
        APP_KEY
      );

      await saveGitHubConnection(
        state.userId,
        connection,
        APP_KEY
      );

      console.info('[GITHUB_REPOSITORY_AGENT_CONNECTED]', {
        userAuthenticated: true,
        account: connection.accountLogin || null
      });

      return res.status(200).send(
        '<!doctype html>' +
        '<html lang="es">' +
        '<head><meta charset="utf-8">' +
        '<meta name="viewport" content="width=device-width,initial-scale=1">' +
        '<title>LIRA conectada</title></head>' +
        '<body style="font-family:Arial,sans-serif;padding:32px;text-align:center">' +
        '<h2>GitHub conectado con LIRA</h2>' +
        '<p>La autorización de Repository Agent se completó.</p>' +
        '<p>Ya puedes volver a LIRA.</p>' +
        '</body></html>'
      );
    } catch (error) {
      return res.status(400).send(
        '<!doctype html>' +
        '<html lang="es">' +
        '<head><meta charset="utf-8">' +
        '<meta name="viewport" content="width=device-width,initial-scale=1">' +
        '<title>Error de conexión</title></head>' +
        '<body style="font-family:Arial,sans-serif;padding:32px;text-align:center">' +
        '<h2>No se pudo conectar GitHub</h2>' +
        '<p>' +
        String(error.message || 'Error de autorización')
          .replace(/[&<>"']/g, character => ({
            '&': '&amp;',
            '<': '&lt;',
            '>': '&gt;',
            '"': '&quot;',
            "'": '&#39;'
          })[character]) +
        '</p>' +
        '<p>Vuelve a LIRA e inténtalo nuevamente.</p>' +
        '</body></html>'
      );
    }
  }
);

// Consultar el estado de conexión de Repository Agent.
router.get(
  '/github/status',
  requireAuth,
  async (req, res) => {
    try {
      const userId = req.user && req.user.uid;

      if (!userId) {
        return res.status(401).json({
          success: false,
          error: 'Debes iniciar sesión para continuar.'
        });
      }

      const connection = await getGitHubConnection(
        userId,
        APP_KEY
      );

      if (!connection) {
        return res.json({
          success: true,
          connected: false,
          account: null,
          connectedAt: null
        });
      }

      return res.json({
        success: true,
        connected: true,
        account: connection.accountLogin || null,
        connectedAt: connection.connectedAt || null
      });
    } catch (error) {
      return sendError(
        res,
        error,
        'No se pudo consultar la conexión GitHub.'
      );
    }
  }
);

// Desconectar exclusivamente Repository Agent.
// No elimina la conexión GitHub de otros módulos de LIRA.
router.post(
  '/github/disconnect',
  requireAuth,
  async (req, res) => {
    try {
      const userId = req.user && req.user.uid;

      if (!userId) {
        return res.status(401).json({
          success: false,
          error: 'Debes iniciar sesión para continuar.'
        });
      }

      await deleteGitHubConnection(
        userId,
        APP_KEY
      );

      console.info('[GITHUB_REPOSITORY_AGENT_DISCONNECTED]', {
        userAuthenticated: true
      });

      return res.json({
        success: true,
        disconnected: true
      });
    } catch (error) {
      return sendError(
        res,
        error,
        'No se pudo desconectar GitHub.'
      );
    }
  }
);

module.exports = router;
