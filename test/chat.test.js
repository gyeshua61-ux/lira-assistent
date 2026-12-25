
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');

const aiClientPath = require.resolve('../brain/ai-client');
const aiStreamPath = require.resolve('../brain/ai-stream');

const aiCalls = [];
const streamCalls = [];

async function fakeAskAI(message, history, userId, options) {
  aiCalls.push({
    message,
    history,
    userId,
    options
  });

  return 'Respuesta de prueba';
}

async function fakeAskAIStream(
  message,
  history,
  userId,
  onChunk,
  options
) {
  streamCalls.push({
    message,
    history,
    userId,
    options
  });

  onChunk('Hola ');
  onChunk('desde LIRA');

  return 'Hola desde LIRA';
}

require.cache[aiClientPath] = {
  id: aiClientPath,
  filename: aiClientPath,
  loaded: true,
  exports: {
    askAI: fakeAskAI
  }
};

require.cache[aiStreamPath] = {
  id: aiStreamPath,
  filename: aiStreamPath,
  loaded: true,
  exports: {
    askAIStream: fakeAskAIStream
  }
};

const {
  processMessage,
  processMessageStream
} = require('../brain/chat');

const user = {
  uid: 'usuario-prueba'
};

test.beforeEach(() => {
  aiCalls.length = 0;
  streamCalls.length = 0;
});

test('procesa mensajes usando las opciones predeterminadas', async () => {
  const result = await processMessage(
    'Hola LIRA',
    [],
    user
  );

  assert.equal(result.reply, 'Respuesta de prueba');
  assert.equal(aiCalls.length, 1);
  assert.equal(aiCalls[0].message, 'Hola LIRA');
  assert.equal(aiCalls[0].userId, user.uid);
  assert.deepEqual(aiCalls[0].options, {});
});

test('transmite las opciones adicionales al motor tradicional', async () => {
  const options = {
    systemContext: 'Contexto de voz de LIRA',
    allowedTools: ['exampleTool']
  };

  await processMessage(
    'Responde por voz',
    [],
    user,
    options
  );

  assert.equal(aiCalls.length, 1);
  assert.deepEqual(aiCalls[0].options, options);
});

test('conserva y limpia el historial antes de enviarlo', async () => {
  const history = [
    {
      role: 'user',
      content: '  Hola  '
    },
    {
      role: 'assistant',
      content: '  Hola, te escucho  '
    }
  ];

  await processMessage(
    'Continuemos',
    history,
    user
  );

  assert.deepEqual(aiCalls[0].history, [
    {
      role: 'user',
      content: 'Hola'
    },
    {
      role: 'assistant',
      content: 'Hola, te escucho'
    }
  ]);
});

test('rechaza mensajes vacíos', async () => {
  await assert.rejects(
    processMessage('   ', [], user),
    /mensaje no puede estar vacío/
  );

  assert.equal(aiCalls.length, 0);
});

test('rechaza usuarios no autenticados', async () => {
  await assert.rejects(
    processMessage('Hola LIRA', [], null),
    /usuario autenticado/
  );

  assert.equal(aiCalls.length, 0);
});

test('envía mensajes al motor de streaming', async () => {
  const result = await processMessageStream(
    'Hola LIRA',
    [],
    user,
    () => {}
  );

  assert.equal(result.reply, 'Hola desde LIRA');
  assert.equal(streamCalls.length, 1);
  assert.equal(streamCalls[0].message, 'Hola LIRA');
  assert.equal(streamCalls[0].userId, user.uid);
});

test('entrega fragmentos progresivos mediante onChunk', async () => {
  const receivedChunks = [];

  await processMessageStream(
    'Prueba de voz',
    [],
    user,
    chunk => receivedChunks.push(chunk)
  );

  assert.deepEqual(receivedChunks, [
    'Hola ',
    'desde LIRA'
  ]);
});

test('transmite las opciones de cancelación y contexto', async () => {
  const controller = new AbortController();

  const options = {
    signal: controller.signal,
    timeoutMs: 15000,
    systemContext: 'Contexto de LIRA LIVE',
    allowedTools: ['exampleTool']
  };

  await processMessageStream(
    'Responde en directo',
    [],
    user,
    () => {},
    options
  );

  assert.equal(streamCalls.length, 1);
  assert.equal(
    streamCalls[0].options.signal,
    controller.signal
  );
  assert.equal(
    streamCalls[0].options.timeoutMs,
    15000
  );
  assert.equal(
    streamCalls[0].options.systemContext,
    'Contexto de LIRA LIVE'
  );
  assert.deepEqual(
    streamCalls[0].options.allowedTools,
    ['exampleTool']
  );
});

test('limpia el historial antes de enviarlo al streaming', async () => {
  const history = [
    {
      role: 'user',
      content: '  Mensaje anterior  '
    },
    {
      role: 'assistant',
      content: '  Respuesta anterior  '
    }
  ];

  await processMessageStream(
    'Continuar',
    history,
    user,
    () => {}
  );

  assert.deepEqual(streamCalls[0].history, [
    {
      role: 'user',
      content: 'Mensaje anterior'
    },
    {
      role: 'assistant',
      content: 'Respuesta anterior'
    }
  ]);
});

test('rechaza streaming sin receptor de fragmentos', async () => {
  await assert.rejects(
    processMessageStream(
      'Hola LIRA',
      [],
      user,
      null
    ),
    /receptor de fragmentos/
  );

  assert.equal(streamCalls.length, 0);
});

test('rechaza opciones de streaming inválidas', async () => {
  await assert.rejects(
    processMessageStream(
      'Hola LIRA',
      [],
      user,
      () => {},
      []
    ),
    /opciones de streaming/
  );

  assert.equal(streamCalls.length, 0);
});

test('rechaza respuestas vacías del motor de streaming', async () => {
  const original = require.cache[aiStreamPath].exports.askAIStream;

  require.cache[aiStreamPath].exports.askAIStream =
    async () => '   ';

  try {
    await assert.rejects(
      processMessageStream(
        'Hola LIRA',
        [],
        user,
        () => {}
      ),
      /no devolvió una respuesta válida/
    );
  } finally {
    require.cache[aiStreamPath].exports.askAIStream = original;
  }
});
