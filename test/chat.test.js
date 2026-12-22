'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const aiClientPath = require.resolve('../brain/ai-client');
const aiCalls = [];

async function fakeAskAI(message, history, userId, options) {
  aiCalls.push({
    message,
    history,
    userId,
    options
  });

  return 'Respuesta de prueba';
}

require.cache[aiClientPath] = {
  id: aiClientPath,
  filename: aiClientPath,
  loaded: true,
  exports: {
    askAI: fakeAskAI
  }
};

const { processMessage } = require('../brain/chat');

const user = {
  uid: 'usuario-prueba'
};

test.beforeEach(() => {
  aiCalls.length = 0;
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

test('transmite las opciones adicionales al motor de IA', async () => {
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
