'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

const originalDirectory =
  process.env.LIRA_MUSIC_CONNECTIONS_DIR;

const originalKey =
  process.env.LIRA_MUSIC_CONNECTIONS_KEY;

const temporaryDirectory = fs.mkdtempSync(
  path.join(os.tmpdir(), 'lira-music-connections-')
);

const encryptionKey = crypto.randomBytes(32);

process.env.LIRA_MUSIC_CONNECTIONS_DIR =
  temporaryDirectory;

process.env.LIRA_MUSIC_CONNECTIONS_KEY =
  encryptionKey.toString('base64');

const connections = require(
  '../integrations/music-connections'
);

const USER_A = 'music-test-user-a';
const USER_B = 'music-test-user-b';

const SPOTIFY_TOKEN = 'spotify-secret-access-token';
const SOUNDCLOUD_TOKEN = 'soundcloud-secret-access-token';

function createConnection(overrides = {}) {
  return {
    accessToken: SPOTIFY_TOKEN,
    refreshToken: 'refresh-secret-token',
    expiresAt: Date.now() + 3600000,
    scope: [
      'user-read-private',
      'playlist-read-private'
    ],
    accountId: 'account-test-123',
    accountName: 'Usuario de prueba',
    tokenType: 'Bearer',
    connectedAt: '2026-12-28T00:00:00.000Z',
    ...overrides
  };
}

function getStoredFile(userId, provider) {
  const userHash = crypto
    .createHash('sha256')
    .update(userId)
    .digest('hex');

  return path.join(
    temporaryDirectory,
    `${userHash}-${provider}.json`
  );
}

test.after(() => {
  fs.rmSync(temporaryDirectory, {
    recursive: true,
    force: true
  });

  if (originalDirectory === undefined) {
    delete process.env.LIRA_MUSIC_CONNECTIONS_DIR;
  } else {
    process.env.LIRA_MUSIC_CONNECTIONS_DIR =
      originalDirectory;
  }

  if (originalKey === undefined) {
    delete process.env.LIRA_MUSIC_CONNECTIONS_KEY;
  } else {
    process.env.LIRA_MUSIC_CONNECTIONS_KEY =
      originalKey;
  }
});

test('guarda y recupera una conexión cifrada', () => {
  const connection = createConnection();

  const saved = connections.saveMusicConnection(
    USER_A,
    'spotify',
    connection
  );

  assert.equal(saved.connected, true);
  assert.equal(saved.provider, 'spotify');
  assert.equal(saved.accountName, 'Usuario de prueba');

  const recovered = connections.getMusicConnection(
    USER_A,
    'spotify'
  );

  assert.equal(
    recovered.accessToken,
    SPOTIFY_TOKEN
  );

  assert.equal(
    recovered.refreshToken,
    'refresh-secret-token'
  );

  assert.equal(
    recovered.accountId,
    'account-test-123'
  );
});

test('no guarda tokens en texto plano', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection()
  );

  const file = getStoredFile(USER_A, 'spotify');
  const storedContent = fs.readFileSync(file, 'utf8');

  assert.equal(
    storedContent.includes(SPOTIFY_TOKEN),
    false
  );

  assert.equal(
    storedContent.includes('refresh-secret-token'),
    false
  );

  const envelope = JSON.parse(storedContent);

  assert.equal(envelope.version, 1);
  assert.ok(envelope.iv);
  assert.ok(envelope.tag);
  assert.ok(envelope.data);
});

test('mantiene aisladas las conexiones de usuarios diferentes', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection({
      accessToken: 'token-user-a',
      accountName: 'Cuenta A'
    })
  );

  connections.saveMusicConnection(
    USER_B,
    'spotify',
    createConnection({
      accessToken: 'token-user-b',
      accountName: 'Cuenta B'
    })
  );

  const accountA = connections.getMusicConnection(
    USER_A,
    'spotify'
  );

  const accountB = connections.getMusicConnection(
    USER_B,
    'spotify'
  );

  assert.equal(accountA.accessToken, 'token-user-a');
  assert.equal(accountB.accessToken, 'token-user-b');

  assert.notEqual(
    getStoredFile(USER_A, 'spotify'),
    getStoredFile(USER_B, 'spotify')
  );
});

test('mantiene Spotify y SoundCloud separados', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection({
      accessToken: 'spotify-account-token'
    })
  );

  connections.saveMusicConnection(
    USER_A,
    'soundcloud',
    createConnection({
      accessToken: SOUNDCLOUD_TOKEN,
      accountName: 'SoundCloud Account'
    })
  );

  const spotify = connections.getMusicConnection(
    USER_A,
    'spotify'
  );

  const soundcloud = connections.getMusicConnection(
    USER_A,
    'soundcloud'
  );

  assert.equal(
    spotify.accessToken,
    'spotify-account-token'
  );

  assert.equal(
    soundcloud.accessToken,
    SOUNDCLOUD_TOKEN
  );

  assert.notEqual(
    spotify.accessToken,
    soundcloud.accessToken
  );
});

