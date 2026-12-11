'use strict';

const express = require('express');
const crypto = require('crypto');
const fs = require('fs');
const path = require('path');

const { Octokit } = require('@octokit/rest');
const { createAppAuth } = require('@octokit/auth-app');

const { requireAuth } = require('./auth');
const { readConfig } = require('./config');

const {
  saveGitHubConnection,
  getGitHubConnection,
  deleteGitHubConnection
} = require('../integrations/github-connections');

const router = express.Router();

const STATE_DIR = path.resolve(
  process.env.LIRA_GITHUB_STATE_DIR ||
  '/data/github-connect-states'
);

const STATE_TTL_SECONDS = 10 * 60;
const LIRA_CALLBACK_URL = 'lira://github/callback?result=success';

function getStateSecret() {
  const secret = process.env.LIRA_GITHUB_STATE_SECRET;

  if (!secret || secret.length < 32) {
    throw new Error('La seguridad de conexión GitHub no está configurada.');
  }

  return secret;
}

function getGitHubConfig() {
  const config = readConfig().github;
  const slug = process.env.GITHUB_APP_SLUG;

  if (!config.appId || !config.privateKey || !slug) {
    throw new Error('La aplicación GitHub de LIRA no está configurada.');
  }

  if (!/^[a-zA-Z0-9-]+$/.test(slug)) {
    throw new Error('El identificador de la aplicación GitHub no es válido.');
  }

  return {
    ...config,
    slug
  };
}

function ensureStateDirectory() {
  fs.mkdirSync(STATE_DIR, {
    recursive: true,
    mode: 0o700
  });

  const stats = fs.lstatSync(STATE_DIR);

  if (stats.isSymbolicLink() || !stats.isDirectory()) {
    throw new Error('El almacenamiento de autorización no es válido.');
  }

  fs.chmodSync(STATE_DIR, 0o700);
}

function signState(payload) {
  const encoded = Buffer
    .from(JSON.stringify(payload))
    .toString('base64url');

  const signature = crypto
    .createHmac('sha256', getStateSecret())
    .update(encoded)
    .digest('base64url');

  return `${encoded}.${signature}`;
}

function verifyState(state) {
  if (
    typeof state !== 'string' ||
    state.length > 2048
  ) {
    throw new Error('La autorización GitHub no es válida.');
  }

  const parts = state.split('.');

  if (parts.length !== 2) {
    throw new Error('La autorización GitHub no es válida.');
  }

  const [encoded, receivedSignature] = parts;

  const expectedSignature = crypto
    .createHmac('sha256', getStateSecret())
    .update(encoded)
    .digest();

  let receivedBuffer;

  try {
    receivedBuffer = Buffer.from(receivedSignature, 'base64url');
  } catch (_) {
    throw new Error('La autorización GitHub no es válida.');
  }

  if (
    receivedBuffer.length !== expectedSignature.length ||
    !crypto.timingSafeEqual(receivedBuffer, expectedSignature)
  ) {
    throw new Error('La firma de autorización no es válida.');
  }

  const payload = JSON.parse(
    Buffer.from(encoded, 'base64url').toString('utf8')
  );

  if (
    !payload.uid ||
    typeof payload.uid !== 'string' ||
    !/^[a-f0-9]{64}$/.test(payload.nonce || '') ||
    !Number.isInteger(payload.exp) ||
    payload.exp < Math.floor(Date.now() / 1000)
  ) {
    throw new Error('La autorización ha caducado o no es válida.');
  }

  return payload;
}

function createPendingState(uid) {
  ensureStateDirectory();

  const nonce = crypto.randomBytes(32).toString('hex');

  const payload = {
    uid,
    nonce,
    exp: Math.floor(Date.now() / 1000) + STATE_TTL_SECONDS
  };

  const stateFile = path.join(STATE_DIR, `${nonce}.pending`);

  fs.writeFileSync(
    stateFile,
    JSON.stringify({
      uidHash: crypto.createHash('sha256').update(uid).digest('hex'),
      exp: payload.exp
    }),
    {
      encoding: 'utf8',
      flag: 'wx',
      mode: 0o600
    }
  );

  return signState(payload);
}

