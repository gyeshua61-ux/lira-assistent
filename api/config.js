'use strict';

function readConfig() {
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
      provider: process.env.AI_PROVIDER || 'gemini',
      providerOrder: (process.env.AI_PROVIDER_ORDER || 'gemini,groq,openrouter')
        .split(',')
        .map(item => item.trim())
        .filter(Boolean),

      fallbackEnabled: process.env.AI_FALLBACK_ENABLED !== 'false',

      gemini: {
        apiKey: process.env.GEMINI_API_KEY || null,
        model: process.env.GEMINI_MODEL || null
      },

      groq: {
        apiKey: process.env.GROQ_API_KEY || null,
        model: process.env.GROQ_MODEL || null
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
      apiToken: process.env.LIRA_API_TOKEN || null
    },

    storage: {
      memoryDir: process.env.LIRA_MEMORY_DIR || null,
      workspaceDir: process.env.LIRA_WORKSPACE_DIR || null
    }
  };
}

module.exports = { readConfig };
