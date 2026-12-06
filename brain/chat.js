'use strict';

const { askAI } = require('./ai-client');
const { validateMessage } = require('./validate-message');

async function processMessage(message, history = []) {
  const cleanMessage = validateMessage(message);

  if (!Array.isArray(history)) {
    throw new Error('El historial debe ser una lista de mensajes.');
  }

  const safeHistory = history
    .filter(item =>
      item &&
      ['user', 'assistant'].includes(item.role) &&
      typeof item.content === 'string' &&
      item.content.trim()
    )
    .slice(-20)
    .map(item => ({
      role: item.role,
      content: item.content.trim().slice(0, 12000)
    }));

  const response = await askAI(cleanMessage, safeHistory);

  return {
    message: response,
    timestamp: new Date().toISOString()
  };
}

module.exports = { processMessage };
