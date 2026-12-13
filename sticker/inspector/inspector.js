'use strict';

const fs = require('node:fs/promises');
const { createReadStream } = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');

const HARD_LIMITS = Object.freeze({
  maxFileBytes: 100 * 1024 * 1024,
  maxDurationSeconds: 300,
  maxWidth: 4096,
  maxHeight: 4096,
  maxPixels: 16_777_216,
  maxFps: 60,
  maxStreams: 8,
  probeTimeoutMs: 15_000,
  decodeTimeoutMs: 120_000,
  maxProbeOutputBytes: 4 * 1024 * 1024,
  maxStderrBytes: 64 * 1024,
  maxAllocationBytes: 256 * 1024 * 1024
});

const ISO_BMFF_FORMATS = new Set(['mov', 'mp4', '3gp', '3g2']);
const EBML_FORMATS = new Set(['matroska', 'webm']);

class InspectorError extends Error {
  constructor(state, code, message) {
    super(message);
    this.name = 'InspectorError';
    this.state = state;
    this.code = code;
  }
}

function positiveLimit(value, fallback, maximum) {
  const number = Number(value);

  return Number.isSafeInteger(number) && number > 0
    ? Math.min(number, maximum)
    : fallback;
}

function getLimits(overrides = {}) {
  return {
    maxFileBytes: positiveLimit(
      overrides.maxFileBytes,
      HARD_LIMITS.maxFileBytes,
      HARD_LIMITS.maxFileBytes
    ),
    maxDurationSeconds: positiveLimit(
      overrides.maxDurationSeconds,
      HARD_LIMITS.maxDurationSeconds,
      HARD_LIMITS.maxDurationSeconds
    ),
    maxWidth: positiveLimit(
      overrides.maxWidth,
      HARD_LIMITS.maxWidth,
      HARD_LIMITS.maxWidth
    ),
    maxHeight: positiveLimit(
      overrides.maxHeight,
      HARD_LIMITS.maxHeight,
      HARD_LIMITS.maxHeight
    ),
    maxPixels: positiveLimit(
      overrides.maxPixels,
      HARD_LIMITS.maxPixels,
      HARD_LIMITS.maxPixels
    ),
    maxFps: positiveLimit(
      overrides.maxFps,
      HARD_LIMITS.maxFps,
      HARD_LIMITS.maxFps
    ),
    maxStreams: positiveLimit(
      overrides.maxStreams,
      HARD_LIMITS.maxStreams,
      HARD_LIMITS.maxStreams
    ),
    probeTimeoutMs: positiveLimit(
      overrides.probeTimeoutMs,
      HARD_LIMITS.probeTimeoutMs,
      HARD_LIMITS.probeTimeoutMs
    ),
    decodeTimeoutMs: positiveLimit(
      overrides.decodeTimeoutMs,
      HARD_LIMITS.decodeTimeoutMs,
      HARD_LIMITS.decodeTimeoutMs
    )
  };
}

function isInsideDirectory(root, target) {
  const relative = path.relative(root, target);

  return relative === '' ||
    (!relative.startsWith('..') && !path.isAbsolute(relative));
}

async function resolveInputFile(filePath, inputRoot) {
  if (
    typeof filePath !== 'string' ||
    typeof inputRoot !== 'string' ||
    !path.isAbsolute(filePath) ||
    !path.isAbsolute(inputRoot)
  ) {
    throw new InspectorError(
      'invalid',
      'INVALID_PATH',
      'La ruta del archivo no es válida.'
    );
  }

  const rootReal = await fs.realpath(inputRoot);
  const originalStat = await fs.lstat(filePath);

  if (originalStat.isSymbolicLink() || !originalStat.isFile()) {
    throw new InspectorError(
      'invalid',
      'UNSAFE_FILE',
      'El elemento recibido no es un archivo regular.'
    );
  }

  const fileReal = await fs.realpath(filePath);

  if (!isInsideDirectory(rootReal, fileReal)) {
    throw new InspectorError(
      'invalid',
      'PATH_OUTSIDE_ROOT',
      'El archivo está fuera del directorio autorizado.'
    );
  }

  const stat = await fs.stat(fileReal);

  if (!stat.isFile() || stat.size <= 0) {
    throw new InspectorError(
      'invalid',
      'EMPTY_FILE',
      'El archivo está vacío o no es válido.'
    );
  }

  return {
    path: fileReal,
    root: rootReal,
    stat
  };
}

