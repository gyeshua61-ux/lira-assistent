'use strict';

const express = require('express');

const { requireAuth } = require('./auth');
const { requireAdmin } = require('../security/admin-auth');

const {
  createVoiceLibraryStore,
  EMBEDDING_BYTES
} = require('../voice/lira-voice-library-store');

const zlib = require('node:zlib');

const router = express.Router();
const store = createVoiceLibraryStore();

const MAX_BASE64_LENGTH = Math.ceil(EMBEDDING_BYTES / 3) * 4;

const VOICE_ENCODER_URL =
  'https://huggingface.co/moonbox-dev/OpenVoiceV2-ONNX/resolve/main/int8/ref_encoder.onnx';

const MAX_ENCODER_BYTES = 10 * 1024 * 1024;

let encoderBufferPromise = null;

router.use('/lira-voice', requireAuth, requireAdmin);

router.use('/lira-voice', (req, res, next) => {
  res.setHeader('Cache-Control', 'private, no-store, max-age=0');
  res.setHeader('Pragma', 'no-cache');
  res.setHeader('X-Content-Type-Options', 'nosniff');
  next();
});

// Descarga el encoder desde el servidor para evitar
// bloqueos CORS y redirecciones externas en el navegador.
router.get('/lira-voice/model', async (req, res) => {
  try {
    if (!encoderBufferPromise) {
      encoderBufferPromise = (async () => {
        const upstream = await fetch(VOICE_ENCODER_URL, {
          redirect: 'follow',
          signal: AbortSignal.timeout(45000)
        });

        if (!upstream.ok) {
          throw new Error(
            `El repositorio del modelo respondió HTTP ${upstream.status}.`
          );
        }

        const declaredSize = Number(
          upstream.headers.get('content-length') || 0
        );

        if (declaredSize > MAX_ENCODER_BYTES) {
          throw new Error(
            'El modelo supera el tamaño permitido.'
          );
        }

        const buffer = Buffer.from(
          await upstream.arrayBuffer()
        );

        if (
          !buffer.length ||
          buffer.length > MAX_ENCODER_BYTES
        ) {
          throw new Error(
            'El modelo descargado está vacío o supera el tamaño permitido.'
          );
        }

        return buffer;
      })().catch(error => {
        encoderBufferPromise = null;
        throw error;
      });
    }

    const model = await encoderBufferPromise;

    res.setHeader(
      'Content-Type',
      'application/octet-stream'
    );

    res.setHeader(
      'Content-Length',
      String(model.length)
    );

    res.setHeader(
      'Cache-Control',
      'private, max-age=86400'
    );

    res.setHeader(
      'X-Content-Type-Options',
      'nosniff'
    );

    return res.status(200).send(model);
  } catch (error) {
    console.error(
      '[LIRA_VOICE_MODEL_ERROR]',
      error.message
    );

    return res.status(502).json({
      success: false,
      error: 'LIRA no pudo obtener el modelo vocal desde el repositorio.'
    });
  }
});

function sendError(res, error) {
  const status = Number.isInteger(error.statusCode)
    ? error.statusCode
    : 500;

  if (status >= 500) {
    console.error('[LIRA_VOICE_LIBRARY_ERROR]', {
      code: error.code || 'INTERNAL_ERROR',
      message: error.message
    });
  }

  return res.status(status).json({
    success: false,
    error: status >= 500
      ? 'No se pudo completar la operación de la biblioteca.'
      : error.message,
    code: error.code || 'LIBRARY_ERROR'
  });
}

function decodeEmbedding(value) {
  if (
    typeof value !== 'string' ||
    value.length !== MAX_BASE64_LENGTH ||
    !/^[A-Za-z0-9+/]+={0,2}$/.test(value)
  ) {
    const error = new Error(
      'El perfil vocal enviado no tiene un formato válido.'
    );
    error.statusCode = 400;
    error.code = 'INVALID_EMBEDDING';
    throw error;
  }

  const embedding = Buffer.from(value, 'base64');

  if (
    embedding.length !== EMBEDDING_BYTES ||
    embedding.toString('base64') !== value
  ) {
    const error = new Error(
      'El tamaño del perfil vocal no es válido.'
    );
    error.statusCode = 400;
    error.code = 'INVALID_EMBEDDING';
    throw error;
  }

  return embedding;
}

