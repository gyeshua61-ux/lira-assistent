'use strict';

const { readConfig } = require('../api/config');
const { buildSystemPrompt } = require('./assistant');

const PROVIDER_URLS = {
  gemini: 'https://generativelanguage.googleapis.com/v1beta/openai/chat/completions',
  groq: 'https://api.groq.com/openai/v1/chat/completions',
  openrouter: 'https://openrouter.ai/api/v1/chat/completions'
};

async function requestAI(provider, config, messages) {
  const providerConfig = config[provider];

  if (!providerConfig) {
    throw new Error('Configuración del proveedor no disponible.');
  }

  const apiKey = providerConfig.apiKey;
  const model = providerConfig.model;
  const url = PROVIDER_URLS[provider];

  if (!url || !apiKey || !model) {
    throw new Error(`El proveedor ${provider} no está configurado.`);
  }

  const headers = {
    'Content-Type': 'application/json',
    'Authorization': `Bearer ${apiKey}`
  };

  if (provider === 'openrouter') {
    headers['HTTP-Referer'] =
      'https://github.com/gyeshua61-ux/lira-assistent';

    headers['X-Title'] = 'LIRA AI';
  }

  const controller = new AbortController();
  const timeout = setTimeout(() => controller.abort(), 30000);

  try {
    const response = await fetch(url, {
      method: 'POST',
      headers,
      signal: controller.signal,
      body: JSON.stringify({
        model,
        messages,
        temperature: 0.7
      })
    });

    if (!response.ok) {
      throw new Error(
        `El proveedor ${provider} respondió con error HTTP ${response.status}.`
      );
    }

    const data = await response.json();
    const answer = data.choices?.[0]?.message?.content;

    if (typeof answer !== 'string' || !answer.trim()) {
      throw new Error(`Respuesta inválida de ${provider}.`);
    }

    return answer.trim();

  } catch (error) {
    if (error.name === 'AbortError') {
      throw new Error(`Tiempo de espera agotado con ${provider}.`);
    }

    throw error;

  } finally {
    clearTimeout(timeout);
  }
}

async function askAI(message, history = []) {
  const config = readConfig().ai;

  const messages = [
    {
      role: 'system',
      content: buildSystemPrompt()
    },
    ...history,
    {
      role: 'user',
      content: message
    }
  ];

  const providers = config.fallbackEnabled
    ? config.providerOrder
    : [config.provider];

  const errors = [];

  for (const provider of providers) {
    try {
      return await requestAI(provider, config, messages);

    } catch (error) {
      errors.push({
        provider,
        message: error.message
      });
    }
  }

  const failedProviders = errors
    .map(item => item.provider)
    .join(', ');

  throw new Error(
    `No se pudo obtener respuesta de los proveedores configurados: ${failedProviders || 'ninguno'}.`
  );
}

module.exports = {
  askAI,
  requestAI
};
