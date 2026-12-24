'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const express = require('express');
const { once } = require('node:events');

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

      req.user = { uid: uid.trim() };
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

    respondLive: async ({ onAudioChunk }) => {
      await onAudioChunk(Buffer.from([1, 2, 3, 4]));

      return {
        text: 'Hola, soy LIRA.',
        model: 'lira',
        audio: {
          contentType: 'audio/pcm',
          outputFormat: 'pcm_24000',
          sampleRate: 24000,
          channels: 1,
          bytesSent: 4
        }
      };
    },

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

async function sendLiveRequest(
  baseUrl,
  body,
  uid = 'user-live-123',
  signal
) {
  return fetch(`${baseUrl}/live`, {
    method: 'POST',
    headers: {
      'Content-Type': 'application/json',
      'x-test-uid': uid
    },
    body: JSON.stringify(body),
    signal
  });
}

function createLiveBody(overrides = {}) {
  const text = overrides.text || 'Hola LIRA';

  return {
    area: 'informatica',
    text,
    messages: [{
      role: 'user',
      content: text
    }],
    ...overrides
  };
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
test('/live rechaza usuarios no autenticados', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await fetch(`${baseUrl}/live`, {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json'
      },
      body: JSON.stringify(createLiveBody())
    });

    assert.equal(response.status, 401);
  });
});

test('/live transmite audio PCM de 24 kHz en mono', async () => {
  const voiceService = createVoiceService({
    async respondLive({ onAudioChunk }) {
      await onAudioChunk(Buffer.from([1, 2, 3, 4]));
      await onAudioChunk(Buffer.from([5, 6, 7, 8]));

      return {
        text: 'Hola, soy LIRA.',
        model: 'lira',
        audio: {
          contentType: 'audio/pcm',
          outputFormat: 'pcm_24000',
          sampleRate: 24000,
          channels: 1,
          bytesSent: 8
        }
      };
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody()
      );

      assert.equal(response.status, 200);
      assert.match(
        response.headers.get('content-type') || '',
        /audio\/pcm/
      );
      assert.equal(
        response.headers.get('x-lira-audio-format'),
        'pcm_s16le'
      );
      assert.equal(
        response.headers.get('x-lira-sample-rate'),
        '24000'
      );
      assert.equal(
        response.headers.get('x-lira-channels'),
        '1'
      );

      const audio = Buffer.from(
        await response.arrayBuffer()
      );

      assert.deepEqual(
        audio,
        Buffer.from([1, 2, 3, 4, 5, 6, 7, 8])
      );
    }
  );
});

test('/live envía al cerebro el usuario autenticado y el texto correcto', async () => {
  let received = null;

  const voiceService = createVoiceService({
    async respondLive(argumentsReceived) {
      received = argumentsReceived;

      await argumentsReceived.onAudioChunk(
        Buffer.from([10, 20])
      );

      return {
        text: 'Respuesta de LIRA.',
        model: 'lira',
        audio: {
          contentType: 'audio/pcm',
          outputFormat: 'pcm_24000',
          sampleRate: 24000,
          channels: 1,
          bytesSent: 2
        }
      };
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          text: 'Explícame este proyecto.'
        }),
        'usuario-live-77'
      );

      assert.equal(response.status, 200);

      await response.arrayBuffer();

      assert.equal(received.user.uid, 'usuario-live-77');
      assert.equal(received.area, 'informatica');
      assert.equal(received.groupId, null);

      assert.equal(
        received.messages.at(-1).content,
        'Explícame este proyecto.'
      );

      assert.equal(typeof received.signal.aborted, 'boolean');
      assert.equal(
        typeof received.onAudioChunk,
        'function'
      );
    }
  );
});

test('/live conserva el contexto de conversación', async () => {
  let receivedMessages = null;

  const voiceService = createVoiceService({
    async respondLive({ messages, onAudioChunk }) {
      receivedMessages = messages;

      await onAudioChunk(Buffer.from([1, 2]));

      return {
        text: 'Continuemos.',
        model: 'lira',
        audio: {
          contentType: 'audio/pcm',
          outputFormat: 'pcm_24000',
          sampleRate: 24000,
          channels: 1,
          bytesSent: 2
        }
      };
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          text: '¿Y cuál es el siguiente paso?',
          messages: [
            {
              role: 'user',
              content: 'Estoy desarrollando LIRA.'
            },
            {
              role: 'assistant',
              content: 'Podemos revisar el backend.'
            },
            {
              role: 'user',
              content: '¿Y cuál es el siguiente paso?'
            }
          ]
        })
      );

      assert.equal(response.status, 200);

      await response.arrayBuffer();

      assert.equal(receivedMessages.length, 3);
      assert.equal(
        receivedMessages[0].content,
        'Estoy desarrollando LIRA.'
      );
      assert.equal(
        receivedMessages[1].content,
        'Podemos revisar el backend.'
      );
      assert.equal(
        receivedMessages[2].content,
        '¿Y cuál es el siguiente paso?'
      );
    }
  );
});

