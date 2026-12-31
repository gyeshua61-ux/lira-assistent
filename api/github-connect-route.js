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

const DEFAULT_APP = 'assistant';
const SUPPORTED_APPS = ['assistant', 'repositoryAgent'];

function validateAppKey(value = DEFAULT_APP) {
  if (!SUPPORTED_APPS.includes(value)) {
    throw new Error('La aplicación GitHub seleccionada no es válida.');
  }

  return value;
}

function getStateSecret() {
  const secret = process.env.LIRA_GITHUB_STATE_SECRET;

  if (!secret || secret.length < 32) {
    throw new Error(
      'La seguridad de conexión GitHub no está configurada.'
    );
  }

  return secret;
}

function getGitHubConfig(appKey = DEFAULT_APP) {
  const selectedApp = validateAppKey(appKey);
  const github = readConfig().github;

  let config;

  if (selectedApp === 'assistant') {
    config = {
      appId: github.appId,
      privateKey: github.privateKey,
      slug: process.env.GITHUB_APP_SLUG
    };
  } else {
    const repositoryAgent = github.repositoryAgent || {};

    config = {
      appId:
        repositoryAgent.appId ||
        process.env.LIRA_REPOSITORY_AGENT_APP_ID,

      privateKey:
        repositoryAgent.privateKey ||
        (process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY
          ? process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY.replace(/\\n/g, '\n')
          : null),

      slug:
        repositoryAgent.slug ||
        process.env.LIRA_REPOSITORY_AGENT_APP_SLUG
    };
  }

  if (!config.appId || !config.privateKey || !config.slug) {
    throw new Error(
      'La aplicación GitHub seleccionada no está configurada.'
    );
  }

  if (!/^[a-zA-Z0-9-]+$/.test(String(config.slug))) {
    throw new Error(
      'El identificador de la aplicación GitHub no es válido.'
    );
  }

  return config;
}

function ensureStateDirectory() {
  fs.mkdirSync(STATE_DIR, {
    recursive: true,
    mode: 0o700
  });

  const stats = fs.lstatSync(STATE_DIR);

  if (stats.isSymbolicLink() || !stats.isDirectory()) {
    throw new Error(
      'El almacenamiento de autorización no es válido.'
    );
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

  const receivedBuffer = Buffer.from(
    receivedSignature,
    'base64url'
  );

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
    throw new Error(
      'La autorización ha caducado o no es válida.'
    );
  }

  // Los estados antiguos pertenecen a LIRA Asistente.
  payload.appKey = validateAppKey(
    payload.appKey || DEFAULT_APP
  );

  return payload;
}

