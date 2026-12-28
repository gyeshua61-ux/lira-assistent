
'use strict';

const test = require('node:test');
const after = test.after;
const assert = require('node:assert/strict');
const express = require('express');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { once } = require('node:events');

const ROOT = fs.mkdtempSync(
  path.join(os.tmpdir(), 'lira-music-route-')
);

const STATE_DIR = path.join(ROOT, 'states');
const CONNECTIONS_DIR = path.join(ROOT, 'connections');

const ENCRYPTION_KEY = crypto.randomBytes(32);

process.env.LIRA_MUSIC_STATE_DIR = STATE_DIR;
process.env.LIRA_MUSIC_CONNECTIONS_DIR = CONNECTIONS_DIR;

process.env.LIRA_MUSIC_STATE_SECRET =
  'test-music-state-secret-with-more-than-32-characters';

process.env.LIRA_MUSIC_CONNECTIONS_KEY =
  ENCRYPTION_KEY.toString('base64');

process.env.LIRA_MUSIC_CALLBACK_URL =
  'lira://playlist/music/callback';

process.env.SPOTIFY_CLIENT_ID = 'spotify-test-client';
process.env.SPOTIFY_REDIRECT_URI =
  'https://lira.example.com/api/music/spotify/connect/callback';

process.env.SOUNDCLOUD_CLIENT_ID = 'soundcloud-test-client';
process.env.SOUNDCLOUD_CLIENT_SECRET =
  'soundcloud-test-secret';

process.env.SOUNDCLOUD_REDIRECT_URI =
  'https://lira.example.com/api/music/soundcloud/connect/callback';

const originalFetch = global.fetch;

const authPath = require.resolve('../api/auth');

require.cache[authPath] = {
  id: authPath,
  filename: authPath,
  loaded: true,
  exports: {
    requireAuth(req, res, next) {
      const uid = req.headers['x-test-uid'];

      if (
        typeof uid !== 'string' ||
        !uid.trim()
      ) {
        return res.status(401).json({
          success: false,
          error: 'No autenticado.'
        });
      }

      req.user = {
        uid: uid.trim()
      };

      return next();
    }
  }
};

const connections = require(
  '../integrations/music-connections'
);

const router = require('../api/music-connect-route');

after(() => {
  global.fetch = originalFetch;

  fs.rmSync(ROOT, {
    recursive: true,
    force: true
  });

  delete require.cache[require.resolve('../api/music-connect-route')];
  delete require.cache[require.resolve('../integrations/music-connections')];
  delete require.cache[authPath];
});

function clearData() {
  fs.rmSync(STATE_DIR, {
    recursive: true,
    force: true
  });

  fs.rmSync(CONNECTIONS_DIR, {
    recursive: true,
    force: true
  });
}

function createConnection(overrides = {}) {
  return {
    accessToken: 'test-access-token',
    refreshToken: 'test-refresh-token',
    expiresAt: Date.now() + 3600000,
    scope: ['library-read'],
    accountId: 'account-test-123',
    accountName: 'Cuenta de prueba',
    tokenType: 'Bearer',
    connectedAt: new Date().toISOString(),
    ...overrides
  };
}

function saveConnection(
  uid,
  provider,
  overrides = {}
) {
  return connections.saveMusicConnection(
    uid,
    provider,
    createConnection(overrides)
  );
}

async function withServer(callback) {
  const app = express();

  app.use(express.json());
  app.use('/api', router);

  const server = app.listen(0, '127.0.0.1');

  await once(server, 'listening');

  const address = server.address();

  const baseUrl =
    `http://127.0.0.1:${address.port}/api`;

  try {
    await callback(baseUrl);
  } finally {
    await new Promise((resolve, reject) => {
      server.close(error => {
        if (error) {
          reject(error);
          return;
        }

        resolve();
      });
    });
  }
}

function request(baseUrl, route, options = {}) {
  return originalFetch(
    `${baseUrl}${route}`,
    options
  );
}

