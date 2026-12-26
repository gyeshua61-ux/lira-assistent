'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const regulator = require('../brain/api-regulator');

const ENV_KEYS = [
  'LIRA_API_REGULATOR_ENABLED',
  'LIRA_API_MAX_INPUT_TOKENS',
  'LIRA_API_MAX_OUTPUT_TOKENS',
  'LIRA_API_MAX_WAIT_MS',
  'LIRA_API_MAX_CONCURRENT',
  'LIRA_GEMINI_MAX_INPUT_TOKENS',
  'LIRA_GEMINI_MAX_OUTPUT_TOKENS',
  'LIRA_GEMINI_MAX_WAIT_MS',
  'LIRA_GEMINI_MAX_CONCURRENT',
  'LIRA_GEMINI_RPM',
  'LIRA_GEMINI_TPM',
  'LIRA_GROQ_MAX_INPUT_TOKENS',
  'LIRA_GROQ_MAX_OUTPUT_TOKENS',
  'LIRA_GROQ_MAX_WAIT_MS',
  'LIRA_GROQ_MAX_CONCURRENT',
  'LIRA_GROQ_RPM',
  'LIRA_GROQ_TPM',
  'LIRA_OPENROUTER_MAX_INPUT_TOKENS',
  'LIRA_OPENROUTER_MAX_OUTPUT_TOKENS',
  'LIRA_OPENROUTER_MAX_WAIT_MS',
  'LIRA_OPENROUTER_MAX_CONCURRENT',
  'LIRA_OPENROUTER_RPM',
  'LIRA_OPENROUTER_TPM',
];

let originalEnvironment;

test.beforeEach(() => {
  originalEnvironment = new Map(
    ENV_KEYS.map(key => [key, process.env[key]])
  );

  for (const key of ENV_KEYS) {
    delete process.env[key];
  }

  regulator.resetForTests();
});

test.afterEach(() => {
  for (const [key, value] of originalEnvironment) {
    if (value === undefined) {
      delete process.env[key];
    } else {
      process.env[key] = value;
    }
  }

  regulator.resetForTests();
});

test('estimateTokens devuelve una estimación positiva para mensajes', () => {
  const messages = [
    { role: 'system', content: 'Eres LIRA.' },
    { role: 'user', content: 'Hola, LIRA.' },
  ];

  const estimate = regulator.estimateTokens(messages);

  assert.equal(typeof estimate, 'number');
  assert.ok(Number.isInteger(estimate));
  assert.ok(estimate > 0);
});

test('estimateTokens admite listas vacías y entradas no válidas', () => {
  assert.equal(regulator.estimateTokens([]), 0);
  assert.equal(regulator.estimateTokens(null), 0);
  assert.equal(regulator.estimateTokens(undefined), 0);
});

test('trimMessagesToBudget conserva system y el último mensaje user', () => {
  const system = {
    role: 'system',
    content: 'Instrucciones centrales de LIRA.',
  };

  const oldUser = {
    role: 'user',
    content: 'A'.repeat(1200),
  };

  const oldAssistant = {
    role: 'assistant',
    content: 'B'.repeat(1200),
  };

  const currentUser = {
    role: 'user',
    content: 'Necesito una respuesta concreta.',
  };

  const protectedMessages = [system, currentUser];
  const budget = regulator.estimateTokens(protectedMessages);

  const result = regulator.trimMessagesToBudget(
    [system, oldUser, oldAssistant, currentUser],
    budget
  );

  assert.equal(result.trimmed, true);
  assert.deepEqual(result.messages, protectedMessages);
  assert.ok(result.estimatedTokens <= budget);
});

test('trimMessagesToBudget no modifica mensajes que caben en el presupuesto', () => {
  const messages = [
    { role: 'system', content: 'Reglas.' },
    { role: 'user', content: 'Pregunta.' },
  ];

  const result = regulator.trimMessagesToBudget(
    messages,
    regulator.estimateTokens(messages) + 20
  );

  assert.equal(result.trimmed, false);
  assert.deepEqual(result.messages, messages);
});

