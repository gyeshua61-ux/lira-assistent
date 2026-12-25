
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const express = require('express');
const { once } = require('node:events');

const authPath = require.resolve('../api/auth');
const chatPath = require.resolve('../brain/chat');

const streamCalls = [];
const traditionalCalls = [];
let streamBehavior;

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

require.cache[chatPath] = {
  id: chatPath,
  filename: chatPath,
  loaded: true,
  exports: {
    async processMessage(message, history, user, options) {
      traditionalCalls.push({ message, history, user, options });
      return {
        reply: `Respuesta tradicional: ${message}`
      };
    },

    async processMessageStream(
      message,
      history,
      user,
      onChunk,
      options
    ) {
      streamCalls.push({
        message,
        history,
        user,
        options
      });

      if (streamBehavior) {
        return streamBehavior({
          message,
          history,
          user,
          onChunk,
          options
        });
      }

      onChunk('Hola ');
      onChunk('desde LIRA');

      return {
        reply: 'Hola desde LIRA'
      };
    },

    validateMessage(message) {
      if (typeof message !== 'string') {
        throw new Error('El mensaje debe ser texto.');
      }

      const clean = message.trim();

      if (!clean) {
        throw new Error('El mensaje no puede estar vacío.');
      }

      if (clean.length > 10000) {
        throw new Error('El mensaje es demasiado largo.');
      }

      return clean;
    },

    validateHistory(history) {
      if (!Array.isArray(history)) {
        throw new Error(
          'El historial debe ser una lista de mensajes.'
        );
      }

      if (history.length > 30) {
        throw new Error(
          'El historial contiene demasiados mensajes.'
        );
      }

      return history.map(item => {
        if (
          !item ||
          !['user', 'assistant'].includes(item.role) ||
          typeof item.content !== 'string' ||
          !item.content.trim() ||
          item.content.length > 10000
        ) {
          throw new Error(
            'El historial debe ser una lista de mensajes.'
          );
        }

        return {
          role: item.role,
          content: item.content.trim()
        };
      });
    }
  }
};

const {
  createChatRouter
} = require('../api/chat-route');

const monitorEvents = [];

function createRouter() {
  return createChatRouter({
    appMonitor: {
      async recordEvent(event) {
        monitorEvents.push(event);
      }
    }
  });
}

async function withServer(router, callback) {
  const app = express();

  app.use(express.json({
    limit: '1mb'
  }));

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

function requestHeaders(uid = 'usuario-prueba') {
  const headers = {
    'Content-Type': 'application/json'
  };

  if (uid) {
    headers['x-test-uid'] = uid;
  }

  return headers;
}

async function sendStream(
  baseUrl,
  body,
  uid = 'usuario-prueba',
  signal
) {
  return fetch(`${baseUrl}/chat/stream`, {
    method: 'POST',
    headers: requestHeaders(uid),
    body: JSON.stringify(body),
    signal
  });
}

function parseSSEEvents(content) {
  return content
    .split('\n\n')
    .filter(Boolean)
    .map(block => {
      const eventMatch = block.match(/^event: (.+)$/m);
      const dataMatch = block.match(/^data: (.+)$/m);

      return {
        event: eventMatch ? eventMatch[1] : null,
        data: dataMatch
          ? JSON.parse(dataMatch[1])
          : null
      };
    });
}

function waitFor(promise, timeoutMs, message) {
  let timer;

  return Promise.race([
    promise,
    new Promise((_, reject) => {
      timer = setTimeout(() => {
        reject(new Error(message));
      }, timeoutMs);
    })
  ]).finally(() => {
    clearTimeout(timer);
  });
}

test.beforeEach(() => {
  streamCalls.length = 0;
  traditionalCalls.length = 0;
  monitorEvents.length = 0;
  streamBehavior = null;
});

test('rechaza solicitudes de streaming sin autenticación', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(
      baseUrl,
      {
        message: 'Hola LIRA'
      },
      null
    );

    assert.equal(response.status, 401);

    const body = await response.json();

    assert.equal(body.success, false);
    assert.equal(streamCalls.length, 0);
  });
});

