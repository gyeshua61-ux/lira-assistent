'use strict';

const DEFAULTS = Object.freeze({
  enabled: true,
  maxInputTokens: 24000,
  maxOutputTokens: 2048,
  maxWaitMs: 3000,
  maxConcurrent: 4,
  requestsPerMinute: 0,
  tokensPerMinute: 0,
  windowMs: 60_000,
});

const PROVIDERS = Object.freeze([
  'gemini',
  'groq',
  'openrouter',
]);

const providerStates = new Map();

class ApiRegulatorLimitError extends Error {
  constructor(message, provider, code = 'API_LIMIT') {
    super(message);
    this.name = 'ApiRegulatorLimitError';
    this.provider = provider;
    this.code = code;
  }
}

function readPositiveInteger(value, fallback, allowZero = false) {
  if (value === undefined || value === null || value === '') {
    return fallback;
  }

  const parsed = Number(value);

  if (!Number.isFinite(parsed) || !Number.isInteger(parsed)) {
    return fallback;
  }

  if (allowZero && parsed === 0) return 0;

  return parsed > 0 ? parsed : fallback;
}

function readBoolean(value, fallback) {
  if (value === undefined || value === null || value === '') {
    return fallback;
  }

  return !['false', '0', 'no', 'off'].includes(
    String(value).trim().toLowerCase()
  );
}

function getProviderLimits(provider) {
  const name = String(provider || '').toLowerCase();

  if (!PROVIDERS.includes(name)) {
    throw new ApiRegulatorLimitError(
      `Proveedor no soportado por el regulador: ${name}`,
      name,
      'INVALID_PROVIDER'
    );
  }

  const prefix = `LIRA_${name.toUpperCase()}`;

  return Object.freeze({
    enabled: readBoolean(
      process.env.LIRA_API_REGULATOR_ENABLED,
      DEFAULTS.enabled
    ),

    maxInputTokens: readPositiveInteger(
      process.env[`${prefix}_MAX_INPUT_TOKENS`],
      readPositiveInteger(
        process.env.LIRA_API_MAX_INPUT_TOKENS,
        DEFAULTS.maxInputTokens
      )
    ),

    maxOutputTokens: readPositiveInteger(
      process.env[`${prefix}_MAX_OUTPUT_TOKENS`],
      readPositiveInteger(
        process.env.LIRA_API_MAX_OUTPUT_TOKENS,
        DEFAULTS.maxOutputTokens
      )
    ),

    maxWaitMs: readPositiveInteger(
      process.env[`${prefix}_MAX_WAIT_MS`],
      readPositiveInteger(
        process.env.LIRA_API_MAX_WAIT_MS,
        DEFAULTS.maxWaitMs,
        true
      ),
      true
    ),

    maxConcurrent: readPositiveInteger(
      process.env[`${prefix}_MAX_CONCURRENT`],
      readPositiveInteger(
        process.env.LIRA_API_MAX_CONCURRENT,
        DEFAULTS.maxConcurrent
      )
    ),

    requestsPerMinute: readPositiveInteger(
      process.env[`${prefix}_RPM`],
      DEFAULTS.requestsPerMinute,
      true
    ),

    tokensPerMinute: readPositiveInteger(
      process.env[`${prefix}_TPM`],
      DEFAULTS.tokensPerMinute,
      true
    ),

    windowMs: DEFAULTS.windowMs,
  });
}

function getState(provider) {
  if (!providerStates.has(provider)) {
    providerStates.set(provider, {
      active: 0,
      requests: [],
      usage: [],
      reservations: new Map(),
    });
  }

  return providerStates.get(provider);
}

function pruneState(state, now, windowMs) {
  const threshold = now - windowMs;

  state.requests = state.requests.filter(
    timestamp => timestamp > threshold
  );

  state.usage = state.usage.filter(
    entry => entry.timestamp > threshold
  );
}

function normalizeMessages(messages) {
  if (!Array.isArray(messages)) return [];

  return messages.filter(message =>
    message && typeof message === 'object'
  );
}

