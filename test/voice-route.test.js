
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const express = require('express');
const { once } = require('node:events');

/*
 * Autenticación simulada exclusivamente para estas pruebas.
 * La aplicación real continúa utilizando Firebase.
 */
const authPath = require.resolve('../api/auth');

require.cache[authPath] = {
  id: authPath,
  filename: authPath,
  loaded: true,
  exports: {
    requireAuth(req, res, next) {
      const uid = req.headers['x-test-uid'];

      if (typeof uid !== 'string' || !uid.trim()) {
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

const {
  createVoiceRouter
} = require('../api/voice-route');

const SESSION_SECRET =
  'test-session-secret-with-more-than-32-characters';

const API_TOKEN =
  'test-elevenlabs-custom-llm-token';

const CONVERSATION_TOKEN =
  'test-elevenlabs-conversation-token';

function createVoiceService(overrides = {}) {
  return {
    transcribe: async () => ({
      text: 'Texto reconocido',
      provider: 'groq'
    }),

    speak: async () => ({
      audio: Buffer.from('audio'),
      contentType: 'audio/mpeg'
    }),

    getStatus: () => ({
      enabled: true
    }),

    completeCustomLlm: async () => ({
      choices: [{
        message: {
          role: 'assistant',
          content: 'Hola, soy LIRA.'
        }
      }]
    }),

    ...overrides
  };
}

function createRouter(options = {}) {
  return createVoiceRouter({
    voiceService: createVoiceService(),

    createConversationToken: async () => ({
      token: CONVERSATION_TOKEN
    }),

    customLlmApiToken: API_TOKEN,
    voiceSessionSecret: SESSION_SECRET,

    ...options
  });
}

async function withServer(router, callback) {
  const app = express();

  app.use('/voice', router);

  const server = app.listen(0, '127.0.0.1');

  await once(server, 'listening');

  const address = server.address();
  const baseUrl =
    `http://127.0.0.1:${address.port}/voice`;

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

async function createSession(
  baseUrl,
  body,
  uid = 'user-real-123'
) {
  return fetch(`${baseUrl}/session`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'x-test-uid': uid
    },
    body: JSON.stringify(body)
  });
}

function decodeTokenPayload(token) {
  const parts = token.split('.');

  assert.equal(parts.length, 3);

  return JSON.parse(
    Buffer.from(parts[1], 'base64url').toString('utf8')
  );
}

test('session rechaza usuarios no autenticados', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await fetch(`${baseUrl}/session`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json'
      },
      body: JSON.stringify({
        area: 'informatica'
      })
    });

    assert.equal(response.status, 401);
  });
});

test('session devuelve los dos tokens para Informática', async () => {
  let providerCalls = 0;

  await withServer(
    createRouter({
      createConversationToken: async () => {
        providerCalls++;

        return {
          token: CONVERSATION_TOKEN
        };
      }
    }),
    async baseUrl => {
      const response = await createSession(baseUrl, {
        area: 'informatica'
      });

      assert.equal(response.status, 200);

      const body = await response.json();

      assert.equal(body.success, true);
      assert.equal(
        body.conversationToken,
        CONVERSATION_TOKEN
      );
      assert.equal(
        typeof body.voiceSessionToken,
        'string'
      );
      assert.equal(body.expiresIn, 300);
      assert.equal(typeof body.expiresAt, 'number');
      assert.equal(providerCalls, 1);

      const claims = decodeTokenPayload(
        body.voiceSessionToken
      );

      assert.equal(claims.sub, 'user-real-123');
      assert.equal(
        claims.aud,
        'lira-elevenlabs-voice'
      );
      assert.equal(claims.area, 'informatica');
      assert.equal(claims.groupId, null);
      assert.equal(claims.exp - claims.iat, 300);
    }
  );
});

test('session exige groupId cuando el área es Grupos', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await createSession(baseUrl, {
      area: 'groups'
    });

    assert.equal(response.status, 400);

    const body = await response.json();

    assert.equal(body.success, false);
  });
});

test('session firma el identificador del grupo solicitado', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await createSession(baseUrl, {
      area: 'groups',
      groupId: 'grupo-prueba-45'
    });

    assert.equal(response.status, 200);

    const body = await response.json();

    const claims = decodeTokenPayload(
      body.voiceSessionToken
    );

    assert.equal(claims.sub, 'user-real-123');
    assert.equal(claims.area, 'groups');
    assert.equal(claims.groupId, 'grupo-prueba-45');
    assert.equal(
      body.conversationToken,
      CONVERSATION_TOKEN
    );
  });
});

