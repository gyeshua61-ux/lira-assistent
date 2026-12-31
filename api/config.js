'use strict';

const SUPPORTED_PROVIDERS = ['gemini', 'groq', 'openrouter'];

const requestedGroqModel = String(
  process.env.GROQ_MODEL || ''
).trim();

// Llama 3.3 70B fue retirado de Groq el 16 de agosto de 2026.
const DEPRECATED_GROQ_MODELS = new Set([
  'llama-3.3-70b-versatile'
]);

const groqModel =
  !requestedGroqModel ||
  DEPRECATED_GROQ_MODELS.has(requestedGroqModel)
    ? 'openai/gpt-oss-120b'
    : requestedGroqModel;

function readInteger(value, fallback, minimum = 1) {
  if (value === undefined || value === null || value === '') {
    return fallback;
  }

  const parsed = Number(value);

  if (!Number.isSafeInteger(parsed) || parsed < minimum) {
    return fallback;
  }

  return parsed;
}

function readBoolean(value, fallback) {
  if (value === undefined || value === null || value === '') {
    return fallback;
  }

  return !['false', '0', 'no', 'off'].includes(
    String(value).trim().toLowerCase()
  );
}

function readRegulatorConfig() {
  const enabled = readBoolean(
    process.env.LIRA_API_REGULATOR_ENABLED,
    true
  );

  const globalLimits = {
    maxInputTokens: readInteger(
      process.env.LIRA_API_MAX_INPUT_TOKENS,
      24000
    ),
    maxOutputTokens: readInteger(
      process.env.LIRA_API_MAX_OUTPUT_TOKENS,
      2048
    ),
    maxWaitMs: readInteger(
      process.env.LIRA_API_MAX_WAIT_MS,
      3000,
      0
    ),
    maxConcurrent: readInteger(
      process.env.LIRA_API_MAX_CONCURRENT,
      4
    )
  };

  const providers = {};

  for (const provider of SUPPORTED_PROVIDERS) {
    const prefix = `LIRA_${provider.toUpperCase()}`;

    providers[provider] = {
      maxInputTokens: readInteger(
        process.env[`${prefix}_MAX_INPUT_TOKENS`],
        globalLimits.maxInputTokens
      ),

      maxOutputTokens: readInteger(
        process.env[`${prefix}_MAX_OUTPUT_TOKENS`],
        globalLimits.maxOutputTokens
      ),

      maxWaitMs: readInteger(
        process.env[`${prefix}_MAX_WAIT_MS`],
        globalLimits.maxWaitMs,
        0
      ),

      maxConcurrent: readInteger(
        process.env[`${prefix}_MAX_CONCURRENT`],
        globalLimits.maxConcurrent
      ),

      requestsPerMinute: readInteger(
        process.env[`${prefix}_RPM`],
        0,
        0
      ),

      tokensPerMinute: readInteger(
        process.env[`${prefix}_TPM`],
        0,
        0
      )
    };
  }

  return {
    enabled,
    windowMs: 60000,
    ...globalLimits,
    providers
  };
}

function readConfig() {
  const requestedProvider = String(
    process.env.AI_PROVIDER || 'gemini'
  ).trim().toLowerCase();

  const provider = SUPPORTED_PROVIDERS.includes(requestedProvider)
    ? requestedProvider
    : 'gemini';

  const requestedOrder = String(
    process.env.AI_PROVIDER_ORDER || 'gemini,groq,openrouter'
  )
    .split(',')
    .map(item => item.trim().toLowerCase())
    .filter((item, index, array) =>
      SUPPORTED_PROVIDERS.includes(item) &&
      array.indexOf(item) === index
    );

  const providerOrder = requestedOrder.length
    ? requestedOrder
    : [provider, ...SUPPORTED_PROVIDERS.filter(item => item !== provider)];

  if (!providerOrder.includes(provider)) {
    providerOrder.unshift(provider);
  }

  const fallbackEnabled =
    String(process.env.AI_FALLBACK_ENABLED || 'true').toLowerCase() === 'true';

  const privateKey = process.env.FIREBASE_PRIVATE_KEY
    ? process.env.FIREBASE_PRIVATE_KEY.replace(/\\n/g, '\n')
    : null;

  const githubPrivateKey = process.env.GITHUB_PRIVATE_KEY
    ? process.env.GITHUB_PRIVATE_KEY.replace(/\\n/g, '\n')
    : null;

  const repositoryAgentPrivateKey =
    process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY
      ? process.env.LIRA_REPOSITORY_AGENT_PRIVATE_KEY.replace(/\\n/g, '\n')
      : null;

  return {
    app: {
      name: process.env.APP_NAME || 'LIRA AI',
      version: process.env.APP_VERSION || '1.0.0'
    },

    server: {
      port: Number(process.env.PORT) || 3000,
      environment: process.env.NODE_ENV || 'development'
    },

    ai: {
      provider,
      providerOrder,
      fallbackEnabled,

      gemini: {
        apiKey: process.env.GEMINI_API_KEY || null,
        model: process.env.GEMINI_MODEL || 'gemini-3.5-flash-lite'
      },

      groq: {
        apiKey: process.env.GROQ_API_KEY || null,
        model: groqModel
      },

      openrouter: {
        apiKey: process.env.OPENROUTER_API_KEY || null,
        model: process.env.OPENROUTER_MODEL || 'openrouter/free'
      }
    },

    apiRegulator: readRegulatorConfig(),

    github: {
      appId: process.env.GITHUB_APP_ID || null,
      appSlug: process.env.GITHUB_APP_SLUG || null,
      privateKey: githubPrivateKey,
      installationId: process.env.GITHUB_INSTALLATION_ID || null,

      repositoryAgent: {
        appId: process.env.LIRA_REPOSITORY_AGENT_APP_ID || null,
        appSlug: process.env.LIRA_REPOSITORY_AGENT_APP_SLUG || null,
        privateKey: repositoryAgentPrivateKey
      }
    },

    security: {
      apiToken: process.env.LIRA_API_TOKEN || null,

      firebase: {
        projectId: process.env.FIREBASE_PROJECT_ID || null,
        clientEmail: process.env.FIREBASE_CLIENT_EMAIL || null,
        privateKey
      }
    },

    rateLimit: {
      windowMs: Math.max(
        1000,
        Number(process.env.RATE_LIMIT_WINDOW_MS) || 900000
      ),
      max: Math.max(
        1,
        Number(process.env.RATE_LIMIT_MAX) || 100
      )
    },

    storage: {
      memoryDir: process.env.LIRA_MEMORY_DIR || '/data/memory',
      workspaceDir: process.env.LIRA_WORKSPACE_DIR || '/data/workspace'
    }
  };
}

module.exports = {
  readConfig,
  SUPPORTED_PROVIDERS
};