test('rechaza usuarios inválidos', () => {
  assert.throws(
    () => connections.saveMusicConnection(
      '',
      'spotify',
      createConnection()
    ),
    /usuario autenticado/
  );

  assert.throws(
    () => connections.getMusicConnection(
      null,
      'spotify'
    ),
    /usuario autenticado/
  );
});

test('rechaza proveedores no admitidos', () => {
  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'youtube',
      createConnection()
    ),
    /proveedor musical/
  );

  assert.throws(
    () => connections.getMusicConnection(
      USER_A,
      'apple'
    ),
    /proveedor musical/
  );
});

test('rechaza conexiones sin token de acceso', () => {
  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'spotify',
      {
        refreshToken: 'refresh-token'
      }
    ),
    /accessToken/
  );
});

test('rechaza tokens con formatos inválidos', () => {
  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'spotify',
      {
        accessToken: 12345
      }
    ),
    /accessToken/
  );

  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'spotify',
      {
        accessToken: 'valid-token',
        refreshToken: 'x'.repeat(17000)
      }
    ),
    /refreshToken/
  );
});

test('rechaza fechas de expiración inválidas', () => {
  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'spotify',
      createConnection({
        expiresAt: -100
      })
    ),
    /expiración/
  );
});

test('detecta modificaciones del registro cifrado', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection()
  );

  const file = getStoredFile(USER_A, 'spotify');
  const envelope = JSON.parse(
    fs.readFileSync(file, 'utf8')
  );

  envelope.data = Buffer.alloc(40, 7).toString('base64');

  fs.writeFileSync(
    file,
    JSON.stringify(envelope)
  );

  assert.throws(
    () => connections.getMusicConnection(
      USER_A,
      'spotify'
    ),
    /No se pudo recuperar/
  );
});

test('detecta una clave de cifrado incorrecta', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection()
  );

  process.env.LIRA_MUSIC_CONNECTIONS_KEY =
    crypto.randomBytes(32).toString('base64');

  try {
    assert.throws(
      () => connections.getMusicConnection(
        USER_A,
        'spotify'
      ),
      /No se pudo recuperar/
    );
  } finally {
    process.env.LIRA_MUSIC_CONNECTIONS_KEY =
      encryptionKey.toString('base64');
  }
});

test('devuelve estado desconectado cuando no existe conexión', () => {
  const status = connections.getMusicConnectionStatus(
    USER_A,
    'spotify'
  );

  assert.equal(status.connected, false);
  assert.equal(status.provider, 'spotify');
  assert.equal(status.accountName, null);
  assert.deepEqual(status.scopes, []);
});

test('devuelve el estado sin exponer tokens', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection()
  );

  const status = connections.getMusicConnectionStatus(
    USER_A,
    'spotify'
  );

  assert.equal(status.connected, true);
  assert.equal(status.accountName, 'Usuario de prueba');
  assert.ok(Array.isArray(status.scopes));

  assert.equal(
    Object.hasOwn(status, 'accessToken'),
    false
  );

  assert.equal(
    Object.hasOwn(status, 'refreshToken'),
    false
  );
});

test('enumera los estados de proveedores admitidos', () => {
  const statuses =
    connections.listMusicConnectionStatuses(USER_A);

  assert.deepEqual(
    statuses.map(item => item.provider).sort(),
    ['soundcloud', 'spotify']
  );
});

test('desconecta un proveedor sin afectar al otro', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection()
  );

  connections.saveMusicConnection(
    USER_A,
    'soundcloud',
    createConnection({
      accessToken: SOUNDCLOUD_TOKEN
    })
  );

  const result = connections.deleteMusicConnection(
    USER_A,
    'spotify'
  );

  assert.equal(result.disconnected, true);

  assert.equal(
    connections.getMusicConnection(USER_A, 'spotify'),
    null
  );

  assert.equal(
    connections.getMusicConnection(
      USER_A,
      'soundcloud'
    ).accessToken,
    SOUNDCLOUD_TOKEN
  );
});

test('permite desconectar un proveedor ya desconectado', () => {
  const result = connections.deleteMusicConnection(
    USER_A,
    'spotify'
  );

  assert.equal(result.disconnected, true);
  assert.equal(result.provider, 'spotify');
});
