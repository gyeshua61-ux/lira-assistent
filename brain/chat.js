'use strict';

const { askAI } = require('./ai-client');
const memoryStore = require('../memory/store');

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

function isExplicitMemoryRequest(message) {
  return /^\s*(?:(?:por favor|quiero que|necesito que)\s+)?(?:recuerda|memoriza|guarda|anota)\b/i
    .test(message);
}

function saveExplicitMemory(message, userId) {
  if (!isExplicitMemoryRequest(message)) {
    console.info('[MEMORY_SAVE_SKIPPED]', {
      reason: 'No se detectó una orden explícita de memoria'
    });

    return null;
  }

  console.info('[MEMORY_SAVE_ATTEMPT]', {
    category: 'explicit_request',
    messageLength: message.length
  });

  try {
    const savedMemory = memoryStore.addMemory(userId, {
      content: message.trim(),
      category: 'explicit_request',
      importance: 9,
      source: 'explicit_user_request',
      tags: [
        'memoria_largo_plazo',
        'solicitud_explicita'
      ]
    });

    if (!savedMemory || !savedMemory.id) {
      throw new Error(
        'El almacenamiento no confirmó el recuerdo.'
      );
    }

    const stored = memoryStore.readMemory(userId);

    const verifiedMemory = stored.memories.find(
      item => item.id === savedMemory.id
    );

    if (!verifiedMemory) {
      throw new Error(
        'El recuerdo no apareció después de guardarlo.'
      );
    }

    console.info('[MEMORY_SAVE_SUCCESS]', {
      memoryId: verifiedMemory.id,
      category: verifiedMemory.category,
      timestamp: verifiedMemory.updatedAt,
      verified: true
    });

    return verifiedMemory;

  } catch (error) {
    console.error('[MEMORY_SAVE_FAILED]', {
      message: error.message
    });

    throw new Error(
      'No se pudo confirmar el guardado del recuerdo.'
    );
  }
}

async function processMessage(message, history = [], user) {
  console.info('[CHAT_PROCESS_ENTERED]', {
    messageLength:
      typeof message === 'string' ? message.length : null,
    hasUser: Boolean(user && user.uid)
  });

  const cleanMessage = validateMessage(message);
  const cleanHistory = validateHistory(history);

  if (
    !user ||
    typeof user.uid !== 'string' ||
    !user.uid.trim()
  ) {
    console.error('[CHAT_PROCESS_FAILED]', {
      reason: 'Usuario autenticado no disponible'
    });

    throw new Error(
      'Se necesita un usuario autenticado para consultar LIRA.'
    );
  }

  if (isExplicitMemoryRequest(cleanMessage)) {
    console.info('[MEMORY_REQUEST_DETECTED]');

    saveExplicitMemory(cleanMessage, user.uid);
  }

  const reply = await askAI(
    cleanMessage,
    cleanHistory,
    user.uid
  );

  return {
    reply
  };
}

module.exports = {
  processMessage
};