function createPendingState(uid, appKey = DEFAULT_APP) {
  ensureStateDirectory();

  const selectedApp = validateAppKey(appKey);
  const nonce = crypto.randomBytes(32).toString('hex');

  const payload = {
    uid,
    appKey: selectedApp,
    nonce,
    exp: Math.floor(Date.now() / 1000) + STATE_TTL_SECONDS
  };

  const stateFile = path.join(
    STATE_DIR,
    `${nonce}.pending`
  );

  fs.writeFileSync(
    stateFile,
    JSON.stringify({
      uidHash: crypto.createHash('sha256')
        .update(uid)
        .digest('hex'),
      appKey: selectedApp,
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
      record.exp < Math.floor(Date.now() / 1000) ||
      (record.appKey || DEFAULT_APP) !== payload.appKey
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
async function createAppClient(appKey = DEFAULT_APP) {
  const config = getGitHubConfig(appKey);

  if (!config.appId || !config.privateKey) {
    throw new Error(
      `GitHub App credentials are not configured for "${appKey}".`
    );
  }

  return new Octokit({
    authStrategy: createAppAuth,
    auth: {
      appId: config.appId,
      privateKey: config.privateKey,
    },
  });
}

router.post('/github/connect/start', requireAuth, async (req, res) => {
  try {
    const uid = req.user && req.user.uid;

    if (!uid) {
      return res.status(401).json({
        ok: false,
        error: 'Authentication required.',
      });
    }

    const appKey = validateAppKey(
      req.body && req.body.appKey
    );

    const config = getGitHubConfig(appKey);

    if (!config.appSlug) {
      return res.status(500).json({
        ok: false,
        error: `GitHub App slug is not configured for "${appKey}".`,
      });
    }

    const state = await createState(uid, appKey);

    const installUrl = new URL(
      `https://github.com/apps/${encodeURIComponent(config.appSlug)}/installations/new`
    );

    installUrl.searchParams.set('state', state);

    return res.json({
      ok: true,
      appKey,
      installUrl: installUrl.toString(),
    });
  } catch (error) {
    console.error('[GITHUB_CONNECT_START_ERROR]', error);

    return res.status(400).json({
      ok: false,
      error: error.message || 'Unable to start GitHub connection.',
    });
  }
});

router.get('/github/status', requireAuth, async (req, res) => {
  try {
    const uid = req.user && req.user.uid;

    if (!uid) {
      return res.status(401).json({
        ok: false,
        error: 'Authentication required.',
      });
    }

    const appKey = validateAppKey(req.query.appKey);

    const connection = await getGitHubConnection(uid, appKey);

    return res.json({
      ok: true,
      appKey,
      connected: Boolean(
        connection && connection.installationId
      ),
      connection: connection
        ? {
            installationId: connection.installationId,
            accountId: connection.accountId || null,
            accountLogin: connection.accountLogin || null,
            connectedAt: connection.connectedAt || null,
          }
        : null,
    });
  } catch (error) {
    console.error('[GITHUB_STATUS_ERROR]', error);

    return res.status(400).json({
      ok: false,
      error: error.message || 'Unable to read GitHub connection.',
    });
  }
});

router.post('/github/disconnect', requireAuth, async (req, res) => {
  try {
    const uid = req.user && req.user.uid;

    if (!uid) {
      return res.status(401).json({
        ok: false,
        error: 'Authentication required.',
      });
    }

    const appKey = validateAppKey(
      (req.body && req.body.appKey) ||
      (req.query && req.query.appKey)
    );

    await deleteGitHubConnection(uid, appKey);

    return res.json({
      ok: true,
      appKey,
      disconnected: true,
    });
  } catch (error) {
    console.error('[GITHUB_DISCONNECT_ERROR]', error);

    return res.status(400).json({
      ok: false,
      error: error.message || 'Unable to disconnect GitHub.',
    });
  }
});

router.get('/github/connect/callback', async (req, res) => {
  try {
    const state = String(req.query.state || '');
    const installationId = String(
      req.query.installation_id || ''
    );

    if (!state || !installationId) {
      return res.status(400).send(
        'Missing GitHub installation parameters.'
      );
    }

    const payload = verifyState(state);
    const pending = await consumePendingState(payload);

    if (!pending) {
      return res.status(400).send(
        'GitHub connection state is invalid or expired.'
      );
    }

    const appKey = validateAppKey(payload.appKey);
    const client = await createAppClient(appKey);

    const installationResponse =
      await client.apps.getInstallation({
        installation_id: Number(installationId),
      });

    const installation = installationResponse.data;

    const connection = {
      installationId: String(installation.id),
      accountId: installation.account
        ? String(installation.account.id)
        : null,
      accountLogin: installation.account
        ? installation.account.login
        : null,
      connectedAt: new Date().toISOString(),
    };

    await saveGitHubConnection(
      payload.uid,
      connection,
      appKey
    );

    return res.redirect(CALLBACK_SUCCESS_URL);
  } catch (error) {
    console.error('[GITHUB_CONNECT_CALLBACK_ERROR]', error);

    return res.status(400).send(
      'Unable to complete GitHub connection.'
    );
  }
});

module.exports = router;