function consumePendingState(payload) {
  ensureStateDirectory();

  const pendingFile = path.join(
    STATE_DIR,
    `${payload.nonce}.pending`
  );

  const claimedFile = path.join(
    STATE_DIR,
    `${payload.nonce}.claimed`
  );

  try {
    fs.renameSync(pendingFile, claimedFile);

    const record = JSON.parse(
      fs.readFileSync(claimedFile, 'utf8')
    );

    const expectedUidHash = crypto
      .createHash('sha256')
      .update(payload.uid)
      .digest('hex');

    if (
      record.uidHash !== expectedUidHash ||
      record.exp !== payload.exp ||
      record.exp < Math.floor(Date.now() / 1000)
    ) {
      throw new Error('La autorización no coincide.');
    }

    return true;
  } catch (_) {
    throw new Error(
      'La autorización ya fue utilizada o ha caducado.'
    );
  } finally {
    try {
      if (fs.existsSync(claimedFile)) {
        fs.unlinkSync(claimedFile);
      }
    } catch (_) {
      // No se expone información interna.
    }
  }
}

function createAppClient() {
  const config = getGitHubConfig();

  return new Octokit({
    authStrategy: createAppAuth,
    auth: {
      appId: config.appId,
      privateKey: config.privateKey
    }
  });
}

// Iniciar conexión individual de GitHub.
router.post('/github/connect/start', requireAuth, (req, res) => {
  try {
    const config = getGitHubConfig();
    const state = createPendingState(req.user.uid);

    const installUrl =
      `https://github.com/apps/${config.slug}/installations/new` +
      `?state=${encodeURIComponent(state)}`;

    return res.json({
      success: true,
      installUrl
    });
  } catch (error) {
    console.error('No se pudo iniciar la conexión GitHub.');

    return res.status(503).json({
      error: 'No se pudo iniciar la conexión con GitHub.'
    });
  }
});

// Consultar el estado de GitHub del usuario autenticado.
router.get('/github/status', requireAuth, (req, res) => {
  try {
    const connection = getGitHubConnection(req.user.uid);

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
      account: connection.accountLogin,
      connectedAt: connection.connectedAt
    });
  } catch (error) {
    console.error('No se pudo consultar el estado de GitHub.');

    return res.status(500).json({
      error: 'No se pudo consultar la conexión GitHub.'
    });
  }
});

// Desconectar únicamente la cuenta GitHub del usuario autenticado.
router.post('/github/disconnect', requireAuth, (req, res) => {
  try {
    deleteGitHubConnection(req.user.uid);

    return res.json({
      success: true,
      connected: false,
      message: 'La cuenta GitHub se desconectó correctamente.'
    });
  } catch (error) {
    console.error('No se pudo desconectar GitHub.');

    return res.status(500).json({
      error: 'No se pudo desconectar la cuenta GitHub.'
    });
  }
});

// Callback de autorización de GitHub.
router.get('/github/connect/callback', async (req, res) => {
  try {
    const installationId = String(
      req.query.installation_id || ''
    );

    const setupAction = String(
      req.query.setup_action || ''
    );

    if (
      !/^\d{1,20}$/.test(installationId) ||
      !['install', 'update'].includes(setupAction)
    ) {
      return res.status(400).json({
        error: 'La instalación de GitHub no es válida.'
      });
    }

    const payload = verifyState(req.query.state);

    consumePendingState(payload);

    const octokit = createAppClient();

    const { data: installation } =
      await octokit.apps.getInstallation({
        installation_id: Number(installationId)
      });

    if (
      !installation ||
      String(installation.id) !== installationId ||
      !installation.account ||
      !Number.isSafeInteger(installation.account.id) ||
      installation.account.id <= 0 ||
      typeof installation.account.login !== 'string'
    ) {
      return res.status(403).json({
        error: 'No se pudo verificar la cuenta de GitHub.'
      });
    }

    await saveGitHubConnection(payload.uid, {
      installationId,
      accountId: installation.account.id,
      accountLogin: installation.account.login,
      connectedAt: new Date().toISOString()
    });

    // La conexión ya fue verificada y guardada.
    // Ahora se devuelve al usuario a la aplicación LIRA.
    return res.redirect(303, LIRA_CALLBACK_URL);

  } catch (error) {
    console.error('No se pudo completar la conexión GitHub.');

    return res.status(400).json({
      error: 'No se pudo verificar o guardar la conexión GitHub.'
    });
  }
});

module.exports = router;