test('trimMessagesToBudget rechaza si el contexto protegido excede el presupuesto', () => {
  const messages = [
    { role: 'system', content: 'S'.repeat(500) },
    { role: 'user', content: 'U'.repeat(500) },
  ];

  assert.throws(
    () => regulator.trimMessagesToBudget(messages, 10),
    error => {
      assert.equal(error.name, 'ApiRegulatorLimitError');
      assert.equal(error.code, 'INPUT_BUDGET_EXCEEDED');
      return true;
    }
  );
});

test('getProviderLimits aplica los valores globales y los específicos', () => {
  process.env.LIRA_API_MAX_INPUT_TOKENS = '12000';
  process.env.LIRA_API_MAX_OUTPUT_TOKENS = '1000';
  process.env.LIRA_API_MAX_WAIT_MS = '0';
  process.env.LIRA_API_MAX_CONCURRENT = '2';

  process.env.LIRA_GROQ_MAX_INPUT_TOKENS = '8000';
  process.env.LIRA_GROQ_RPM = '10';
  process.env.LIRA_GROQ_TPM = '50000';

  const limits = regulator.getProviderLimits('groq');

  assert.equal(limits.enabled, true);
  assert.equal(limits.maxInputTokens, 8000);
  assert.equal(limits.maxOutputTokens, 1000);
  assert.equal(limits.maxWaitMs, 0);
  assert.equal(limits.maxConcurrent, 2);
  assert.equal(limits.requestsPerMinute, 10);
  assert.equal(limits.tokensPerMinute, 50000);
  assert.equal(limits.windowMs, 60000);
});

test('getProviderLimits mantiene RPM y TPM sin límite cuando valen cero', () => {
  const limits = regulator.getProviderLimits('gemini');

  assert.equal(limits.requestsPerMinute, 0);
  assert.equal(limits.tokensPerMinute, 0);
});

test('getProviderLimits rechaza proveedores no admitidos', () => {
  assert.throws(
    () => regulator.getProviderLimits('proveedor-desconocido'),
    error => {
      assert.equal(error.name, 'ApiRegulatorLimitError');
      assert.equal(error.code, 'INVALID_PROVIDER');
      return true;
    }
  );
});

test('acquire reserva capacidad y commit registra el uso real', async () => {
  process.env.LIRA_GEMINI_MAX_OUTPUT_TOKENS = '100';

  const lease = await regulator.acquire('gemini', 50);

  let snapshot = regulator.getUsageSnapshot('gemini');

  assert.equal(snapshot.activeRequests, 1);
  assert.equal(snapshot.reservedTokens, 150);
  assert.equal(snapshot.requestsLastMinute, 1);

  regulator.commit(lease, {
    prompt_tokens: 45,
    completion_tokens: 25,
    total_tokens: 70,
  });

  snapshot = regulator.getUsageSnapshot('gemini');

  assert.equal(snapshot.activeRequests, 0);
  assert.equal(snapshot.reservedTokens, 0);
  assert.equal(snapshot.usedTokensLastMinute, 70);
  assert.equal(snapshot.requestsLastMinute, 1);
});

test('release libera la reserva sin borrar el intento RPM', async () => {
  process.env.LIRA_GEMINI_MAX_OUTPUT_TOKENS = '80';

  const lease = await regulator.acquire('gemini', 20);

  regulator.release(lease);
  regulator.release(lease);

  const snapshot = regulator.getUsageSnapshot('gemini');

  assert.equal(snapshot.activeRequests, 0);
  assert.equal(snapshot.reservedTokens, 0);
  assert.equal(snapshot.requestsLastMinute, 1);
  assert.equal(snapshot.usedTokensLastMinute, 0);
});

