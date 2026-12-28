'use strict';

const express = require('express');
const crypto = require('node:crypto');
const fs = require('node:fs');
const path = require('node:path');

const { requireAuth } = require('./auth');

const {
  saveMusicConnection,
  getMusicConnection,
  deleteMusicConnection,
  listMusicConnectionStatuses
} = require('../integrations/music-connections');

const router = express.Router();

const STATE_DIR = path.resolve(
  process.env.LIRA_MUSIC_STATE_DIR ||
  '/data/music-connect-states'
);

const STATE_TTL_SECONDS = 10 * 60;

const PROVIDERS = {
  spotify: {
    authorizeUrl: 'https://accounts.spotify.com/authorize',
    tokenUrl: 'https://accounts.spotify.com/api/token',
    profileUrl: 'https://api.spotify.com/v1/me',
    redirectEnv: 'SPOTIFY_REDIRECT_URI',
    clientIdEnv: 'SPOTIFY_CLIENT_ID',
    scopes: [
      'user-read-private',
      'user-read-email',
      'playlist-read-private',
      'playlist-read-collaborative',
      'user-library-read',
      'user-read-playback-state',
      'user-modify-playback-state'
    ]
  },

  soundcloud: {
    authorizeUrl: 'https://secure.soundcloud.com/authorize',
    tokenUrl: 'https://secure.soundcloud.com/oauth/token',
    profileUrl: 'https://api.soundcloud.com/me',
    redirectEnv: 'SOUNDCLOUD_REDIRECT_URI',
    clientIdEnv: 'SOUNDCLOUD_CLIENT_ID',
    clientSecretEnv: 'SOUNDCLOUD_CLIENT_SECRET',
    scopes: []
  }
};

function validateProvider(provider) {
  if (
    typeof provider !== 'string' ||
    !Object.hasOwn(PROVIDERS, provider)
  ) {
    throw new Error('Proveedor musical no admitido.');
  }

  return provider;
}

function getStateSecret() {
  const secret = process.env.LIRA_MUSIC_STATE_SECRET;

  if (
    typeof secret !== 'string' ||
    secret.length < 32
  ) {
    throw new Error(
      'La seguridad OAuth musical no está configurada.'
    );
  }

  return secret;
}

function getProviderConfig(provider) {
  const definition = PROVIDERS[validateProvider(provider)];

  const clientId = process.env[definition.clientIdEnv];
  const redirectUri = process.env[definition.redirectEnv];

  if (
    typeof clientId !== 'string' ||
    !clientId.trim() ||
    typeof redirectUri !== 'string' ||
    !redirectUri.trim()
  ) {
    throw new Error(
      'La configuración del proveedor musical está incompleta.'
    );
  }

  let parsedRedirect;

  try {
    parsedRedirect = new URL(redirectUri);
  } catch (_) {
    throw new Error('La dirección de retorno OAuth no es válida.');
  }

  if (parsedRedirect.protocol !== 'https:') {
    throw new Error(
      'La dirección de retorno OAuth debe utilizar HTTPS.'
    );
  }

  const clientSecret = definition.clientSecretEnv
    ? process.env[definition.clientSecretEnv]
    : null;

  if (
    definition.clientSecretEnv &&
    (!clientSecret || typeof clientSecret !== 'string')
  ) {
    throw new Error(
      'Falta la credencial privada del proveedor musical.'
    );
  }

  return {
    ...definition,
    provider,
    clientId: clientId.trim(),
    clientSecret,
    redirectUri: parsedRedirect.toString()
  };
}

function ensureStateDirectory() {
  fs.mkdirSync(STATE_DIR, {
    recursive: true,
    mode: 0o700
  });

  const stats = fs.lstatSync(STATE_DIR);

  if (
    stats.isSymbolicLink() ||
    !stats.isDirectory()
  ) {
    throw new Error(
      'El almacenamiento OAuth musical no es válido.'
    );
  }

  fs.chmodSync(STATE_DIR, 0o700);
}

function createPkcePair() {
  const verifier = crypto
    .randomBytes(64)
    .toString('base64url');

  const challenge = crypto
    .createHash('sha256')
    .update(verifier)
    .digest('base64url');

  return {
    verifier,
    challenge
  };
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
    throw new Error('El estado OAuth no es válido.');
  }

  const parts = state.split('.');

  if (parts.length !== 2) {
    throw new Error('El estado OAuth no es válido.');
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
    !crypto.timingSafeEqual(
      receivedBuffer,
      expectedSignature
    )
  ) {
    throw new Error('La firma OAuth no coincide.');
  }

  let payload;

  try {
    payload = JSON.parse(
      Buffer.from(encoded, 'base64url').toString('utf8')
    );
  } catch (_) {
    throw new Error('El estado OAuth está dañado.');
  }

  if (
    !payload ||
    typeof payload.uid !== 'string' ||
    !payload.uid ||
    !['spotify', 'soundcloud'].includes(payload.provider) ||
    !/^[a-f0-9]{64}$/.test(payload.nonce || '') ||
    !Number.isInteger(payload.exp) ||
    payload.exp < Math.floor(Date.now() / 1000)
  ) {
    throw new Error('El estado OAuth ha caducado.');
  }

  return payload;
}