async function detectContainer(filePath) {
  const handle = await fs.open(filePath, 'r');

  try {
    const buffer = Buffer.alloc(16);
    const result = await handle.read(
      buffer,
      0,
      buffer.length,
      0
    );

    const header = buffer.subarray(0, result.bytesRead);

    if (
      header.length >= 8 &&
      header.toString('ascii', 4, 8) === 'ftyp'
    ) {
      return 'iso-bmff';
    }

    if (
      header.length >= 4 &&
      header[0] === 0x1a &&
      header[1] === 0x45 &&
      header[2] === 0xdf &&
      header[3] === 0xa3
    ) {
      return 'ebml';
    }

    throw new InspectorError(
      'unsupported',
      'UNKNOWN_CONTAINER',
      'El formato multimedia no está admitido.'
    );
  } finally {
    await handle.close();
  }
}

function calculateSha256(filePath) {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash('sha256');
    const input = createReadStream(filePath);

    input.on('data', chunk => hash.update(chunk));
    input.once('error', reject);
    input.once('end', () => resolve(hash.digest('hex')));
  });
}

function runBinary(binary, args, options = {}) {
  const timeoutMs = options.timeoutMs ?? 15_000;
  const maxOutputBytes = options.maxOutputBytes ?? 1024 * 1024;
  const maxStderrBytes = options.maxStderrBytes ??
    HARD_LIMITS.maxStderrBytes;

  return new Promise((resolve, reject) => {
    let stdout = Buffer.alloc(0);
    let stderr = Buffer.alloc(0);
    let timedOut = false;
    let overflow = false;
    let settled = false;
    let timer;
    let child;

    const finishError = error => {
      if (settled) return;

      settled = true;

      if (timer) clearTimeout(timer);

      reject(error);
    };

    try {
      child = spawn(binary, args, {
        shell: false,
        windowsHide: true,
        cwd: options.cwd,
        env: {
          PATH: process.env.PATH || '/usr/bin:/bin',
          LANG: 'C',
          LC_ALL: 'C'
        },
        stdio: ['ignore', 'pipe', 'pipe']
      });
    } catch (error) {
      finishError(new InspectorError(
        'failed',
        'PROCESS_START_FAILED',
        `No se pudo iniciar el proceso: ${error.message}`
      ));

      return;
    }

    timer = setTimeout(() => {
      timedOut = true;
      child.kill('SIGKILL');
    }, timeoutMs);

    child.stdout.on('data', chunk => {
      if (stdout.length + chunk.length > maxOutputBytes) {
        overflow = true;
        child.kill('SIGKILL');
        return;
      }

      stdout = Buffer.concat([stdout, chunk]);
    });

    child.stderr.on('data', chunk => {
      const remaining = maxStderrBytes - stderr.length;

      if (remaining > 0) {
        stderr = Buffer.concat([
          stderr,
          chunk.subarray(0, remaining)
        ]);
      }
    });

    child.once('error', error => {
      finishError(new InspectorError(
        'failed',
        'PROCESS_START_FAILED',
        `No se pudo iniciar el proceso: ${error.message}`
      ));
    });

    child.once('close', code => {
      if (settled) return;

      if (timer) clearTimeout(timer);

      if (timedOut) {
        return finishError(new InspectorError(
          'timeout',
          'PROCESS_TIMEOUT',
          'El procesamiento superó el tiempo permitido.'
        ));
      }

      if (overflow) {
        return finishError(new InspectorError(
          'failed',
          'OUTPUT_LIMIT',
          'El proceso superó el límite de salida permitido.'
        ));
      }

      if (code !== 0) {
        const diagnostic = stderr.toString('utf8').trim();

        return finishError(new InspectorError(
          'corrupted',
          'DECODE_FAILED',
          diagnostic ||
            'El archivo no pudo procesarse completamente.'
        ));
      }

      settled = true;

      resolve({
        stdout: stdout.toString('utf8'),
        stderr: stderr.toString('utf8')
      });
    });
  });
}

function parseFrameRate(value) {
  if (typeof value !== 'string') return 0;

  const parts = value.split('/');

  if (parts.length !== 2) return 0;

  const numerator = Number(parts[0]);
  const denominator = Number(parts[1]);

  if (
    !Number.isFinite(numerator) ||
    !Number.isFinite(denominator) ||
    denominator <= 0
  ) {
    return 0;
  }

  return numerator / denominator;
}

