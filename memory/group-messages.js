'use strict';

const fs = require('fs').promises;
const path = require('path');
const crypto = require('crypto');

const GROUPS_DIR = path.resolve(
  process.env.LIRA_GROUPS_DIR ||
  path.join(
    process.env.LIRA_MEMORY_DIR || '/data/memory',
    '..',
    'groups'
  )
);

const MESSAGES_FILE = path.join(GROUPS_DIR, 'messages.json');

const MAX_MESSAGE_LENGTH = 4000;
const MAX_LIRA_MESSAGE_LENGTH = 10000;
const MAX_AUTHOR_LENGTH = 100;
const MAX_LIRA_ID_LENGTH = 64;

const LIRA_USER_ID = 'lira-assistant';
const LIRA_AUTHOR = 'LIRA';
const LIRA_ID = 'lira';

const VALID_CHANNELS = new Set([
  'general',
  'ideas',
  'announcements',
  'projects',
  'lira'
]);

let writeQueue = Promise.resolve();

function validateGroupId(groupId) {
  if (
    typeof groupId !== 'string' ||
    !/^[a-f0-9-]{36}$/i.test(groupId)
  ) {
    throw new Error('La comunidad solicitada no es válida.');
  }

  return groupId;
}

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.trim().length > 128
  ) {
    throw new Error('Se necesita una cuenta LIRA válida.');
  }

  return userId.trim();
}

function validateChannelId(channelId = 'general') {
  if (
    typeof channelId !== 'string' ||
    !VALID_CHANNELS.has(channelId)
  ) {
    throw new Error('El canal de la comunidad no es válido.');
  }

  return channelId;
}

function cleanMessage(value, maxLength = MAX_MESSAGE_LENGTH) {
  if (typeof value !== 'string') {
    throw new Error('El mensaje no es válido.');
  }

  const message = value.trim();

  if (!message) {
    throw new Error('El mensaje es obligatorio.');
  }

  if (message.length > maxLength) {
    throw new Error('El mensaje es demasiado largo.');
  }

  return message;
}

function cleanLabel(value, fallback, maxLength) {
  if (typeof value !== 'string') return fallback;

  const clean = value.trim();

  return clean ? clean.slice(0, maxLength) : fallback;
}

async function ensureStorage() {
  await fs.mkdir(GROUPS_DIR, {
    recursive: true,
    mode: 0o700
  });

  const stats = await fs.lstat(GROUPS_DIR);

  if (stats.isSymbolicLink() || !stats.isDirectory()) {
    throw new Error('El almacenamiento de mensajes no es válido.');
  }

  await fs.chmod(GROUPS_DIR, 0o700);
}

async function readStore() {
  await ensureStorage();

  try {
    const content = await fs.readFile(MESSAGES_FILE, 'utf8');
    const store = JSON.parse(content);

    if (
      !store ||
      store.version !== 1 ||
      !Array.isArray(store.messages)
    ) {
      throw new Error('El almacenamiento de mensajes está dañado.');
    }

    return store;
  } catch (error) {
    if (error.code === 'ENOENT') {
      return {
        version: 1,
        messages: []
      };
    }

    throw error;
  }
}

async function writeStore(store) {
  const temporaryFile =
    `${MESSAGES_FILE}.${crypto.randomUUID()}.tmp`;

  try {
    await fs.writeFile(
      temporaryFile,
      JSON.stringify(store, null, 2),
      {
        encoding: 'utf8',
        flag: 'wx',
        mode: 0o600
      }
    );

    await fs.rename(temporaryFile, MESSAGES_FILE);
    await fs.chmod(MESSAGES_FILE, 0o600);
  } catch (error) {
    await fs.rm(temporaryFile, { force: true }).catch(() => {});
    throw error;
  }
}

async function updateStore(operation) {
  const currentOperation = writeQueue
    .catch(() => {})
    .then(async () => {
      const store = await readStore();
      const result = await operation(store);
      await writeStore(store);
      return result;
    });

  writeQueue = currentOperation;

  return currentOperation;
}

async function readOperation(operation) {
  const currentOperation = writeQueue
    .catch(() => {})
    .then(async () => {
      const store = await readStore();
      return operation(store);
    });

  writeQueue = currentOperation;

  return currentOperation;
}

async function listMessages(
  groupId,
  channelId = 'general',
  limit = 50
) {
  const cleanGroupId = validateGroupId(groupId);
  const cleanChannelId = validateChannelId(channelId);

  if (!Number.isInteger(limit) || limit < 1 || limit > 100) {
    throw new Error('El límite de resultados no es válido.');
  }

  return readOperation(store =>
    store.messages
      .filter(message =>
        message.groupId === cleanGroupId &&
        message.channelId === cleanChannelId
      )
      .slice(-limit)
  );
}

async function createMessage({
  groupId,
  channelId = 'general',
  userId,
  author,
  liraId,
  message
} = {}) {
  const cleanGroupId = validateGroupId(groupId);
  const cleanChannelId = validateChannelId(channelId);

  if (cleanChannelId === 'lira') {
    throw new Error(
      'Los mensajes del canal LIRA deben crearse mediante su operación específica.'
    );
  }

  const cleanUserId = validateUserId(userId);
  const cleanContent = cleanMessage(message);
  const cleanAuthor = cleanLabel(
    author,
    'Miembro',
    MAX_AUTHOR_LENGTH
  );
  const cleanLiraId = cleanLabel(
    liraId,
    '',
    MAX_LIRA_ID_LENGTH
  );

  return updateStore(store => {
    const item = {
      id: crypto.randomUUID(),
      groupId: cleanGroupId,
      channelId: cleanChannelId,
      userId: cleanUserId,
      author: cleanAuthor,
      liraId: cleanLiraId,
      message: cleanContent,
      createdAt: new Date().toISOString()
    };

    store.messages.push(item);

    return item;
  });
}

/**
 * Guarda un mensaje escrito por un miembro en el canal #lira.
 * userId debe proceder de la sesión autenticada en el backend.
 * La identidad de LIRA no puede establecerse desde esta función.
 */
async function createLiraMemberMessage({
  groupId,
  userId,
  author,
  message
} = {}) {
  const cleanGroupId = validateGroupId(groupId);
  const cleanUserId = validateUserId(userId);
  const cleanContent = cleanMessage(
    message,
    MAX_LIRA_MESSAGE_LENGTH
  );
  const cleanAuthor = cleanLabel(
    author,
    'Miembro',
    MAX_AUTHOR_LENGTH
  );

  return updateStore(store => {
    const item = {
      id: crypto.randomUUID(),
      groupId: cleanGroupId,
      channelId: 'lira',
      userId: cleanUserId,
      author: cleanAuthor,
      liraId: '',
      message: cleanContent,
      createdAt: new Date().toISOString()
    };

    store.messages.push(item);

    return item;
  });
}

async function createLiraMessage({
  groupId,
  message
} = {}) {
  const cleanGroupId = validateGroupId(groupId);
  const cleanContent = cleanMessage(
    message,
    MAX_LIRA_MESSAGE_LENGTH
  );

  return updateStore(store => {
    const item = {
      id: crypto.randomUUID(),
      groupId: cleanGroupId,
      channelId: 'lira',
      userId: LIRA_USER_ID,
      author: LIRA_AUTHOR,
      liraId: LIRA_ID,
      message: cleanContent,
      createdAt: new Date().toISOString()
    };

    store.messages.push(item);

    return item;
  });
}

module.exports = {
  listMessages,
  createMessage,
  createLiraMemberMessage,
  createLiraMessage
};
