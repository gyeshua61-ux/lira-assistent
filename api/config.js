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

    github: {
      appId: process.env.GITHUB_APP_ID || null,
      privateKey: process.env.GITHUB_PRIVATE_KEY
        ? process.env.GITHUB_PRIVATE_KEY.replace(/\\n/g, '\n')
        : null,
      installationId: process.env.GITHUB_INSTALLATION_ID || null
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
