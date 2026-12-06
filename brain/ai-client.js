'use strict';

const { readConfig } = require('../api/config');
const { buildSystemPrompt } = require('./assistant');

async function askAI(message, history = []) {
  const config = readConfig().ai;

  if (!config.apiKey || !config.model) {
    throw new Error(
      'Falta configurar la API o el modelo de inteligencia artificial.'
    );
  }

  const baseURL = (
    process.env.AI_BASE_URL || 'https://api.openai.com/v1'
  ).replace(/\/+$/, '');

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

  const response = await fetch(
    `${baseURL}/chat/completions`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'Authorization': `Bearer ${config.apiKey}`
      },
      body: JSON.stringify({
        model: config.model,
        messages,
        temperature: 0.7
      })
    }
  );

  if (!response.ok) {
    throw new Error(
      `Error del servicio de IA: ${response.status}`
    );
  }

  const data = await response.json();

  const answer = data.choices?.[0]?.message?.content;

  if (typeof answer !== 'string' || !answer.trim()) {
    throw new Error(
      'El servicio de IA no devolvió una respuesta válida.'
    );
  }

  return answer.trim();
}

module.exports = { askAI };
