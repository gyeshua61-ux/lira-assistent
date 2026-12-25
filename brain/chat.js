'use strict';

const { askAI } = require('./ai-client');

const MAX_MESSAGE_LENGTH = 10000;
const MAX_HISTORY_MESSAGES = 30;
const MAX_HISTORY_CONTENT_LENGTH = 10000;

function validateMessage(message) {
  if (typeof message !== 'string') {
    throw new Error('El mensaje debe ser texto.');
  }

  const cleanMessage = message.trim();

  if (!cleanMessage) {
    throw new Error('El mensaje no puede estar vacío.');
  }

  if (cleanMessage.length > MAX_MESSAGE_LENGTH) {
    throw new Error('El mensaje es demasiado largo.');
  }

  return cleanMessage;
}

function validateHistory(history) {
  if (!Array.isArray(history)) {
    throw new Error('El historial debe ser una lista de mensajes.');
  }

  if (history.length > MAX_HISTORY_MESSAGES) {
    throw new Error('El historial contiene demasiados mensajes.');
  }

  return history.map(item => {
    if (
      !item ||
      typeof item !== 'object' ||
      !['user', 'assistant'].includes(item.role) ||
      typeof item.content !== 'string' ||
      !item.content.trim() ||
      item.content.length > MAX_HISTORY_CONTENT_LENGTH
    ) {
      throw new Error('El historial debe ser una lista de mensajes.');
    }

    return {
      role: item.role,
      content: item.content.trim()
    };
  });
}

function validateUser(user) {
  if (
    !user ||
    typeof user.uid !== 'string' ||
    !user.uid.trim()
  ) {
    throw new Error(
      'Se necesita un usuario autenticado para consultar LIRA.'
    );
  }

  return user.uid.trim();
}

async function processMessage(
  message,
  history = [],
  user,
  options = {}
) {
  console.info('[CHAT_PROCESS_ENTERED]', {
    messageLength:
      typeof message === 'string' ? message.length : null,
    hasUser: Boolean(user && user.uid),
    hasOptions: Boolean(options && Object.keys(options).length)
  });

  const cleanMessage = validateMessage(message);
  const cleanHistory = validateHistory(history);
  const userId = validateUser(user);

  const reply = await askAI(
    cleanMessage,
    cleanHistory,
    userId,
    options
  );

  return {
    reply
  };
}

/**
 * Procesa mensajes mediante el motor de streaming de LIRA.
 *
 * Los fragmentos se entregan progresivamente mediante onChunk.
 * El motor askAIStream se carga bajo demanda para mantener
 * independiente el flujo tradicional de processMessage.
 *
 * options permite transmitir:
 * - signal
 * - timeoutMs
 * - systemContext
 * - allowedTools
 */
async function processMessageStream(
  message,
  history = [],
  user,
  onChunk,
  options = {}
) {
  const cleanMessage = validateMessage(message);
  const cleanHistory = validateHistory(history);
  const userId = validateUser(user);

  if (typeof onChunk !== 'function') {
    throw new Error(
      'El receptor de fragmentos de LIRA no es válido.'
    );
  }

  if (
    !options ||
    typeof options !== 'object' ||
    Array.isArray(options)
  ) {
    throw new Error(
      'Las opciones de streaming de LIRA no son válidas.'
    );
  }

  console.info('[CHAT_STREAM_ENTERED]', {
    messageLength: cleanMessage.length,
    historyMessages: cleanHistory.length,
    hasUser: true,
    cancellable: Boolean(options.signal)
  });

  const { askAIStream } = require('./ai-stream');

  const reply = await askAIStream(
    cleanMessage,
    cleanHistory,
    userId,
    onChunk,
    options
  );

  if (typeof reply !== 'string' || !reply.trim()) {
    throw new Error(
      'El streaming de LIRA no devolvió una respuesta válida.'
    );
  }

  return {
    reply: reply.trim()
  };
}

module.exports = {
  processMessage,
  processMessageStream,
  validateMessage,
  validateHistory
};