function authenticatedHeaders(uid = 'user-test-123') {
  return {
    'Content-Type': 'application/json',
    'x-test-uid': uid
  };
}

async function startConnection(
  baseUrl,
  provider,
  uid = 'user-test-123'
) {
  return request(
    baseUrl,
    `/music/${provider}/connect/start`,
    {
      method: 'POST',
      headers: authenticatedHeaders(uid)
    }
  );
}

async function disconnectConnection(
  baseUrl,
  provider,
  uid = 'user-test-123'
) {
  return request(
    baseUrl,
    `/music/${provider}/disconnect`,
    {
      method: 'POST',
      headers: authenticatedHeaders(uid)
    }
  );
}

function mockProviderFetch(handler, callback) {
  global.fetch = handler;

  return Promise.resolve()
    .then(callback)
    .finally(() => {
      global.fetch = originalFetch;
    });
}

test(
  'rechaza iniciar OAuth sin autenticación',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const response = await request(
        baseUrl,
        '/music/spotify/connect/start',
        {
          method: 'POST'
        }
      );

      assert.equal(response.status, 401);
    });
  }
);

test(
  'rechaza consultar conexiones sin autenticación',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const response = await request(
        baseUrl,
        '/music/connections'
      );

      assert.equal(response.status, 401);
    });
  }
);

test(
  'rechaza desconectar sin autenticación',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const response = await request(
        baseUrl,
        '/music/spotify/disconnect',
        {
          method: 'POST'
        }
      );

      assert.equal(response.status, 401);
    });
  }
);

test(
  'rechaza proveedores musicales desconocidos',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const response = await startConnection(
        baseUrl,
        'youtube'
      );

      assert.equal(response.status, 503);

      const body = await response.json();

      assert.equal(body.success, false);
    });
  }
);

test(
  'inicia Spotify con OAuth y PKCE S256',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const response = await startConnection(
        baseUrl,
        'spotify'
      );

      assert.equal(response.status, 200);

      const body = await response.json();

      assert.equal(body.success, true);
      assert.equal(body.provider, 'spotify');

      const authorizeUrl = new URL(
        body.authorizeUrl
      );

      assert.equal(
        authorizeUrl.origin,
        'https://accounts.spotify.com'
      );

      assert.equal(
        authorizeUrl.searchParams.get('client_id'),
        'spotify-test-client'
      );

      assert.equal(
        authorizeUrl.searchParams.get('response_type'),
        'code'
      );

      assert.equal(
        authorizeUrl.searchParams.get('code_challenge_method'),
        'S256'
      );

      assert.ok(
        authorizeUrl.searchParams.get('code_challenge')
      );

      assert.ok(
        authorizeUrl.searchParams.get('state')
      );

      assert.equal(
        authorizeUrl.searchParams.get('redirect_uri'),
        process.env.SPOTIFY_REDIRECT_URI
      );
    });
  }
);

test(
  'inicia SoundCloud con OAuth y PKCE S256',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const response = await startConnection(
        baseUrl,
        'soundcloud'
      );

      assert.equal(response.status, 200);

      const body = await response.json();

      const authorizeUrl = new URL(
        body.authorizeUrl
      );

      assert.equal(
        authorizeUrl.origin,
        'https://secure.soundcloud.com'
      );

      assert.equal(
        authorizeUrl.searchParams.get('client_id'),
        'soundcloud-test-client'
      );

      assert.equal(
        authorizeUrl.searchParams.get('code_challenge_method'),
        'S256'
      );

      assert.ok(
        authorizeUrl.searchParams.get('code_challenge')
      );

      assert.ok(
        authorizeUrl.searchParams.get('state')
      );
    });
  }
);