test('transmite eventos SSE y fragmentos progresivos', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(baseUrl, {
      message: 'Hola LIRA',
      history: []
    });

    assert.equal(response.status, 200);

    assert.match(
      response.headers.get('content-type') || '',
      /text\/event-stream/
    );

    assert.match(
      response.headers.get('cache-control') || '',
      /no-cache/
    );

    assert.equal(
      response.headers.get('x-accel-buffering'),
      'no'
    );

    const content = await response.text();
    const events = parseSSEEvents(content);

    assert.deepEqual(
      events.map(item => item.event),
      ['start', 'chunk', 'chunk', 'done']
    );

    assert.equal(events[0].data.success, true);
    assert.equal(events[1].data.text, 'Hola ');
    assert.equal(events[2].data.text, 'desde LIRA');
    assert.equal(events[3].data.reply, 'Hola desde LIRA');

    assert.equal(streamCalls.length, 1);
    assert.equal(streamCalls[0].message, 'Hola LIRA');
    assert.equal(streamCalls[0].user.uid, 'usuario-prueba');

    assert.ok(
      streamCalls[0].options.signal instanceof AbortSignal
    );
    assert.equal(streamCalls[0].options.area, 'general');
  });
});


test('transmite el área informática al motor de streaming', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(baseUrl, {
      message: 'Revisa este proyecto',
      history: [],
      area: 'informatica'
    });
    assert.equal(response.status, 200);
    await response.text();
    assert.equal(streamCalls.length, 1);
    assert.equal(streamCalls[0].options.area, 'informatica');
  });
  
});

test('rechaza áreas no permitidas antes de iniciar streaming', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(baseUrl, {
      message: 'Hola LIRA',
      area: 'grupos'
    });
    assert.equal(response.status, 400);
    const body = await response.json();
    assert.equal(body.success, false);
    assert.match(body.error, /área de LIRA/);
    assert.equal(streamCalls.length, 0);
  });
});

test('conserva y limpia el historial antes del streaming', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(baseUrl, {
      message: 'Continuemos',
      history: [
        {
          role: 'user',
          content: '  Mensaje anterior  '
        },
        {
          role: 'assistant',
          content: '  Respuesta anterior  '
        }
      ]
    });

    assert.equal(response.status, 200);

    await response.text();

    assert.deepEqual(
      streamCalls[0].history,
      [
        {
          role: 'user',
          content: 'Mensaje anterior'
        },
        {
          role: 'assistant',
          content: 'Respuesta anterior'
        }
      ]
    );
  });
});

test('rechaza mensajes vacíos antes de iniciar SSE', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(baseUrl, {
      message: '   '
    });

    assert.equal(response.status, 400);

    const body = await response.json();

    assert.equal(body.success, false);
    assert.match(body.error, /vacío/);
    assert.equal(streamCalls.length, 0);
  });
});

test('rechaza historiales inválidos antes del streaming', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(baseUrl, {
      message: 'Hola LIRA',
      history: 'historial-inválido'
    });

    assert.equal(response.status, 400);

    const body = await response.json();

    assert.equal(body.success, false);
    assert.match(body.error, /historial/);
    assert.equal(streamCalls.length, 0);
  });
});

test('rechaza roles no permitidos en el historial', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(baseUrl, {
      message: 'Hola LIRA',
      history: [
        {
          role: 'system',
          content: 'Instrucción no permitida.'
        }
      ]
    });

    assert.equal(response.status, 400);
    assert.equal(streamCalls.length, 0);
  });
});

test('devuelve error SSE si falla el motor de streaming', async () => {
  streamBehavior = async () => {
    throw new Error('Fallo simulado del motor.');
  };

  await withServer(createRouter(), async baseUrl => {
    const response = await sendStream(baseUrl, {
      message: 'Hola LIRA'
    });

    assert.equal(response.status, 200);

    const events = parseSSEEvents(
      await response.text()
    );

    assert.equal(events[0].event, 'start');
    assert.equal(events[1].event, 'error');
    assert.equal(
      events[1].data.code,
      'CHAT_STREAM_FAILED'
    );

    assert.equal(
      events.some(item => item.event === 'done'),
      false
    );
  });
});

