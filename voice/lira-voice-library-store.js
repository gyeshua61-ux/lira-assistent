
'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');
const crypto = require('node:crypto');

const EMBEDDING_BYTES = 256 * Float32Array.BYTES_PER_ELEMENT;
const MAX_VOICES = 100;
const MAX_NAME_LENGTH = 60;
const SUPPORTED_LANGUAGES = new Set([
  'es',
  'en',
  'pt',
  'fr',
  'de',
  'it',
  'ja',
  'zh'
]);

function createLibraryError(code, message, statusCode = 500) {
  const error = new Error(message);
  error.code = code;
  error.statusCode = statusCode;
  return error;
}

function validateVoiceId(id) {
  return typeof id === 'string' &&
    /^[0-9a-f]{8}-[0-9a-f]{4}-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(id);
}

function validateEmbedding(embedding) {
  if (
    !Buffer.isBuffer(embedding) ||
    embedding.length !== EMBEDDING_BYTES
  ) {
    throw createLibraryError(
      'INVALID_EMBEDDING',
      'El perfil vocal debe contener exactamente 256 valores float32.',
      400
    );
  }

  for (let offset = 0; offset < embedding.length; offset += 4) {
    const value = embedding.readFloatLE(offset);

    if (!Number.isFinite(value) || Math.abs(value) > 100) {
      throw createLibraryError(
        'INVALID_EMBEDDING',
        'El perfil vocal contiene valores no válidos.',
        400
      );
    }
  }
}

function validateName(name) {
  if (typeof name !== 'string') {
    throw createLibraryError(
      'INVALID_NAME',
      'El nombre de la voz no es válido.',
      400
    );
  }

  const normalized = name.trim().replace(/\s+/g, ' ');

  if (
    normalized.length < 2 ||
    normalized.length > MAX_NAME_LENGTH
  ) {
    throw createLibraryError(
      'INVALID_NAME',
      'El nombre debe tener entre 2 y 60 caracteres.',
      400
    );
  }

  return normalized;
}

function validateLanguage(language) {
  const normalized = String(language || 'es')
    .trim()
    .toLowerCase();

  if (!SUPPORTED_LANGUAGES.has(normalized)) {
    throw createLibraryError(
      'INVALID_LANGUAGE',
      'El idioma seleccionado no está permitido.',
      400
    );
  }

  return normalized;
}