test(
  'completa el callback Spotify y guarda los tokens cifrados',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const startResponse = await startConnection(
        baseUrl,
        'spotify',
        'spotify-user-1'
      );

      assert.equal(startResponse.status, 200);

      const startBody = await startResponse.json();

      const authorizeUrl = new URL(
        startBody.authorizeUrl
      );

      const state =
        authorizeUrl.searchParams.get('state');

      let tokenCalls = 0;
      let profileCalls = 0;

      await mockProviderFetch(
        async (url, options = {}) => {
          const target = String(url);

          if (target.includes('/api/token')) {
            tokenCalls++;

            assert.equal(options.method, 'POST');

            const form = new URLSearchParams(
              options.body
            );

            assert.equal(
              form.get('grant_type'),
              'authorization_code'
            );

            assert.equal(
              form.get('code'),
              'spotify-auth-code'
            );

            assert.ok(form.get('code_verifier'));

            return new Response(
              JSON.stringify({
                access_token: 'spotify-access-token',
                refresh_token: 'spotify-refresh-token',
                expires_in: 3600,
                token_type: 'Bearer',
                scope: 'user-read-private playlist-read-private'
              }),
              {
                status: 200,
                headers: {
                  'Content-Type': 'application/json'
                }
              }
            );
          }

          if (target.includes('/v1/me')) {
            profileCalls++;

            assert.equal(
              options.headers.Authorization,
              'Bearer spotify-access-token'
            );

            return new Response(
              JSON.stringify({
                id: 'spotify-account-77',
                display_name: 'Usuario Spotify'
              }),
              {
                status: 200,
                headers: {
                  'Content-Type': 'application/json'
                }
              }
            );
          }

          throw new Error(
            `Solicitud externa inesperada: ${target}`
          );
        },
        async () => {
          const callbackResponse = await request(
            baseUrl,
            `/music/spotify/connect/callback?state=${encodeURIComponent(state)}&code=spotify-auth-code`,
            {
              redirect: 'manual'
            }
          );

          assert.equal(callbackResponse.status, 303);

          const location =
            callbackResponse.headers.get('location');

          assert.ok(location);

          const callbackUrl = new URL(location);

          assert.equal(
            callbackUrl.searchParams.get('provider'),
            'spotify'
          );

          assert.equal(
            callbackUrl.searchParams.get('result'),
            'success'
          );

          assert.equal(tokenCalls, 1);
          assert.equal(profileCalls, 1);
        }
      );

      const saved = connections.getMusicConnection(
        'spotify-user-1',
        'spotify'
      );

      assert.equal(
        saved.accessToken,
        'spotify-access-token'
      );

      assert.equal(
        saved.refreshToken,
        'spotify-refresh-token'
      );

      assert.equal(
        saved.accountId,
        'spotify-account-77'
      );

      assert.equal(
        saved.accountName,
        'Usuario Spotify'
      );
    });
  }
);

test(
  'rechaza reutilizar un state OAuth ya consumido',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const startResponse = await startConnection(
        baseUrl,
        'spotify'
      );

      const startBody = await startResponse.json();

      const state = new URL(
        startBody.authorizeUrl
      ).searchParams.get('state');

      await mockProviderFetch(
        async url => {
          if (String(url).includes('/api/token')) {
            return new Response(
              JSON.stringify({
                access_token: 'spotify-token',
                refresh_token: 'spotify-refresh',
                expires_in: 3600,
                token_type: 'Bearer',
                scope: 'user-read-private'
              }),
              {
                status: 200,
                headers: {
                  'Content-Type': 'application/json'
                }
              }
            );
          }

          return new Response(
            JSON.stringify({
              id: 'spotify-user',
              display_name: 'Spotify'
            }),
            {
              status: 200,
              headers: {
                'Content-Type': 'application/json'
              }
            }
          );
        },
        async () => {
          const first = await request(
            baseUrl,
            `/music/spotify/connect/callback?state=${encodeURIComponent(state)}&code=first-code`,
            {
              redirect: 'manual'
            }
          );

          assert.equal(first.status, 303);

          const second = await request(
            baseUrl,
            `/music/spotify/connect/callback?state=${encodeURIComponent(state)}&code=second-code`,
            {
              redirect: 'manual'
            }
          );

          assert.equal(second.status, 303);

          const location = new URL(
            second.headers.get('location')
          );

          assert.equal(
            location.searchParams.get('result'),
            'error'
          );
        }
      );
    });
  }
);