test('cancela la generación cuando el cliente se desconecta', async () => {
  let receivedSignal = null;
  let resolveAbortObserved;

  const abortObserved = new Promise(resolve => {
    resolveAbortObserved = resolve;
  });

  streamBehavior = async ({ options }) => {
    receivedSignal = options.signal;

    await new Promise(resolve => {
      if (receivedSignal.aborted) {
        resolveAbortObserved();
        resolve();
        return;
      }

      receivedSignal.addEventListener(
        'abort',
        () => {
          resolveAbortObserved();
          resolve();
        },
        { once: true }
      );
    });

    return {
      reply: 'Respuesta cancelada'
    };
  };

  await withServer(createRouter(), async baseUrl => {
    const controller = new AbortController();

    const responsePromise = sendStream(
      baseUrl,
      {
        message: 'Interrumpe esta respuesta'
      },
      'usuario-desconexion',
      controller.signal
    );

    /*
     * El servidor envía los encabezados SSE
     * antes de terminar la generación.
     * Por eso fetch puede resolver normalmente
     * aunque la respuesta siga abierta.
     */
    const response = await responsePromise;

    assert.equal(response.status, 200);

    for (let i = 0; i < 50 && !receivedSignal; i++) {
      await new Promise(resolve => setTimeout(resolve, 20));
    }

    assert.ok(receivedSignal);
    assert.equal(receivedSignal.aborted, false);

    /*
     * Simula que Android interrumpe la conexión.
     * El backend debe propagar la cancelación
     * hasta el motor de generación.
     */
    controller.abort();

    await waitFor(
      abortObserved,
      3000,
      'El backend no canceló la generación.'
    );

    assert.equal(receivedSignal.aborted, true);
  });
});


test('transmite el área informática al motor tradicional', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await fetch(`${baseUrl}/chat`, {
      method: 'POST',
      headers: requestHeaders(),
      body: JSON.stringify({
        message: 'Analiza este repositorio',
        history: [],
        area: 'informatica'
      })
    });
    assert.equal(response.status, 200);
    const body = await response.json();
    assert.equal(body.reply, 'Respuesta tradicional: Analiza este repositorio');
    assert.equal(traditionalCalls.length, 1);
    assert.equal(traditionalCalls[0].options.area, 'informatica');
  });
});

test('el chat tradicional usa general cuando no se indica área', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await fetch(`${baseUrl}/chat`, {
      method: 'POST',
      headers: requestHeaders(),
      body: JSON.stringify({
        message: 'Hola LIRA',
        history: []
      })
    });
    assert.equal(response.status, 200);
    await response.json();
    assert.equal(traditionalCalls.length, 1);
    assert.equal(traditionalCalls[0].options.area, 'general');
  });
});

test('rechaza áreas no permitidas en el chat tradicional', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await fetch(`${baseUrl}/chat`, {
      method: 'POST',
      headers: requestHeaders(),
      body: JSON.stringify({
        message: 'Hola LIRA',
        history: [],
        area: 'grupos'
      })
    });
    assert.equal(response.status, 400);
    const body = await response.json();
    assert.match(body.error, /área de LIRA/);
    assert.equal(traditionalCalls.length, 0);
  });
});

test('el endpoint tradicional /chat sigue funcionando', async () => {
  await withServer(createRouter(), async baseUrl => {
    const response = await fetch(`${baseUrl}/chat`, {
      method: 'POST',
      headers: requestHeaders(),
      body: JSON.stringify({
        message: 'Hola LIRA',
        history: []
      })
    });

    assert.equal(response.status, 200);

    const body = await response.json();

    assert.equal(
      body.reply,
      'Respuesta tradicional: Hola LIRA'
    );

    assert.equal(streamCalls.length, 0);
  });
});