function isAllowedFormat(container, formatName) {
  const names = new Set(
    String(formatName || '')
      .split(',')
      .map(value => value.trim().toLowerCase())
  );

  const allowed = container === 'iso-bmff'
    ? ISO_BMFF_FORMATS
    : container === 'ebml'
      ? EBML_FORMATS
      : new Set();

  return [...names].some(name => allowed.has(name));
      }
async function readMetadata(filePath, options, limits) {
  const binary = options.ffprobePath ||
    process.env.FFPROBE_PATH ||
    'ffprobe';

  const result = await runBinary(binary, [
    '-v', 'error',
    '-nostdin',
    '-protocol_whitelist', 'file,pipe',
    '-show_format',
    '-show_streams',
    '-of', 'json',
    '-i', filePath
  ], {
    cwd: options.inputRoot,
    timeoutMs: limits.probeTimeoutMs,
    maxOutputBytes: HARD_LIMITS.maxProbeOutputBytes
  });

  let metadata;

  try {
    metadata = JSON.parse(result.stdout);
  } catch {
    throw new InspectorError(
      'corrupted',
      'INVALID_PROBE_RESULT',
      'FFprobe devolvió metadatos inválidos.'
    );
  }

  if (!metadata?.format || !Array.isArray(metadata.streams)) {
    throw new InspectorError(
      'corrupted',
      'INCOMPLETE_METADATA',
      'No se pudieron obtener todos los metadatos.'
    );
  }

  return metadata;
}

function validateMetadata(metadata, container, limits) {
  const streams = metadata.streams;

  if (streams.length === 0 || streams.length > limits.maxStreams) {
    throw new InspectorError(
      'invalid',
      'STREAM_COUNT_LIMIT',
      'La cantidad de pistas no está permitida.'
    );
  }

  if (!isAllowedFormat(container, metadata.format.format_name)) {
    throw new InspectorError(
      'unsupported',
      'UNSUPPORTED_FORMAT',
      'El contenedor detectado no está admitido.'
    );
  }

  const videoStreams = streams.filter(
    stream => stream.codec_type === 'video'
  );

  const audioStreams = streams.filter(
    stream => stream.codec_type === 'audio'
  );

  if (videoStreams.length === 0) {
    throw new InspectorError(
      'invalid',
      'VIDEO_TRACK_MISSING',
      'El archivo no contiene una pista de vídeo.'
    );
  }

  const durationCandidates = [
    Number(metadata.format.duration),
    ...streams.map(stream => Number(stream.duration))
  ].filter(value => Number.isFinite(value) && value > 0);

  if (durationCandidates.length === 0) {
    throw new InspectorError(
      'corrupted',
      'DURATION_UNAVAILABLE',
      'No se pudo determinar la duración real.'
    );
  }

  const duration = Math.max(...durationCandidates);

  if (duration > limits.maxDurationSeconds) {
    throw new InspectorError(
      'invalid',
      'DURATION_LIMIT',
      'El vídeo supera la duración máxima permitida.'
    );
  }

  const videoDetails = videoStreams.map(stream => {
    const width = Number(stream.width);
    const height = Number(stream.height);

    if (
      !Number.isSafeInteger(width) ||
      !Number.isSafeInteger(height) ||
      width <= 0 ||
      height <= 0
    ) {
      throw new InspectorError(
        'corrupted',
        'INVALID_VIDEO_DIMENSIONS',
        'Una pista de vídeo tiene dimensiones inválidas.'
      );
    }

    if (
      width > limits.maxWidth ||
      height > limits.maxHeight ||
      width * height > limits.maxPixels
    ) {
      throw new InspectorError(
        'invalid',
        'RESOLUTION_LIMIT',
        'La resolución supera los límites permitidos.'
      );
    }

    const fps = Math.max(
      parseFrameRate(stream.avg_frame_rate),
      parseFrameRate(stream.r_frame_rate)
    );

    if (fps > limits.maxFps) {
      throw new InspectorError(
        'invalid',
        'FRAME_RATE_LIMIT',
        'La frecuencia de fotogramas supera el límite.'
      );
    }

    return {
      index: stream.index,
      codec: stream.codec_name || null,
      width,
      height,
      fps: Number(fps.toFixed(3))
    };
  });

  const audioDetails = audioStreams.map(stream => ({
    index: stream.index,
    codec: stream.codec_name || null,
    sampleRate: Number(stream.sample_rate) || null,
    channels: Number(stream.channels) || null
  }));

  return {
    container,
    formatName: metadata.format.format_name,
    durationSeconds: Number(duration.toFixed(3)),
    videoStreams: videoDetails,
    audioStreams: audioDetails,
    streamCount: streams.length
  };
}