test(
  'consulta estados sin exponer tokens',
  async () => {
    clearData();

    saveConnection(
      'status-user',
      'spotify',
      {
        accessToken: 'private-spotify-token',
        refreshToken: 'private-refresh-token',
        accountName: 'Mi Spotify'
      }
    );

    await withServer(async baseUrl => {
      const response = await request(
        baseUrl,
        '/music/connections',
        {
          headers: authenticatedHeaders('status-user')
        }
      );

      assert.equal(response.status, 200);

      const body = await response.json();

      assert.equal(body.success, true);

      const spotify = body.connections.find(
        item => item.provider === 'spotify'
      );

      assert.ok(spotify);
      assert.equal(spotify.connected, true);
      assert.equal(spotify.accountName, 'Mi Spotify');

      assert.equal(
        Object.hasOwn(spotify, 'accessToken'),
        false
      );

      assert.equal(
        Object.hasOwn(spotify, 'refreshToken'),
        false
      );
    });
  }
);

test(
  'Spotify se desconecta localmente sin llamada externa',
  async () => {
    clearData();

    saveConnection(
      'spotify-disconnect-user',
      'spotify',
      {
        accessToken: 'spotify-private-token'
      }
    );

    await withServer(async baseUrl => {
      await mockProviderFetch(
        async () => {
          throw new Error(
            'Spotify no debe recibir una llamada de revocación.'
          );
        },
        async () => {
          const response = await disconnectConnection(
            baseUrl,
            'spotify',
            'spotify-disconnect-user'
          );

          assert.equal(response.status, 200);

          const body = await response.json();

          assert.equal(body.success, true);
          assert.equal(body.disconnected, true);
          assert.equal(body.provider, 'spotify');
        }
      );
    });

    assert.equal(
      connections.getMusicConnection(
        'spotify-disconnect-user',
        'spotify'
      ),
      null
    );
  }
);

test(
  'SoundCloud revoca remotamente antes de borrar los tokens',
  async () => {
    clearData();

    saveConnection(
      'soundcloud-disconnect-user',
      'soundcloud',
      {
        accessToken: 'soundcloud-private-token'
      }
    );

    let revokeCalls = 0;

    await withServer(async baseUrl => {
      await mockProviderFetch(
        async (url, options = {}) => {
          revokeCalls++;

          assert.equal(
            String(url),
            'https://api.soundcloud.com/disconnect'
          );

          assert.equal(options.method, 'POST');

          assert.equal(
            options.headers.Authorization,
            'OAuth soundcloud-private-token'
          );

          assert.equal(
            connections.getMusicConnection(
              'soundcloud-disconnect-user',
              'soundcloud'
            ).accessToken,
            'soundcloud-private-token'
          );

          return new Response(null, {
            status: 204
          });
        },
        async () => {
          const response = await disconnectConnection(
            baseUrl,
            'soundcloud',
            'soundcloud-disconnect-user'
          );

          assert.equal(response.status, 200);

          const body = await response.json();

          assert.equal(body.success, true);
          assert.equal(body.disconnected, true);
          assert.equal(body.provider, 'soundcloud');
        }
      );
    });

    assert.equal(revokeCalls, 1);

    assert.equal(
      connections.getMusicConnection(
        'soundcloud-disconnect-user',
        'soundcloud'
      ),
      null
    );
  }
);