function estimateTextTokens(value) {
  if (value === null || value === undefined) return 0;

  if (typeof value === 'string') {
    if (!value) return 0;

    // Estimación conservadora para texto general.
    return Math.ceil(value.length / 3.5);
  }

  if (typeof value === 'number' || typeof value === 'boolean') {
    return 1;
  }

  if (Array.isArray(value)) {
    return value.reduce(
      (total, item) => total + estimateTextTokens(item),
      0
    );
  }

  if (typeof value === 'object') {
    return Object.entries(value).reduce(
      (total, [key, item]) =>
        total +
        estimateTextTokens(key) +
        estimateTextTokens(item),
      0
    );
  }

  return 0;
}

function estimateTokens(messages) {
  const normalized = normalizeMessages(messages);

  const contentTokens = normalized.reduce(
    (total, message) => total + estimateTextTokens(message),
    0
  );

  // Margen para separadores, roles y estructura del protocolo.
  return Math.ceil(contentTokens * 1.08) + normalized.length * 4;
}

function trimMessagesToBudget(messages, maxInputTokens) {
  const original = normalizeMessages(messages);
  const budget = readPositiveInteger(
    maxInputTokens,
    DEFAULTS.maxInputTokens
  );

  let result = [...original];
  let estimatedTokens = estimateTokens(result);

  if (estimatedTokens <= budget) {
    return {
      messages: result,
      estimatedTokens,
      trimmed: false,
    };
  }

  const systemIndexes = new Set();
  let lastUserIndex = -1;

  original.forEach((message, index) => {
    if (message.role === 'system') {
      systemIndexes.add(index);
    }

    if (message.role === 'user') {
      lastUserIndex = index;
    }
  });

  const protectedIndexes = new Set(systemIndexes);

  if (lastUserIndex >= 0) {
    protectedIndexes.add(lastUserIndex);
  }

  const removableIndexes = original
    .map((_, index) => index)
    .filter(index => !protectedIndexes.has(index));

  // Se elimina primero el historial más antiguo.
  for (const index of removableIndexes) {
    if (estimatedTokens <= budget) break;

    result = result.filter(
      (_, currentIndex) => currentIndex !== index
    );

    estimatedTokens = estimateTokens(result);
  }

  if (estimatedTokens > budget) {
    throw new ApiRegulatorLimitError(
      'El mensaje actual y el contexto protegido superan el presupuesto de entrada. No se eliminarán automáticamente.',
      null,
      'INPUT_BUDGET_EXCEEDED'
    );
  }

  return {
    messages: result,
    estimatedTokens,
    trimmed: result.length !== original.length,
  };
}

function getReservedTokens(state) {
  let total = 0;

  for (const reservation of state.reservations.values()) {
    total += reservation.tokens;
  }

  return total;
}

function getUsedTokens(state) {
  return state.usage.reduce(
    (total, entry) => total + entry.tokens,
    0
  );
}

function canAcquire(state, limits, reservedTokens, now) {
  pruneState(state, now, limits.windowMs);

  if (state.active >= limits.maxConcurrent) {
    return false;
  }

  if (
    limits.requestsPerMinute > 0 &&
    state.requests.length >= limits.requestsPerMinute
  ) {
    return false;
  }

  if (limits.tokensPerMinute > 0) {
    const totalTokens =
      getUsedTokens(state) +
      getReservedTokens(state) +
      reservedTokens;

    if (totalTokens > limits.tokensPerMinute) {
      return false;
    }
  }

  return true;
}

function waitForRetry(signal, delayMs) {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(
        new ApiRegulatorLimitError(
          'Solicitud cancelada mientras esperaba disponibilidad.',
          null,
          'REQUEST_ABORTED'
        )
      );
      return;
    }

    const timer = setTimeout(() => {
      cleanup();
      resolve();
    }, delayMs);

    function onAbort() {
      clearTimeout(timer);
      cleanup();

      reject(
        new ApiRegulatorLimitError(
          'Solicitud cancelada mientras esperaba disponibilidad.',
          null,
          'REQUEST_ABORTED'
        )
      );
    }

    function cleanup() {
      signal?.removeEventListener('abort', onAbort);
    }

    signal?.addEventListener('abort', onAbort, { once: true });
  });
}