async function decodeEntireFile(filePath, options, limits) {
  const binary = options.ffmpegPath ||
    process.env.FFMPEG_PATH ||
    'ffmpeg';

  await runBinary(binary, [
    '-nostdin',
    '-hide_banner',
    '-v', 'error',
    '-xerror',
    '-protocol_whitelist', 'file,pipe',
    '-max_alloc', String(HARD_LIMITS.maxAllocationBytes),
    '-threads', '2',
    '-i', filePath,
    '-map', '0:v',
    '-map', '0:a?',
    '-f', 'null',
    '-'
  ], {
    cwd: options.inputRoot,
    timeoutMs: limits.decodeTimeoutMs,
    maxOutputBytes: 1024,
    maxStderrBytes: HARD_LIMITS.maxStderrBytes
  });
}

function createReport(jobId, state, details = {}) {
  return {
    inspector: 'LIRA_MEDIA_INSPECTOR',
    version: 1,
    jobId: typeof jobId === 'string' ? jobId : null,
    state,
    inspectedAt: new Date().toISOString(),
    sha256: details.sha256 || null,
    fileSizeBytes: details.fileSizeBytes ?? null,
    metadata: details.metadata || null,

    validation: {
      signatureVerified: details.signatureVerified === true,
      metadataVerified: details.metadataVerified === true,
      decodingVerified: details.decodingVerified === true,
      integrityVerified: details.integrityVerified === true
    },

    error: details.error || null
  };
}

async function inspectMediaFile(filePath, options = {}) {
  const jobId = options.jobId || null;

  let fileInfo = null;
  let originalHash = null;
  let metadataDetails = null;

  try {
    const limits = getLimits(options.limits || {});

    const inputRoot = options.inputRoot ||
      process.env.STICKER_INSPECTOR_INPUT_DIR;

    if (!inputRoot) {
      throw new InspectorError(
        'failed',
        'INPUT_ROOT_MISSING',
        'No se configuró el directorio privado de entrada.'
      );
    }

    fileInfo = await resolveInputFile(filePath, inputRoot);

    if (fileInfo.stat.size > limits.maxFileBytes) {
      throw new InspectorError(
        'invalid',
        'FILE_SIZE_LIMIT',
        'El archivo supera el tamaño máximo permitido.'
      );
    }

    originalHash = await calculateSha256(fileInfo.path);

    const container = await detectContainer(fileInfo.path);

    const metadata = await readMetadata(
      fileInfo.path,
      {
        ...options,
        inputRoot: fileInfo.root
      },
      limits
    );

    metadataDetails = validateMetadata(
      metadata,
      container,
      limits
    );

    await decodeEntireFile(
      fileInfo.path,
      {
        ...options,
        inputRoot: fileInfo.root
      },
      limits
    );

    const finalStat = await fs.stat(fileInfo.path);
    const finalHash = await calculateSha256(fileInfo.path);

    const unchanged =
      finalStat.size === fileInfo.stat.size &&
      finalStat.mtimeMs === fileInfo.stat.mtimeMs &&
      finalHash === originalHash;

    if (!unchanged) {
      throw new InspectorError(
        'corrupted',
        'FILE_CHANGED_DURING_INSPECTION',
        'El archivo cambió durante la inspección.'
      );
    }

    return createReport(jobId, 'valid', {
      sha256: originalHash,
      fileSizeBytes: finalStat.size,
      metadata: metadataDetails,
      signatureVerified: true,
      metadataVerified: true,
      decodingVerified: true,
      integrityVerified: true
    });

  } catch (error) {
    const state = error instanceof InspectorError
      ? error.state
      : 'failed';

    return createReport(jobId, state, {
      sha256: originalHash,
      fileSizeBytes: fileInfo?.stat?.size ?? null,
      metadata: metadataDetails,

      error: {
        code: error.code || 'INTERNAL_ERROR',
        message: error.message ||
          'Error interno del inspector.'
      }
    });
  }
}

module.exports = {
  inspectMediaFile,
  InspectorError
};