function crc32(buffer) {
  let crc = 0xffffffff;

  for (let i = 0; i < buffer.length; i += 1) {
    crc ^= buffer[i];

    for (let bit = 0; bit < 8; bit += 1) {
      crc = (crc >>> 1) ^ (
        (crc & 1) ? 0xedb88320 : 0
      );
    }
  }

  return (crc ^ 0xffffffff) >>> 0;
}

function createZip(files) {
  const localParts = [];
  const centralParts = [];

  let offset = 0;

  for (const file of files) {
    const name = Buffer.from(file.name, 'utf8');
    const data = Buffer.isBuffer(file.data)
      ? file.data
      : Buffer.from(file.data, 'utf8');

    const compressed = zlib.deflateRawSync(data);
    const checksum = crc32(data);

    const local = Buffer.alloc(30);

    local.writeUInt32LE(0x04034b50, 0);
    local.writeUInt16LE(20, 4);
    local.writeUInt16LE(0x0800, 6);
    local.writeUInt16LE(8, 8);
    local.writeUInt32LE(checksum, 14);
    local.writeUInt32LE(compressed.length, 18);
    local.writeUInt32LE(data.length, 22);
    local.writeUInt16LE(name.length, 26);

    localParts.push(local, name, compressed);

    const central = Buffer.alloc(46);

    central.writeUInt32LE(0x02014b50, 0);
    central.writeUInt16LE(20, 4);
    central.writeUInt16LE(20, 6);
    central.writeUInt16LE(0x0800, 8);
    central.writeUInt16LE(8, 10);
    central.writeUInt32LE(checksum, 16);
    central.writeUInt32LE(compressed.length, 20);
    central.writeUInt32LE(data.length, 24);
    central.writeUInt16LE(name.length, 28);
    central.writeUInt32LE(offset, 42);

    centralParts.push(central, name);

    offset += local.length + name.length + compressed.length;
  }

  const centralDirectory = Buffer.concat(centralParts);
  const end = Buffer.alloc(22);

  end.writeUInt32LE(0x06054b50, 0);
  end.writeUInt16LE(files.length, 8);
  end.writeUInt16LE(files.length, 10);
  end.writeUInt32LE(centralDirectory.length, 12);
  end.writeUInt32LE(offset, 16);

  return Buffer.concat([
    ...localParts,
    centralDirectory,
    end
  ]);
}
router.get('/lira-voice/library', async (req, res) => {
  try {
    const voices = await store.list();

    return res.json({
      success: true,
      total: voices.length,
      voices
    });
  } catch (error) {
    return sendError(res, error);
  }
});

router.post('/lira-voice/library', async (req, res) => {
  try {
    const body = req.body || {};

    const embedding = decodeEmbedding(
      body.embeddingBase64
    );

    const voice = await store.create({
      name: body.name,
      language: body.language || 'es',
      embedding
    });

    return res.status(201).json({
      success: true,
      voice
    });
  } catch (error) {
    return sendError(res, error);
  }
});

router.get('/lira-voice/library/:id/export', async (req, res) => {
  try {
    const { metadata, embedding } = await store.get(
      req.params.id
    );

    const manifest = {
      format: 'lira-voice-pack',
      formatVersion: 1,
      id: metadata.id,
      name: metadata.name,
      engine: 'lira-openvoice-v2-onnx',
      language: metadata.language,
      voiceFile: 'voice.bin'
    };

    const zip = createZip([
      {
        name: 'lira-voice.json',
        data: JSON.stringify(manifest, null, 2)
      },
      {
        name: 'voice.bin',
        data: embedding
      }
    ]);

    const filename = `lira-voice-${metadata.id}.zip`;

    res.setHeader(
      'Content-Type',
      'application/zip'
    );

    res.setHeader(
      'Content-Disposition',
      `attachment; filename="${filename}"`
    );

    res.setHeader(
      'Content-Length',
      String(zip.length)
    );

    return res.status(200).send(zip);
  } catch (error) {
    return sendError(res, error);
  }
});

router.delete('/lira-voice/library/:id', async (req, res) => {
  try {
    const result = await store.remove(req.params.id);

    return res.json({
      success: true,
      ...result
    });
  } catch (error) {
    return sendError(res, error);
  }
});

module.exports = router;
