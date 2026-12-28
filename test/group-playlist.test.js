
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const http = require('node:http');
const express = require('express');

const authModule = require('../api/auth');
const playlistStore = require('../memory/group-playlist');

// La prueba utiliza autenticación simulada y no accede
// a Firebase ni modifica datos reales.
const originalRequireAuth = authModule.requireAuth;

authModule.requireAuth = (req, res, next) => {
  req.user = { uid: 'playlist-test-user' };
  next();
};

const playlistRoute = require('../api/group-playlist-route');

authModule.requireAuth = originalRequireAuth;

const originalMethods = {};

const STORE_METHODS = [
  'listTracks',
  'getPlaybackState',
  'getListeningPreference',
  'updatePlayback',
  'setListeningPreference',
  'setControllerAuthorization',
  'setUploaderAuthorization',
  'deleteTrack'
];

for (const name of STORE_METHODS) {
  originalMethods[name] = playlistStore[name];
}

const app = express();
app.use(express.json());
app.use('/api', playlistRoute);

let server;
let baseUrl;

function restoreStore() {
  for (const name of STORE_METHODS) {
    playlistStore[name] = originalMethods[name];
  }
}

function mockStore(overrides = {}) {
  restoreStore();

  for (const [name, implementation] of Object.entries(overrides)) {
    assert.ok(
      STORE_METHODS.includes(name),
      `Método de prueba desconocido: ${name}`
    );

    playlistStore[name] = implementation;
  }
}

async function request(path, options = {}) {
  const response = await fetch(`${baseUrl}${path}`, {
    ...options,
    headers: {
      'content-type': 'application/json',
      ...(options.headers || {})
    }
  });

  let body;

  try {
    body = await response.json();
  } catch {
    body = null;
  }

  return {
    status: response.status,
    body
  };
}

function jsonBody(value) {
  return JSON.stringify(value);
}

test.before(async () => {
  server = http.createServer(app);

  await new Promise((resolve, reject) => {
    server.once('error', reject);
    server.listen(0, '127.0.0.1', resolve);
  });

  const address = server.address();
  baseUrl = `http://127.0.0.1:${address.port}`;
});

test.after(async () => {
  restoreStore();

  if (server) {
    await new Promise((resolve, reject) => {
      server.close(error => {
        if (error) reject(error);
        else resolve();
      });
    });
  }
});

test.afterEach(() => {
  restoreStore();
});

const GROUP_ID = '12345678-1234-4234-8234-123456789012';
const TRACK_ID = 'aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa';