function createPendingState(uid, provider, verifier) {
  ensureStateDirectory();

  const nonce = crypto.randomBytes(32).toString('hex');

  const payload = {
    uid,
    provider,
    nonce,
    exp: Math.floor(Date.now() / 1000) +
      STATE_TTL_SECONDS
  };

  const uidHash = crypto
    .createHash('sha256')
    .update(uid)
    .digest('hex');

  const stateFile = path.join(
    STATE_DIR,
    `${nonce}.pending`
  );

  fs.writeFileSync(
    stateFile,
    JSON.stringify({
      uidHash,
      provider,
      verifier,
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

    const stats = fs.lstatSync(claimedFile);

    if (
      stats.isSymbolicLink() ||
      !stats.isFile()
    ) {
      throw new Error('Registro OAuth no válido.');
    }

    const record = JSON.parse(
      fs.readFileSync(claimedFile, 'utf8')
    );

    const expectedUidHash = crypto
      .createHash('sha256')
      .update(payload.uid)
      .digest('hex');

    if (
      record.uidHash !== expectedUidHash ||
      record.provider !== payload.provider ||
      record.exp !== payload.exp ||
      record.exp < Math.floor(Date.now() / 1000) ||
      typeof record.verifier !== 'string' ||
      record.verifier.length < 43 ||
      record.verifier.length > 128
    ) {
      throw new Error('El registro OAuth no coincide.');
    }

    return record;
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
      // No se exponen datos internos.
    }
  }
}

function buildAuthorizationUrl(config, state, pkce) {
  const url = new URL(config.authorizeUrl);

  url.searchParams.set('client_id', config.clientId);
  url.searchParams.set('response_type', 'code');
  url.searchParams.set('redirect_uri', config.redirectUri);
  url.searchParams.set('state', state);
  url.searchParams.set('code_challenge', pkce.challenge);
  url.searchParams.set('code_challenge_method', 'S256');

  if (config.scopes.length) {
    url.searchParams.set(
      'scope',
      config.scopes.join(' ')
    );
  }

  return url.toString();
}

async function requestJson(url, options = {}) {
  const response = await fetch(url, {
    ...options,
    signal: AbortSignal.timeout(15000)
  });

  const text = await response.text();

  let data;

  try {
    data = text ? JSON.parse(text) : {};
  } catch (_) {
    throw new Error(
      'El proveedor musical devolvió una respuesta inválida.'
    );
  }

  if (!response.ok) {
    throw new Error(
      'El proveedor musical rechazó la operación OAuth.'
    );
  }

  return data;
}

async function exchangeAuthorizationCode(
  config,
  code,
  verifier
) {
  const body = new URLSearchParams({
    grant_type: 'authorization_code',
    code,
    client_id: config.clientId,
    redirect_uri: config.redirectUri,
    code_verifier: verifier
  });

  const headers = {
    Accept: 'application/json',
    'Content-Type': 'application/x-www-form-urlencoded'
  };

  if (config.clientSecret) {
    body.set('client_secret', config.clientSecret);
  }

  return requestJson(config.tokenUrl, {
    method: 'POST',
    headers,
    body
  });
}

async function fetchProviderProfile(config, accessToken) {
  const authorizationScheme =
    config.provider === 'soundcloud'
      ? 'OAuth'
      : 'Bearer';

  const profile = await requestJson(
    config.profileUrl,
    {
      headers: {
        Authorization:
          `${authorizationScheme} ${accessToken}`,
        Accept: 'application/json'
      }
    }
  );

  if (
    !profile ||
    (
      typeof profile.id !== 'string' &&
      typeof profile.id !== 'number'
    )
  ) {
    throw new Error(
      'No se pudo verificar la cuenta musical.'
    );
  }

  return {
    accountId: String(profile.id),
    accountName:
      config.provider === 'spotify'
        ? profile.display_name || profile.id
        : profile.username || profile.permalink || profile.id
  };
}

function getCallbackUrl(provider, result) {
  const configured =
    process.env.LIRA_MUSIC_CALLBACK_URL ||
    'lira://playlist/music/callback';

  let url;

  try {
    url = new URL(configured);
  } catch (_) {
    throw new Error(
      'La dirección de retorno de LIRA no es válida.'
    );
  }

  if (
    !['https:', 'lira:'].includes(url.protocol)
  ) {
    throw new Error(
      'El protocolo de retorno de LIRA no está permitido.'
    );
  }

  url.searchParams.set('provider', provider);
  url.searchParams.set('result', result);

  return url.toString();
}

function redirectResult(res, provider, result) {
  return res.redirect(
    303,
    getCallbackUrl(provider, result)
  );
}

// Iniciar la autorización de un proveedor musical.
router.post(
  '/music/:provider/connect/start',
  requireAuth,
  (req, res) => {
    try {
      const provider = validateProvider(req.params.provider);
      const config = getProviderConfig(provider);
      const pkce = createPkcePair();

      const state = createPendingState(
        req.user.uid,
        provider,
        pkce.verifier
      );

      const authorizeUrl = buildAuthorizationUrl(
        config,
        state,
        pkce
      );

      return res.json({
        success: true,
        provider,
        authorizeUrl
      });
    } catch (_) {
      console.error(
        'No se pudo iniciar la autorización musical.'
      );

      return res.status(503).json({
        success: false,
        error: 'No se pudo iniciar la conexión musical.'
      });
    }
  }
);

// Callback público: la identidad del usuario se recupera
// exclusivamente del state firmado y de su registro pendiente.
router.get(
  '/music/:provider/connect/callback',
  async (req, res) => {
    let provider = null;

    try {
      provider = validateProvider(req.params.provider);

      const payload = verifyState(req.query.state);

      if (payload.provider !== provider) {
        throw new Error(
          'El proveedor no coincide con la autorización.'
        );
      }

      const pending = consumePendingState(payload);

      if (req.query.error) {
        return redirectResult(
          res,
          provider,
          'denied'
        );
      }

      const code = req.query.code;

      if (
        typeof code !== 'string' ||
        !code ||
        code.length > 4096
      ) {
        throw new Error(
          'El código de autorización no es válido.'
        );
      }

      const config = getProviderConfig(provider);

      const tokens = await exchangeAuthorizationCode(
        config,
        code,
        pending.verifier
      );

      if (
        typeof tokens.access_token !== 'string' ||
        !tokens.access_token ||
        !Number.isSafeInteger(tokens.expires_in) ||
        tokens.expires_in <= 0
      ) {
        throw new Error(
          'El proveedor no entregó tokens válidos.'
        );
      }

      const profile = await fetchProviderProfile(
        config,
        tokens.access_token
      );

      const previousConnection = getMusicConnection(
        payload.uid,
        provider
      );

      const refreshToken =
        typeof tokens.refresh_token === 'string' &&
        tokens.refresh_token
          ? tokens.refresh_token
          : previousConnection?.refreshToken || null;

      saveMusicConnection(
        payload.uid,
        provider,
        {
          accessToken: tokens.access_token,
          refreshToken,
          expiresAt:
            Date.now() + tokens.expires_in * 1000,
          scope: tokens.scope || config.scopes,
          accountId: profile.accountId,
          accountName: profile.accountName,
          tokenType: tokens.token_type || 'Bearer',
          connectedAt: new Date().toISOString()
        }
      );

      return redirectResult(
        res,
        provider,
        'success'
      );

    } catch (_) {
      console.error(
        'No se pudo completar la autorización musical.'
      );

      if (
        provider &&
        Object.hasOwn(PROVIDERS, provider)
      ) {
        try {
          return redirectResult(
            res,
            provider,
            'error'
          );
        } catch (_) {
          // Se utiliza la respuesta HTTP de error.
        }
      }

      return res.status(400).json({
        success: false,
        error: 'No se pudo completar la conexión musical.'
      });
    }
  }
);

// Consultar las conexiones del usuario autenticado.
router.get(
  '/music/connections',
  requireAuth,
  (req, res) => {
    try {
      return res.json({
        success: true,
        connections: listMusicConnectionStatuses(
          req.user.uid
        )
      });
    } catch (_) {
      console.error(
        'No se pudieron consultar las conexiones musicales.'
      );

      return res.status(500).json({
        success: false,
        error: 'No se pudieron consultar las conexiones.'
      });
    }
  }
);

// Desconectar únicamente el proveedor solicitado.
//
// SoundCloud exige revocar primero el acceso remoto.
// Si la revocación falla, se conserva el token cifrado
// para evitar dejar una conexión aparentemente desconectada.
router.post(
  '/music/:provider/disconnect',
  requireAuth,
  async (req, res) => {
    let provider;

    try {
      provider = validateProvider(req.params.provider);
    } catch (_) {
      return res.status(400).json({
        success: false,
        error: 'Proveedor musical no admitido.'
      });
    }

    try {
      const connection = getMusicConnection(
        req.user.uid,
        provider
      );

      if (
        provider === 'soundcloud' &&
        connection &&
        connection.accessToken
      ) {
        const response = await fetch(
          'https://api.soundcloud.com/disconnect',
          {
            method: 'POST',
            headers: {
              Authorization:
                `OAuth ${connection.accessToken}`,
              Accept: 'application/json'
            },
            signal: AbortSignal.timeout(15000)
          }
        );

        // 204: revocación correcta.
        // 401: el token ya no es válido; se puede
        // eliminar de forma segura el registro local.
        if (
          !response.ok &&
          response.status !== 401
        ) {
          console.error(
            'SoundCloud rechazó la revocación OAuth:',
            response.status
          );

          return res.status(502).json({
            success: false,
            error:
              'SoundCloud no pudo revocar el acceso. La conexión se conserva.'
          });
        }
      }

      const result = deleteMusicConnection(
        req.user.uid,
        provider
      );

      return res.json({
        success: true,
        ...result
      });

    } catch (_) {
      console.error(
        'No se pudo completar la desconexión musical.'
      );

      return res.status(502).json({
        success: false,
        error:
          'No se pudo completar la desconexión. Inténtalo nuevamente.'
      });
    }
  }
);

module.exports = router;