test(
  'SoundCloud conserva los tokens si la revocación falla',
  async () => {
    clearData();

    saveConnection(
      'soundcloud-failure-user',
      'soundcloud',
      {
        accessToken: 'soundcloud-token-preserved'
      }
    );

    await withServer(async baseUrl => {
      await mockProviderFetch(
        async () => new Response(
          JSON.stringify({
            error: 'revocation_failed'
          }),
          {
            status: 500,
            headers: {
              'Content-Type': 'application/json'
            }
          }
        ),
        async () => {
          const response = await disconnectConnection(
            baseUrl,
            'soundcloud',
            'soundcloud-failure-user'
          );

          assert.equal(response.status, 502);

          const body = await response.json();

          assert.equal(body.success, false);
        }
      );
    });

    const preserved = connections.getMusicConnection(
      'soundcloud-failure-user',
      'soundcloud'
    );

    assert.ok(preserved);

    assert.equal(
      preserved.accessToken,
      'soundcloud-token-preserved'
    );
  }
);

test(
  'SoundCloud elimina el registro local si el token ya no es válido',
  async () => {
    clearData();

    saveConnection(
      'soundcloud-expired-user',
      'soundcloud',
      {
        accessToken: 'soundcloud-expired-token'
      }
    );

    await withServer(async baseUrl => {
      await mockProviderFetch(
        async () => new Response(
          JSON.stringify({
            error: 'invalid_token'
          }),
          {
            status: 401,
            headers: {
              'Content-Type': 'application/json'
            }
          }
        ),
        async () => {
          const response = await disconnectConnection(
            baseUrl,
            'soundcloud',
            'soundcloud-expired-user'
          );

          assert.equal(response.status, 200);

          const body = await response.json();

          assert.equal(body.success, true);
          assert.equal(body.disconnected, true);
        }
      );
    });

    assert.equal(
      connections.getMusicConnection(
        'soundcloud-expired-user',
        'soundcloud'
      ),
      null
    );
  }
);

test(
  'desconectar Spotify no afecta la conexión SoundCloud del usuario',
  async () => {
    clearData();

    saveConnection(
      'separated-user',
      'spotify',
      {
        accessToken: 'spotify-token'
      }
    );

    saveConnection(
      'separated-user',
      'soundcloud',
      {
        accessToken: 'soundcloud-token'
      }
    );

    await withServer(async baseUrl => {
      const response = await disconnectConnection(
        baseUrl,
        'spotify',
        'separated-user'
      );

      assert.equal(response.status, 200);
    });

    assert.equal(
      connections.getMusicConnection(
        'separated-user',
        'spotify'
      ),
      null
    );

    assert.equal(
      connections.getMusicConnection(
        'separated-user',
        'soundcloud'
      ).accessToken,
      'soundcloud-token'
    );
  }
);

test(
  'las conexiones de usuarios distintos permanecen aisladas',
  async () => {
    clearData();

    saveConnection(
      'user-one',
      'spotify',
      {
        accessToken: 'token-user-one'
      }
    );

    saveConnection(
      'user-two',
      'spotify',
      {
        accessToken: 'token-user-two'
      }
    );

    await withServer(async baseUrl => {
      const response = await request(
        baseUrl,
        '/music/connections',
        {
          headers: authenticatedHeaders('user-one')
        }
      );

      assert.equal(response.status, 200);

      const body = await response.json();

      const spotify = body.connections.find(
        item => item.provider === 'spotify'
      );

      assert.equal(spotify.connected, true);
    });

    assert.equal(
      connections.getMusicConnection(
        'user-one',
        'spotify'
      ).accessToken,
      'token-user-one'
    );

    assert.equal(
      connections.getMusicConnection(
        'user-two',
        'spotify'
      ).accessToken,
      'token-user-two'
    );
  }
);

test(
  'permite desconectar un proveedor que ya estaba desconectado',
  async () => {
    clearData();

    await withServer(async baseUrl => {
      const response = await disconnectConnection(
        baseUrl,
        'spotify',
        'empty-user'
      );

      assert.equal(response.status, 200);

      const body = await response.json();

      assert.equal(body.success, true);
      assert.equal(body.disconnected, true);
    });
  }
);