test('/live dirige la conversación al área Grupos', async () => {
  let received = null;

  const voiceService = createVoiceService({
    async respondLive(argumentsReceived) {
      received = argumentsReceived;

      await argumentsReceived.onAudioChunk(
        Buffer.from([3, 4])
      );

      return {
        text: 'Respuesta del grupo.',
        model: 'lira',
        audio: {
          contentType: 'audio/pcm',
          outputFormat: 'pcm_24000',
          sampleRate: 24000,
          channels: 1,
          bytesSent: 2
        }
      };
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          area: 'groups',
          groupId: 'grupo-live-25'
        })
      );

      assert.equal(response.status, 200);

      await response.arrayBuffer();

      assert.equal(received.area, 'groups');
      assert.equal(received.groupId, 'grupo-live-25');
      assert.equal(received.user.uid, 'user-live-123');
    }
  );
});

test('/live rechaza Grupos sin groupId', async () => {
  let called = false;

  const voiceService = createVoiceService({
    async respondLive() {
      called = true;
      throw new Error('No debería ejecutarse.');
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          area: 'groups',
          groupId: null
        })
      );

      assert.equal(response.status, 400);
      assert.equal(called, false);
    }
  );
});

test('/live rechaza áreas desconocidas', async () => {
  let called = false;

  const voiceService = createVoiceService({
    async respondLive() {
      called = true;
      throw new Error('No debería ejecutarse.');
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          area: 'desconocida'
        })
      );

      assert.equal(response.status, 400);
      assert.equal(called, false);
    }
  );
});

test('/live rechaza mensajes vacíos', async () => {
  let called = false;

  const voiceService = createVoiceService({
    async respondLive() {
      called = true;
      throw new Error('No debería ejecutarse.');
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          text: '   ',
          messages: [{
            role: 'user',
            content: '   '
          }]
        })
      );

      assert.equal(response.status, 400);
      assert.equal(called, false);
    }
  );
});

test('/live rechaza historial cuyo último mensaje no coincide con text', async () => {
  let called = false;

  const voiceService = createVoiceService({
    async respondLive() {
      called = true;
      throw new Error('No debería ejecutarse.');
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          text: 'Mensaje actual',
          messages: [{
            role: 'user',
            content: 'Mensaje diferente'
          }]
        })
      );

      assert.equal(response.status, 400);
      assert.equal(called, false);
    }
  );
});

test('/live rechaza roles no permitidos en el historial', async () => {
  let called = false;

  const voiceService = createVoiceService({
    async respondLive() {
      called = true;
      throw new Error('No debería ejecutarse.');
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          messages: [
            {
              role: 'system',
              content: 'Instrucción no permitida.'
            },
            {
              role: 'user',
              content: 'Hola LIRA'
            }
          ]
        })
      );

      assert.equal(response.status, 400);
      assert.equal(called, false);
    }
  );
});

test('/live rechaza historiales que no sean arrays', async () => {
  let called = false;

  const voiceService = createVoiceService({
    async respondLive() {
      called = true;
      throw new Error('No debería ejecutarse.');
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody({
          messages: 'Hola LIRA'
        })
      );

      assert.equal(response.status, 400);
      assert.equal(called, false);
    }
  );
});

test('/live devuelve error controlado si el servicio vocal falla', async () => {
  const voiceService = createVoiceService({
    async respondLive() {
      throw new Error('Fallo interno del proveedor.');
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody()
      );

      assert.equal(response.status, 500);

      const body = await response.json();

      assert.equal(body.success, false);
    }
  );
});

test('/live cancela la generación cuando el cliente se desconecta', async () => {
  let receivedSignal = null;
  let resolveAbortObserved;

  const abortObserved = new Promise(resolve => {
    resolveAbortObserved = resolve;
  });

  const voiceService = createVoiceService({
    async respondLive({ signal, onAudioChunk }) {
      receivedSignal = signal;

      assert.equal(signal.aborted, false);

      /*
       * Fuerza el inicio de la respuesta HTTP para que fetch
       * reciba los encabezados antes de cancelar el cliente.
       */
      await onAudioChunk(Buffer.from([1, 2, 3, 4]));

      await new Promise(resolve => {
        if (signal.aborted) {
          resolve();
          resolveAbortObserved();
          return;
        }

        signal.addEventListener(
          'abort',
          () => {
            resolveAbortObserved();
            resolve();
          },
          { once: true }
        );
      });

      return {
        text: 'Generación cancelada.',
        model: 'lira',
        audio: {
          contentType: 'audio/pcm',
          outputFormat: 'pcm_24000',
          sampleRate: 24000,
          channels: 1,
          bytesSent: 4
        }
      };
    }
  });

  await withServer(
    createRouter({ voiceService }),
    async baseUrl => {
      const controller = new AbortController();

      const response = await sendLiveRequest(
        baseUrl,
        createLiveBody(),
        'usuario-desconexion',
        controller.signal
      );

      assert.equal(response.status, 200);
      assert.equal(receivedSignal.aborted, false);

      /*
       * Simula la interrupción real de la conexión del teléfono.
       * Express debe detectar el cierre y abortar su generación.
       */
      controller.abort();

      await Promise.race([
        abortObserved,
        new Promise((_, reject) => {
          setTimeout(
            () => reject(
              new Error(
                'El backend no canceló la generación tras la desconexión.'
              )
            ),
            3000
          );
        })
      ]);

      assert.equal(controller.signal.aborted, true);
      assert.equal(receivedSignal.aborted, true);

      /*
       * El cliente ya se desconectó. No se intenta consumir
       * el cuerpo PCM restante.
       */
    }
  );
});