test('TPM impide reservar más tokens que el presupuesto disponible', async () => {
  process.env.LIRA_GEMINI_MAX_OUTPUT_TOKENS = '20';
  process.env.LIRA_GEMINI_TPM = '50';
  process.env.LIRA_GEMINI_MAX_WAIT_MS = '0';

  const firstLease = await regulator.acquire('gemini', 10);

  await assert.rejects(
    regulator.acquire('gemini', 10),
    error => {
      assert.equal(error.name, 'ApiRegulatorLimitError');
      assert.equal(error.code, 'CAPACITY_UNAVAILABLE');
      return true;
    }
  );

  regulator.release(firstLease);

  const nextLease = await regulator.acquire('gemini', 10);

  assert.ok(nextLease);
  regulator.release(nextLease);
});

test('RPM limita los intentos aunque una reserva sea liberada', async () => {
  process.env.LIRA_GEMINI_MAX_OUTPUT_TOKENS = '10';
  process.env.LIRA_GEMINI_RPM = '1';
  process.env.LIRA_GEMINI_MAX_WAIT_MS = '0';

  const lease = await regulator.acquire('gemini', 5);

  regulator.release(lease);

  await assert.rejects(
    regulator.acquire('gemini', 5),
    error => {
      assert.equal(error.name, 'ApiRegulatorLimitError');
      assert.equal(error.code, 'CAPACITY_UNAVAILABLE');
      return true;
    }
  );
});

test('acquire rechaza entradas superiores al máximo configurado', async () => {
  process.env.LIRA_GEMINI_MAX_INPUT_TOKENS = '100';
  process.env.LIRA_GEMINI_MAX_WAIT_MS = '0';

  await assert.rejects(
    regulator.acquire('gemini', 101),
    error => {
      assert.equal(error.name, 'ApiRegulatorLimitError');
      assert.equal(error.code, 'INPUT_LIMIT');
      return true;
    }
  );
});

test('acquire rechaza una reserva individual superior al TPM', async () => {
  process.env.LIRA_GEMINI_MAX_OUTPUT_TOKENS = '100';
  process.env.LIRA_GEMINI_TPM = '50';

  await assert.rejects(
    regulator.acquire('gemini', 10),
    error => {
      assert.equal(error.name, 'ApiRegulatorLimitError');
      assert.equal(error.code, 'TPM_REQUEST_TOO_LARGE');
      return true;
    }
  );
});

test('acquire reconoce una solicitud cancelada antes de reservar', async () => {
  const controller = new AbortController();
  controller.abort();

  await assert.rejects(
    regulator.acquire('gemini', 10, {
      signal: controller.signal,
    }),
    error => {
      assert.equal(error.name, 'ApiRegulatorLimitError');
      assert.equal(error.code, 'REQUEST_ABORTED');
      return true;
    }
  );
});

test('el regulador permite bypass cuando está desactivado', async () => {
  process.env.LIRA_API_REGULATOR_ENABLED = 'false';

  const lease = await regulator.acquire('gemini', 10);

  assert.equal(lease.bypassed, true);

  regulator.commit(lease, {
    prompt_tokens: 10,
    completion_tokens: 5,
    total_tokens: 15,
  });

  regulator.release(lease);

  const snapshot = regulator.getUsageSnapshot('gemini');

  assert.equal(snapshot.activeRequests, 0);
  assert.equal(snapshot.requestsLastMinute, 0);
  assert.equal(snapshot.usedTokensLastMinute, 0);
});

test('commit y release no contabilizan dos veces una misma reserva', async () => {
  const lease = await regulator.acquire('gemini', 10);

  regulator.commit(lease, {
    prompt_tokens: 8,
    completion_tokens: 4,
    total_tokens: 12,
  });

  regulator.release(lease);
  regulator.commit(lease, {
    prompt_tokens: 100,
    completion_tokens: 100,
    total_tokens: 200,
  });

  const snapshot = regulator.getUsageSnapshot('gemini');

  assert.equal(snapshot.activeRequests, 0);
  assert.equal(snapshot.reservedTokens, 0);
  assert.equal(snapshot.usedTokensLastMinute, 12);
});
