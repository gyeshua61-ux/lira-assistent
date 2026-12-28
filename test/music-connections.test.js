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

  assert.equal(
    storedContent.includes('Usuario de prueba'),
    false
  );
});

test('mantiene aisladas las conexiones de usuarios diferentes', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection({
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

  assert.equal(accountA.accountName, 'Cuenta A');
  assert.equal(accountB.accountName, 'Cuenta B');

  assert.equal(
    accountA.accessToken,
    SPOTIFY_TOKEN
  );

  assert.equal(
    accountB.accessToken,
    'token-user-b'
  );
});

test('mantiene Spotify y SoundCloud separados', () => {
  connections.saveMusicConnection(
    USER_A,
    'spotify',
    createConnection({
      accountName: 'Spotify'
    })
  );

  connections.saveMusicConnection(
    USER_A,
    'soundcloud',
    createConnection({
      accessToken: SOUNDCLOUD_TOKEN,
      accountName: 'SoundCloud'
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

  assert.equal(spotify.accountName, 'Spotify');
  assert.equal(soundcloud.accountName, 'SoundCloud');

  assert.equal(
    spotify.accessToken,
    SPOTIFY_TOKEN
  );

  assert.equal(
    soundcloud.accessToken,
    SOUNDCLOUD_TOKEN
  );
});

test('rechaza usuarios inválidos', () => {
  assert.throws(
    () => connections.getMusicConnection(
      '',
      'spotify'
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
    () => connections.getMusicConnection(
      USER_A,
      'youtube'
    ),
    /no está admitido/
  );

  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'apple',
      createConnection()
    ),
    /no está admitido/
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
      createConnection({
        accessToken: 12345
      })
    ),
    /accessToken/
  );

  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'spotify',
      createConnection({
        accessToken: 'x'.repeat(17000)
      })
    ),
    /accessToken/
  );
});

test('rechaza fechas de expiración inválidas', () => {
  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'spotify',
      createConnection({
        expiresAt: -1
      })
    ),
    /expiración/
  );

  assert.throws(
    () => connections.saveMusicConnection(
      USER_A,
      'spotify',
      createConnection({
        expiresAt: Number.MAX_SAFE_INTEGER + 1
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

  envelope.data = Buffer.from(
    'contenido-modificado'
  ).toString('base64');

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
test('rechaza una conexión cifrada con una clave incorrecta', () => {
  const userId = 'music-test-user-wrong-key';

  connections.saveMusicConnection(
    userId,
    'spotify',
    createConnection()
  );

  const originalKey =
    process.env.LIRA_MUSIC_CONNECTIONS_KEY;

  try {
    process.env.LIRA_MUSIC_CONNECTIONS_KEY =
      crypto.randomBytes(32).toString('base64');

    assert.throws(
      () => connections.getMusicConnection(
        userId,
        'spotify'
      ),
      /No se pudo recuperar/
    );
  } finally {
    process.env.LIRA_MUSIC_CONNECTIONS_KEY =
      originalKey;
  }
});

test('devuelve estados públicos sin exponer tokens', () => {
  const userId = 'music-test-user-public-status';

  connections.saveMusicConnection(
    userId,
    'spotify',
    createConnection({
      accountName: 'Cuenta pública de prueba'
    })
  );

  const status = connections.getMusicConnectionStatus(
    userId,
    'spotify'
  );

  assert.equal(status.connected, true);
  assert.equal(status.provider, 'spotify');
  assert.equal(
    status.accountName,
    'Cuenta pública de prueba'
  );

  assert.equal(
    Object.prototype.hasOwnProperty.call(
      status,
      'accessToken'
    ),
    false
  );

  assert.equal(
    Object.prototype.hasOwnProperty.call(
      status,
      'refreshToken'
    ),
    false
  );

  assert.deepEqual(
    status.scopes,
    [
      'user-read-private',
      'playlist-read-private'
    ]
  );
});

test('lista los estados de los proveedores admitidos', () => {
  const userId = 'music-test-user-provider-list';

  connections.saveMusicConnection(
    userId,
    'spotify',
    createConnection({
      accountName: 'Spotify de prueba'
    })
  );

  const statuses =
    connections.listMusicConnectionStatuses(userId);

  assert.equal(statuses.length, 2);

  const spotify = statuses.find(
    item => item.provider === 'spotify'
  );

  const soundcloud = statuses.find(
    item => item.provider === 'soundcloud'
  );

  assert.ok(spotify);
  assert.ok(soundcloud);

  assert.equal(spotify.connected, true);
  assert.equal(soundcloud.connected, false);

  assert.equal(
    Object.prototype.hasOwnProperty.call(
      spotify,
      'accessToken'
    ),
    false
  );
});

test('elimina una conexión y confirma la desconexión', () => {
  const userId = 'music-test-user-delete';

  connections.saveMusicConnection(
    userId,
    'spotify',
    createConnection()
  );

  const result = connections.deleteMusicConnection(
    userId,
    'spotify'
  );

  assert.equal(result.disconnected, true);
  assert.equal(result.provider, 'spotify');

  const recovered = connections.getMusicConnection(
    userId,
    'spotify'
  );

  assert.equal(recovered, null);

  const status = connections.getMusicConnectionStatus(
    userId,
    'spotify'
  );

  assert.equal(status.connected, false);
});

test('permite desconectar una cuenta que ya no existe', () => {
  const result = connections.deleteMusicConnection(
    'music-test-user-already-deleted',
    'spotify'
  );

  assert.equal(result.disconnected, true);
  assert.equal(result.provider, 'spotify');
});

test('rechaza la lectura de un estado con usuario inválido', () => {
  assert.throws(
    () => connections.getMusicConnectionStatus(
      '',
      'spotify'
    ),
    /usuario autenticado/
  );

  assert.throws(
    () => connections.listMusicConnectionStatuses(
      null
    ),
    /usuario autenticado/
  );
});

test('devuelve estado desconectado cuando no existe conexión', () => {
  const status = connections.getMusicConnectionStatus(
    'music-test-user-disconnected',
    'spotify'
  );

  assert.equal(status.connected, false);
  assert.equal(status.provider, 'spotify');
  assert.equal(status.accountName, null);
  assert.deepEqual(status.scopes, []);
});
