'use strict';

const { askAI } = require('./ai-client');
const { validateMessage } = require('./validate-message');

const MAX_HISTORY_MESSAGES = 20;
const MAX_HISTORY_MESSAGE_LENGTH = 12000;
const MAX_HISTORY_TOTAL_LENGTH = 40000;

function sanitizeHistory(history) {
  if (!Array.isArray(history)) {
    throw new Error('El historial debe ser una lista de mensajes.');
  }

  const safeHistory = [];
  let totalLength = 0;

  for (const item of history.slice(-MAX_HISTORY_MESSAGES)) {
    if (
      !item ||
      typeof item !== 'object' ||
      Array.isArray(item) ||
      !['user', 'assistant'].includes(item.role) ||
      typeof item.content !== 'string'
    ) {
      continue;
    }

    const content = item.content.trim();

    if (!content) {
      continue;
    }

    const remainingLength =
      MAX_HISTORY_TOTAL_LENGTH - totalLength;

    if (remainingLength <= 0) {
      break;
    }

    const cleanContent = content.slice(
      0,
      Math.min(
        MAX_HISTORY_MESSAGE_LENGTH,
        remainingLength
      )
    );

    if (!cleanContent) {
      break;
    }

    safeHistory.push({
      role: item.role,
      content: cleanContent
    });

    totalLength += cleanContent.length;
  }

  return safeHistory;
}

async function processMessage(message, history = [], user) {
  const cleanMessage = validateMessage(message);
  const safeHistory = sanitizeHistory(history);

  if (
    !user ||
    typeof user.uid !== 'string' ||
    !user.uid.trim()
  ) {
    throw new Error('Se necesita un usuario autenticado.');
  }

  const response = await askAI(
    cleanMessage,
    safeHistory,
    user.uid
  );

  if (typeof response !== 'string' || !response.trim()) {
    throw new Error('LIRA no pudo generar una respuesta válida.');
  }

  return {
    message: response.trim(),
    timestamp: new Date().toISOString()
  };
}

module.exports = {
  processMessage,
  sanitizeHistory
};