function createVoiceLibraryStore(options = {}) {
  const rootDir = path.resolve(
    options.rootDir ||
    process.env.LIRA_VOICE_LIBRARY_DIR ||
    '/data/lira-voice-library'
  );

  let initializationPromise = null;

  async function initialize() {
    if (!initializationPromise) {
      initializationPromise = (async () => {
        await fs.mkdir(rootDir, {
          recursive: true,
          mode: 0o700
        });

        const rootInfo = await fs.lstat(rootDir);

        if (!rootInfo.isDirectory() || rootInfo.isSymbolicLink()) {
          throw createLibraryError(
            'UNSAFE_LIBRARY_DIRECTORY',
            'El directorio privado de voces no es seguro.',
            503
          );
        }

        await fs.chmod(rootDir, 0o700);
      })().catch(error => {
        initializationPromise = null;
        throw error;
      });
    }

    return initializationPromise;
  }

  function getVoiceDirectory(id) {
    if (!validateVoiceId(id)) {
      throw createLibraryError(
        'INVALID_VOICE_ID',
        'El identificador de voz no es válido.',
        400
      );
    }

    return path.join(rootDir, id);
  }

  async function readMetadata(directory) {
    const metadataPath = path.join(directory, 'metadata.json');
    const info = await fs.lstat(metadataPath);

    if (!info.isFile() || info.isSymbolicLink()) {
      throw createLibraryError(
        'INVALID_VOICE_RECORD',
        'El registro de voz no es válido.'
      );
    }

    const content = await fs.readFile(metadataPath, 'utf8');

    return JSON.parse(content);
  }

  async function list() {
    await initialize();

    const entries = await fs.readdir(rootDir, {
      withFileTypes: true
    });

    const voices = [];

    for (const entry of entries) {
      if (
        !entry.isDirectory() ||
        entry.isSymbolicLink() ||
        !validateVoiceId(entry.name)
      ) {
        continue;
      }

      try {
        const directory = getVoiceDirectory(entry.name);
        const metadata = await readMetadata(directory);

        voices.push({
          id: metadata.id,
          name: metadata.name,
          language: metadata.language,
          engine: metadata.engine,
          createdAt: metadata.createdAt
        });
      } catch (error) {
        if (error.code === 'ENOENT') continue;
        throw error;
      }
    }

    voices.sort((a, b) =>
      String(b.createdAt).localeCompare(String(a.createdAt))
    );

    return voices;
  }

  async function create({ name, language = 'es', embedding }) {
    await initialize();

    const normalizedName = validateName(name);
    const normalizedLanguage = validateLanguage(language);

    validateEmbedding(embedding);

    const existing = await fs.readdir(rootDir, {
      withFileTypes: true
    });

    const voiceCount = existing.filter(entry =>
      entry.isDirectory() &&
      validateVoiceId(entry.name)
    ).length;

    if (voiceCount >= MAX_VOICES) {
      throw createLibraryError(
        'VOICE_LIMIT_REACHED',
        'La biblioteca alcanzó el límite de 100 voces.',
        409
      );
    }

    const id = crypto.randomUUID();
    const temporaryDirectory = path.join(
      rootDir,
      `.tmp-${id}`
    );
    const finalDirectory = getVoiceDirectory(id);

    const metadata = {
      format: 'lira-voice-pack',
      formatVersion: 1,
      id,
      name: normalizedName,
      engine: 'lira-openvoice-v2-onnx',
      language: normalizedLanguage,
      voiceFile: 'voice.bin',
      createdAt: new Date().toISOString()
    };

    try {
      await fs.mkdir(temporaryDirectory, {
        mode: 0o700
      });

      await fs.writeFile(
        path.join(temporaryDirectory, 'metadata.json'),
        JSON.stringify(metadata, null, 2),
        { mode: 0o600, flag: 'wx' }
      );

      await fs.writeFile(
        path.join(temporaryDirectory, 'voice.bin'),
        embedding,
        { mode: 0o600, flag: 'wx' }
      );

      await fs.rename(
        temporaryDirectory,
        finalDirectory
      );

      return {
        id: metadata.id,
        name: metadata.name,
        language: metadata.language,
        engine: metadata.engine,
        createdAt: metadata.createdAt
      };
    } catch (error) {
      await fs.rm(temporaryDirectory, {
        recursive: true,
        force: true
      }).catch(() => {});

      throw error;
    }
  }

  async function get(id) {
    await initialize();

    const directory = getVoiceDirectory(id);

    let directoryInfo;

    try {
      directoryInfo = await fs.lstat(directory);
    } catch (error) {
      if (error.code === 'ENOENT') {
        throw createLibraryError(
          'VOICE_NOT_FOUND',
          'La voz solicitada no existe.',
          404
        );
      }

      throw error;
    }

    if (
      !directoryInfo.isDirectory() ||
      directoryInfo.isSymbolicLink()
    ) {
      throw createLibraryError(
        'INVALID_VOICE_RECORD',
        'El registro de voz no es válido.'
      );
    }

    const metadata = await readMetadata(directory);
    const voicePath = path.join(directory, 'voice.bin');
    const voiceInfo = await fs.lstat(voicePath);

    if (!voiceInfo.isFile() || voiceInfo.isSymbolicLink()) {
      throw createLibraryError(
        'INVALID_VOICE_RECORD',
        'El archivo de voz no es válido.'
      );
    }

    const embedding = await fs.readFile(voicePath);
    validateEmbedding(embedding);

    if (metadata.id !== id) {
      throw createLibraryError(
        'INVALID_VOICE_RECORD',
        'Los datos de la voz no coinciden.'
      );
    }

    return {
      metadata,
      embedding
    };
  }

  async function remove(id) {
    await initialize();

    const directory = getVoiceDirectory(id);

    let info;

    try {
      info = await fs.lstat(directory);
    } catch (error) {
      if (error.code === 'ENOENT') {
        throw createLibraryError(
          'VOICE_NOT_FOUND',
          'La voz solicitada no existe.',
          404
        );
      }

      throw error;
    }

    if (!info.isDirectory() || info.isSymbolicLink()) {
      throw createLibraryError(
        'INVALID_VOICE_RECORD',
        'El registro de voz no es válido.'
      );
    }

    await fs.rm(directory, {
      recursive: true,
      force: false
    });

    return {
      id,
      deleted: true
    };
  }

  return {
    initialize,
    list,
    create,
    get,
    remove
  };
}

module.exports = {
  createVoiceLibraryStore,
  EMBEDDING_BYTES
};