async function acquire(provider, estimatedInputTokens, options = {}) {
  const name = String(provider || '').toLowerCase();
  const limits = getProviderLimits(name);

  const inputTokens = readPositiveInteger(
    estimatedInputTokens,
    1
  );

  const outputTokens = readPositiveInteger(
    options.maxOutputTokens,
    limits.maxOutputTokens
  );

  if (!limits.enabled) {
    return {
      provider: name,
      bypassed: true,
      released: false,
    };
  }

  if (inputTokens > limits.maxInputTokens) {
    throw new ApiRegulatorLimitError(
      `La solicitud supera el límite de entrada configurado para ${name}.`,
      name,
      'INPUT_LIMIT'
    );
  }

  const reservedTokens = inputTokens + outputTokens;

  if (
    limits.tokensPerMinute > 0 &&
    reservedTokens > limits.tokensPerMinute
  ) {
    throw new ApiRegulatorLimitError(
      `La reserva supera el presupuesto TPM configurado para ${name}.`,
      name,
      'TPM_REQUEST_TOO_LARGE'
    );
  }

  const state = getState(name);
  const startedAt = Date.now();
  const signal = options.signal;

  while (true) {
    if (signal?.aborted) {
      throw new ApiRegulatorLimitError(
        'Solicitud cancelada antes de obtener disponibilidad.',
        name,
        'REQUEST_ABORTED'
      );
    }

    const now = Date.now();

    if (canAcquire(state, limits, reservedTokens, now)) {
      const id = Symbol(name);

      state.active += 1;
      state.requests.push(now);
      state.reservations.set(id, {
        tokens: reservedTokens,
        timestamp: now,
      });

      return {
        id,
        provider: name,
        reservedTokens,
        inputTokens,
        outputTokens,
        acquiredAt: now,
        released: false,
        bypassed: false,
      };
    }

    const elapsed = now - startedAt;

    if (elapsed >= limits.maxWaitMs) {
      throw new ApiRegulatorLimitError(
        `Proveedor ${name} temporalmente limitado. No se pudo reservar capacidad dentro del tiempo permitido.`,
        name,
        'CAPACITY_UNAVAILABLE'
      );
    }

    await waitForRetry(
      signal,
      Math.min(150, limits.maxWaitMs - elapsed)
    );
  }
}

function release(lease) {
  if (!lease || lease.released || lease.bypassed) return;

  const state = providerStates.get(lease.provider);

  if (!state) {
    lease.released = true;
    return;
  }

  if (state.reservations.has(lease.id)) {
    state.reservations.delete(lease.id);
    state.active = Math.max(0, state.active - 1);
  }

  // El intento permanece en RPM aunque la petición falle.
  lease.released = true;
}

function commit(lease, usage = {}) {
  if (!lease || lease.released || lease.bypassed) return;

  const state = providerStates.get(lease.provider);

  if (!state) {
    lease.released = true;
    return;
  }

  const promptTokens = readPositiveInteger(
    usage.prompt_tokens ?? usage.input_tokens,
    lease.inputTokens
  );

  const completionTokens = readPositiveInteger(
    usage.completion_tokens ?? usage.output_tokens,
    lease.outputTokens,
    true
  );

  const totalTokens = readPositiveInteger(
    usage.total_tokens,
    promptTokens + completionTokens
  );

  state.reservations.delete(lease.id);
  state.active = Math.max(0, state.active - 1);

  state.usage.push({
    timestamp: Date.now(),
    tokens: totalTokens,
    promptTokens,
    completionTokens,
  });

  lease.released = true;
}

function getUsageSnapshot(provider) {
  const name = String(provider || '').toLowerCase();
  const limits = getProviderLimits(name);
  const state = getState(name);

  pruneState(state, Date.now(), limits.windowMs);

  return {
    provider: name,
    enabled: limits.enabled,
    activeRequests: state.active,
    requestsLastMinute: state.requests.length,
    usedTokensLastMinute: getUsedTokens(state),
    reservedTokens: getReservedTokens(state),
    limits: {
      requestsPerMinute: limits.requestsPerMinute,
      tokensPerMinute: limits.tokensPerMinute,
      maxConcurrent: limits.maxConcurrent,
      maxInputTokens: limits.maxInputTokens,
      maxOutputTokens: limits.maxOutputTokens,
    },
  };
}

function resetForTests() {
  providerStates.clear();
}

module.exports = {
  ApiRegulatorLimitError,
  estimateTokens,
  trimMessagesToBudget,
  getProviderLimits,
  acquire,
  commit,
  release,
  getUsageSnapshot,
  resetForTests,
};
