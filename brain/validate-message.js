
'use strict';

function validateMessage(message) {
  if (typeof message !== 'string') {
    throw new Error('El mensaje debe ser texto.');
  }

  const cleanMessage = message.trim();

  if (!cleanMessage) {
    throw new Error('El mensaje no puede estar vacío.');
  }

  if (cleanMessage.length > 12000) {
    throw new Error('El mensaje es demasiado largo.');
  }

  return cleanMessage;
}

module.exports = { validateMessage };
