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
      provider: process.env.AI_PROVIDER || null,
      apiKey: process.env.AI_API_KEY || null,
      model: process.env.AI_MODEL || null
    },

    github: {
      appId: process.env.GITHUB_APP_ID || null,
      privateKey: process.env.GITHUB_PRIVATE_KEY
        ? process.env.GITHUB_PRIVATE_KEY.replace(/\\n/g, '\n')
        : null,
      installationId: process.env.GITHUB_INSTALLATION_ID || null
    }
  };
}

module.exports = { readConfig };
