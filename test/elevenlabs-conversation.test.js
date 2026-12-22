'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const {
  createConversationToken
} = require('../voice/providers/elevenlabs-conversation');

const API_KEY = 'elevenlabs-test-api-key';
const AGENT_ID = 'agent_test123';

test('solicita un token real de conversación a ElevenLabs', async () => {
  const originalFetch = global.fetch;
  let receivedUrl;
  let receivedOptions;

  global.fetch = async (url, options) => {
    receivedUrl = url;
    receivedOptions = options;

    return {
      ok: true,
      status: 200,
      async json() {
        return {
          token: 'conversation-token-test'
        };
      }
    };
  };

  try {
    const result = await createConversationToken({
      apiKey: API_KEY,
      agentId: AGENT_ID
    });

    const url = new URL(receivedUrl);

    assert.equal(
      url.origin + url.pathname,
      'https://api.elevenlabs.io/v1/convai/conversation/token'
    );

    assert.equal(
      url.searchParams.get('agent_id'),
      AGENT_ID
    );

    assert.equal(
      receivedOptions.method,
      'GET'
    );

    assert.equal(
      receivedOptions.headers['xi-api-key'],
      API_KEY
    );

    assert.deepEqual(result, {
      token: 'conversation-token-test'
    });
  } finally {
    global.fetch = originalFetch;
  }
});

test('rechaza una clave API ausente', async () => {
  await assert.rejects(
    createConversationToken({
      agentId: AGENT_ID
    }),
    /Falta la clave API/
  );
});

test('rechaza un identificador de agente inválido', async () => {
  await assert.rejects(
    createConversationToken({
      apiKey: API_KEY,
      agentId: 'identificador-invalido'
    }),
    /identificador del agente/
  );
});

test('maneja credenciales rechazadas por ElevenLabs', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => ({
    ok: false,
    status: 401
  });

  try {
    await assert.rejects(
      createConversationToken({
        apiKey: API_KEY,
        agentId: AGENT_ID
      }),
      /ElevenLabs rechazó el acceso/
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('maneja un agente que no existe', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => ({
    ok: false,
    status: 404
  });

  try {
    await assert.rejects(
      createConversationToken({
        apiKey: API_KEY,
        agentId: AGENT_ID
      }),
      /No se encontró el agente/
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('rechaza respuestas sin token de conversación', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => ({
    ok: true,
    status: 200,
    async json() {
      return {};
    }
  });

  try {
    await assert.rejects(
      createConversationToken({
        apiKey: API_KEY,
        agentId: AGENT_ID
      }),
      /token de conversación válido/
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('maneja errores de conexión con ElevenLabs', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => {
    throw new Error('Error de conexión');
  };

  try {
    await assert.rejects(
      createConversationToken({
        apiKey: API_KEY,
        agentId: AGENT_ID
      }),
      /No se pudo conectar/
    );
  } finally {
    global.fetch = originalFetch;
  }
});