test('session rechaza la falta del proveedor de conversación', async () => {
  await withServer(
    createRouter({
      createConversationToken: null
    }),
    async baseUrl => {
      const response = await createSession(baseUrl, {
        area: 'informatica'
      });

      assert.equal(response.status, 503);

      const body = await response.json();

      assert.equal(body.success, false);
    }
  );
});

test('session rechaza una respuesta vacía de ElevenLabs', async () => {
  await withServer(
    createRouter({
      createConversationToken: async () => ({
        token: ''
      })
    }),
    async baseUrl => {
      const response = await createSession(baseUrl, {
        area: 'informatica'
      });

      assert.equal(response.status, 502);
    }
  );
});

test('Custom LLM utiliza identidad, área y grupo del token firmado', async () => {
  let receivedArguments = null;

  const voiceService = createVoiceService({
    async completeCustomLlm(argumentsReceived) {
      receivedArguments = argumentsReceived;

      return {
        choices: [{
          message: {
            role: 'assistant',
            content: 'Respuesta de LIRA Grupos.'
          }
        }]
      };
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const sessionResponse = await createSession(
        baseUrl,
        {
          area: 'groups',
          groupId: 'grupo-autorizado'
        },
        'usuario-autenticado'
      );

      assert.equal(sessionResponse.status, 200);

      const sessionBody = await sessionResponse.json();

      const response = await fetch(
        `${baseUrl}/v1/chat/completions`,
        {
          method: 'POST',
          headers: {
            'Content-Type': 'application/json',
            Authorization: `Bearer ${API_TOKEN}`
          },
          body: JSON.stringify({
            messages: [{
              role: 'user',
              content: 'Hola LIRA'
            }],

            lira_voice_session_token:
              sessionBody.voiceSessionToken,

            uid: 'usuario-falso',
            area: 'informatica',
            groupId: 'grupo-falso'
          })
        }
      );

      assert.equal(response.status, 200);

      const result = await response.text();

      assert.match(result, /data: \[DONE\]/);
      assert.match(
        result,
        /Respuesta de LIRA Grupos/
      );

      assert.equal(
        receivedArguments.user.uid,
        'usuario-autenticado'
      );

      assert.equal(
        receivedArguments.area,
        'groups'
      );

      assert.equal(
        receivedArguments.groupId,
        'grupo-autorizado'
      );

      assert.equal(
        receivedArguments.messages[0].content,
        'Hola LIRA'
      );
    }
  );
});

test('Custom LLM rechaza un token temporal manipulado', async () => {
  await withServer(createRouter(), async baseUrl => {
    const sessionResponse = await createSession(
      baseUrl,
      {
        area: 'informatica'
      }
    );

    const sessionBody = await sessionResponse.json();
    const originalToken = sessionBody.voiceSessionToken;

    const tokenParts = originalToken.split('.');

    const originalSignature = tokenParts[2];

    const changedSignature =
      `${originalSignature[0] === 'A' ? 'B' : 'A'}${originalSignature.slice(1)}`;

    const manipulatedToken =
      `${tokenParts[0]}.${tokenParts[1]}.${changedSignature}`;

    const response = await fetch(
      `${baseUrl}/v1/chat/completions`,
      {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${API_TOKEN}`
        },
        body: JSON.stringify({
          messages: [{
            role: 'user',
            content: 'Hola'
          }],
          lira_voice_session_token: manipulatedToken
        })
      }
    );

    assert.equal(response.status, 401);
  });
});

test('Custom LLM rechaza un token de servicio incorrecto', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await fetch(
      `${baseUrl}/v1/chat/completions`,
      {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: 'Bearer token-incorrecto'
        },
        body: JSON.stringify({
          messages: [{
            role: 'user',
            content: 'Hola'
          }]
        })
      }
    );

    assert.equal(response.status, 401);
  });
});

test('Custom LLM rechaza una petición sin sesión temporal', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await fetch(
      `${baseUrl}/v1/chat/completions`,
      {
        method: 'POST',
        headers: {
          'Content-Type': 'application/json',
          Authorization: `Bearer ${API_TOKEN}`
        },
        body: JSON.stringify({
          messages: [{
            role: 'user',
            content: 'Hola'
          }]
        })
      }
    );

    assert.equal(response.status, 401);
  });
});