test('la biblioteca devuelve tracks en el nivel principal', async () => {
  mockStore({
    listTracks: async () => [{
      id: TRACK_ID,
      title: 'Canción de prueba',
      artist: 'Artista',
      album: 'Álbum',
      duration: 185,
      format: 'mp3',
      bytes: 4000000,
      secureUrl: 'https://example.com/audio.mp3'
    }],
    getPlaybackState: async () => ({
      status: 'playing',
      currentTrackId: TRACK_ID,
      positionMs: 12000
    }),
    getListeningPreference: async () => 'IN_GROUP'
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/library`
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.groupId, GROUP_ID);
  assert.equal(Array.isArray(result.body.tracks), true);
  assert.equal(result.body.tracks.length, 1);
  assert.equal(result.body.tracks[0].name, 'Canción de prueba');
  assert.equal(result.body.tracks[0].source, 'library');
  assert.equal(result.body.tracks[0].url, 'https://example.com/audio.mp3');
  assert.equal(result.body.preference, 'IN_GROUP');
  assert.equal(result.body.success, undefined);
});

test('la biblioteca rechaza límites inválidos', async () => {
  let called = false;

  mockStore({
    listTracks: async () => {
      called = true;
      return [];
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/library?limit=999`
  );

  assert.equal(result.status, 400);
  assert.equal(result.body.success, false);
  assert.equal(called, false);
});

test('el estado de reproducción conserva el envelope de respuesta', async () => {
  mockStore({
    getPlaybackState: async () => ({
      status: 'paused',
      currentTrackId: TRACK_ID,
      positionMs: 30000,
      queue: []
    })
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/playback`
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.success, true);
  assert.equal(result.body.result.status, 'paused');
  assert.equal(result.body.result.positionMs, 30000);
});

test('el control acepta una orden admitida y reenvía su payload', async () => {
  let received;

  mockStore({
    updatePlayback: async (...args) => {
      received = args;
      return { status: 'playing' };
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/control`,
    {
      method: 'POST',
      body: jsonBody({
        action: 'play',
        trackId: TRACK_ID
      })
    }
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.success, true);
  assert.equal(received[0], 'playlist-test-user');
  assert.equal(received[1], GROUP_ID);
  assert.equal(received[2], 'play');
  assert.equal(received[3].trackId, TRACK_ID);
});

for (const action of ['previous', 'clear_queue']) {
  test(`el control acepta la orden ${action} y la reenvía al almacén`, async () => {
    let received;

    mockStore({
      updatePlayback: async (...args) => {
        received = args;
        return { status: 'playing', queue: [] };
      }
    });

    const result = await request(
      `/api/groups/${GROUP_ID}/playlist/control`,
      {
        method: 'POST',
        body: jsonBody({ action })
      }
    );

    assert.equal(result.status, 200);
    assert.equal(result.body.success, true);
    assert.equal(received[0], 'playlist-test-user');
    assert.equal(received[1], GROUP_ID);
    assert.equal(received[2], action);
    assert.deepEqual(received[3], {});
  });
}

test('el control rechaza órdenes desconocidas', async () => {
  let called = false;

  mockStore({
    updatePlayback: async () => {
      called = true;
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/control`,
    {
      method: 'POST',
      body: jsonBody({ action: 'delete_everything' })
    }
  );

  assert.equal(result.status, 400);
  assert.equal(result.body.success, false);
  assert.equal(called, false);
});

test('las preferencias individuales aceptan GENERAL', async () => {
  let received;

  mockStore({
    setListeningPreference: async (...args) => {
      received = args;
      return 'GENERAL';
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/preference`,
    {
      method: 'PUT',
      body: jsonBody({ preference: 'GENERAL' })
    }
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.success, true);
  assert.equal(result.body.result, 'GENERAL');
  assert.deepEqual(received, [
    'playlist-test-user',
    GROUP_ID,
    'GENERAL'
  ]);
});

test('las preferencias individuales aceptan MUTED', async () => {
  mockStore({
    setListeningPreference: async () => 'MUTED'
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/preference`,
    {
      method: 'PUT',
      body: jsonBody({ preference: 'MUTED' })
    }
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.result, 'MUTED');
});

test('las preferencias rechazan cuerpos incompletos', async () => {
  let called = false;

  mockStore({
    setListeningPreference: async () => {
      called = true;
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/preference`,
    {
      method: 'PUT',
      body: jsonBody({})
    }
  );

  assert.equal(result.status, 400);
  assert.equal(called, false);
});

test('la autorización de controlador reenvía el permiso', async () => {
  let received;

  mockStore({
    setControllerAuthorization: async (...args) => {
      received = args;
      return { enabled: true };
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/permissions/controller/member-1`,
    {
      method: 'PATCH',
      body: jsonBody({ enabled: true })
    }
  );

  assert.equal(result.status, 200);
  assert.deepEqual(received, [
    'playlist-test-user',
    GROUP_ID,
    'member-1',
    true
  ]);
});

test('la autorización de subida rechaza enabled no booleano', async () => {
  let called = false;

  mockStore({
    setUploaderAuthorization: async () => {
      called = true;
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/permissions/uploader/member-1`,
    {
      method: 'PATCH',
      body: jsonBody({ enabled: 'true' })
    }
  );

  assert.equal(result.status, 400);
  assert.equal(called, false);
});

test('la eliminación reenvía usuario, grupo y canción', async () => {
  let received;

  mockStore({
    deleteTrack: async (...args) => {
      received = args;
      return { deleted: true };
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/tracks/${TRACK_ID}`,
    { method: 'DELETE' }
  );

  assert.equal(result.status, 200);
  assert.deepEqual(received, [
    'playlist-test-user',
    GROUP_ID,
    TRACK_ID
  ]);
});

test('la subida permanece deshabilitada y no acepta URLs del cliente', async () => {
  mockStore({
    getPlaybackState: async () => ({
      status: 'stopped'
    })
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/tracks`,
    {
      method: 'POST',
      body: jsonBody({
        url: 'https://example.com/fake.mp3'
      })
    }
  );

  assert.equal(result.status, 501);
  assert.equal(result.body.success, false);
});

test('los conectores reflejan la disponibilidad real', async () => {
  mockStore({
    getPlaybackState: async () => ({
      status: 'stopped'
    })
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/connectors`
  );

  assert.equal(result.status, 200);
  assert.equal(result.body.success, true);

  const providers = result.body.result.map(
    item => item.provider
  );

  assert.deepEqual(providers, [
    'spotify',
    'youtube',
    'library'
  ]);

  const spotify = result.body.result.find(
    item => item.provider === 'spotify'
  );

  const youtube = result.body.result.find(
    item => item.provider === 'youtube'
  );

  const library = result.body.result.find(
    item => item.provider === 'library'
  );

  assert.equal(spotify.available, false);
  assert.equal(spotify.connected, false);

  assert.equal(youtube.available, false);
  assert.equal(youtube.connected, false);

  assert.equal(library.available, true);
  assert.equal(library.connected, true);
  assert.equal(library.status, 'connected');
});

test('un error del servicio se convierte en respuesta controlada', async () => {
  mockStore({
    getPlaybackState: async () => {
      const error = new Error('Acceso denegado');
      error.statusCode = 403;
      throw error;
    }
  });

  const result = await request(
    `/api/groups/${GROUP_ID}/playlist/playback`
  );

  assert.equal(result.status, 403);
  assert.equal(result.body.success, false);
  assert.equal(result.body.error, 'Acceso denegado');
});
