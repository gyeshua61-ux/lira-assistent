'use strict';

const { askAI } = require('./ai-client');
const { validateMessage } = require('./validate-message');

const MAX_HISTORY_MESSAGES = 20;
const MAX_HISTORY_MESSAGE_LENGTH = 12000;

function sanitizeHistory(history) {
  if (!Array.isArray(history)) {
    throw new Error('El historial debe ser una lista de mensajes.');
  }

  return history
    .filter(item =>
      item &&
      typeof item === 'object' &&
      ['user', 'assistant'].includes(item.role) &&
      typeof item.content === 'string' &&
      item.content.trim().length > 0
    )
    .slice(-MAX_HISTORY_MESSAGES)
    .map(item => ({
      role: item.role,
      content: item.content
        .trim()
        .slice(0, MAX_HISTORY_MESSAGE_LENGTH)
    }));
}

async function processMessage(message, history = []) {
  const cleanMessage = validateMessage(message);
  const safeHistory = sanitizeHistory(history);

  const response = await askAI(
    cleanMessage,
    safeHistory
  );

  return {
    message: response,
    timestamp: new Date().toISOString()
  };
}

module.exports = {
  processMessage,
  sanitizeHistory
};
