'use strict';

const { readConfig } = require('../api/config');
const { buildSystemPrompt } = require('./assistant');

async function requestAI(provider, config, messages) {
  let url;
  let apiKey;
  let model;
  let headers = {};

  if (provider === 'gemini') {
    apiKey = config.gemini.apiKey;
    model = config.gemini.model;

    url = `https://generativelanguage.googleapis.com/v1beta/openai/chat/completions`;

    headers = {
      'Content-Type': 'application/json',
      'Authorization': `Bearer ${apiKey}`
    };
  }

  if (provider === 'groq') {
    apiKey = config.groq.apiKey;
    model = config.groq.model;
    url = 'https://api.groq.com/openai/v1/chat/completions';

    headers = {
      'Content-Type': 'application/json',
      'Authorization': `Bearer ${apiKey}`
    };
  }

  if (provider === 'openrouter') {
    apiKey = config.openrouter.apiKey;
    model = config.openrouter.model;
    url = 'https://openrouter.ai/api/v1/chat/completions';

    headers = {
      'Content-Type': 'application/json',
      'Authorization': `Bearer ${apiKey}`,
      'HTTP-Referer': 'https://lira-assistant.com',
      'X-Title': 'LIRA AI'
    };
  }

  if (!apiKey || !model) {
    throw new Error(`El proveedor ${provider} no está configurado.`);
  }

  const response = await fetch(url, {
    method: 'POST',
    headers,
    body: JSON.stringify({
      model,
      messages,
      temperature: 0.7
    })
  });

  if (!response.ok) {
    const error = new Error(`Error ${response.status} en ${provider}`);
    error.status = response.status;
    throw error;
  }

  const data = await response.json();
  const answer = data.choices?.[0]?.message?.content;

  if (typeof answer !== 'string' || !answer.trim()) {
    throw new Error(`Respuesta inválida de ${provider}.`);
  }

  return answer.trim();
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
      errors.push(`${provider}: ${error.message}`);
    }
  }

  throw new Error(
    `Ningún proveedor de IA pudo responder. ${errors.join(' | ')}`
  );
}

module.exports = { askAI };
