'use strict';

const fs = require('node:fs/promises');
const fsNative = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');
const { pipeline } = require('node:stream/promises');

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
  extractionTimeoutMs: 120_000,
  maxProbeOutputBytes: 4 * 1024 * 1024,
  maxStderrBytes: 64 * 1024,
  maxFrames: 1200,
  framesPerSecond: 4,
  maxFrameBytes: 128 * 1024,
  maxAudioSegments: 30,
  audioSegmentSeconds: 10,
  maxExtractedBytes: 384 * 1024 * 1024,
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
  const keys = [
    'maxFileBytes', 'maxDurationSeconds', 'maxWidth', 'maxHeight',
    'maxPixels', 'maxFps', 'maxStreams', 'probeTimeoutMs',
    'decodeTimeoutMs', 'extractionTimeoutMs', 'maxFrames',
    'framesPerSecond', 'maxFrameBytes', 'maxAudioSegments',
    'audioSegmentSeconds'
  ];

  const limits = {};

  for (const key of keys) {
    limits[key] = positiveLimit(
      overrides[key],
      HARD_LIMITS[key],
      HARD_LIMITS[key]
    );
  }

  return limits;
}

function isInsideDirectory(root, target) {
  const relative = path.relative(root, target);

  return relative === '' ||
    (!relative.startsWith(`..${path.sep}`) &&
      relative !== '..' &&
      !path.isAbsolute(relative));
}

async function resolveInputFile(filePath, inputRoot, maxFileBytes) {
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
  const candidate = path.resolve(filePath);

  if (!isInsideDirectory(rootReal, candidate)) {
    throw new InspectorError(
      'invalid',
      'PATH_OUTSIDE_ROOT',
      'El archivo está fuera del directorio autorizado.'
    );
  }

  const lst = await fs.lstat(candidate);

  if (lst.isSymbolicLink() || !lst.isFile()) {
    throw new InspectorError(
      'invalid',
      'UNSAFE_FILE',
      'El elemento recibido no es un archivo regular.'
    );
  }

  const real = await fs.realpath(candidate);

  if (!isInsideDirectory(rootReal, real)) {
    throw new InspectorError(
      'invalid',
      'PATH_OUTSIDE_ROOT',
      'El archivo está fuera del directorio autorizado.'
    );
  }

  const stat = await fs.stat(real);

  if (!stat.isFile() || stat.size <= 0) {
    throw new InspectorError(
      'invalid',
      'EMPTY_FILE',
      'El archivo está vacío o no es válido.'
    );
  }

  if (stat.size > maxFileBytes) {
    throw new InspectorError(
      'invalid',
      'FILE_SIZE_LIMIT',
      'El archivo supera el tamaño máximo permitido.'
    );
  }

  return {
    path: real,
    root: rootReal,
    stat
  };
}

async function copyStableSnapshot(
  sourcePath,
  destinationPath,
  initialStat
) {
  let sourceHandle;
  let destinationHandle;

  try {
    const noFollow = fsNative.constants.O_NOFOLLOW || 0;

    sourceHandle = await fs.open(
      sourcePath,
      fsNative.constants.O_RDONLY | noFollow
    );

    const before = await sourceHandle.stat();

    if (
      !before.isFile() ||
      before.size !== initialStat.size ||
      before.ino !== initialStat.ino ||
      before.dev !== initialStat.dev
    ) {
      throw new InspectorError(
        'invalid',
        'INPUT_CHANGED',
        'El archivo cambió antes de crear la copia privada.'
      );
    }

    destinationHandle = await fs.open(
      destinationPath,
      'wx',
      0o600
    );

    const buffer = Buffer.allocUnsafe(1024 * 1024);
    const snapshotHash = crypto.createHash('sha256');
    let position = 0;

    while (position < before.size) {
      const { bytesRead } = await sourceHandle.read(
        buffer,
        0,
        Math.min(buffer.length, before.size - position),
        position
      );

      if (bytesRead <= 0) {
        throw new InspectorError(
          'corrupted',
          'SNAPSHOT_TRUNCATED',
          'El archivo terminó inesperadamente durante la copia.'
        );
      }

      snapshotHash.update(buffer.subarray(0, bytesRead));

      let written = 0;

      while (written < bytesRead) {
        const result = await destinationHandle.write(
          buffer,
          written,
          bytesRead - written,
          position + written
        );

        if (result.bytesWritten <= 0) {
          throw new InspectorError(
            'failed',
            'SNAPSHOT_WRITE_FAILED',
            'No se pudo completar la copia privada.'
          );
        }

        written += result.bytesWritten;
      }

      position += bytesRead;
    }

    await destinationHandle.sync();

    const after = await sourceHandle.stat();

    if (
      after.size !== before.size ||
      after.mtimeMs !== before.mtimeMs ||
      after.ino !== before.ino
    ) {
      throw new InspectorError(
        'invalid',
        'INPUT_CHANGED',
        'El archivo original cambió durante la copia privada.'
      );
    }

    const copied = await destinationHandle.stat();

    if (copied.size !== before.size) {
      throw new InspectorError(
        'corrupted',
        'SNAPSHOT_SIZE_MISMATCH',
        'La copia privada no coincide con el tamaño original.'
      );
    }

    return {
      size: copied.size,
      mtimeMs: copied.mtimeMs,
      sha256: snapshotHash.digest('hex')
    };
  } finally {
    await sourceHandle?.close().catch(() => {});
    await destinationHandle?.close().catch(() => {});
  }
}

async function detectContainer(filePath) {
  const handle = await fs.open(filePath, 'r');

  try {
    const buffer = Buffer.alloc(16);
    const { bytesRead } = await handle.read(
      buffer,
      0,
      buffer.length,
      0
    );

    const header = buffer.subarray(0, bytesRead);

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

async function calculateSha256(filePath) {
  const hash = crypto.createHash('sha256');

  await pipeline(
    fsNative.createReadStream(filePath),
    new (require('node:stream').Writable)({
      write(chunk, encoding, callback) {
        hash.update(chunk);
        callback();
      }
    })
  );

  return hash.digest('hex');
}
function runBinary(binary, args, options = {}) {
  const timeoutMs = options.timeoutMs ?? 15_000;
  const maxOutputBytes = options.maxOutputBytes ?? 1024 * 1024;
  const maxStderrBytes = options.maxStderrBytes ?? HARD_LIMITS.maxStderrBytes;

  return new Promise((resolve, reject) => {
    let stdout = Buffer.alloc(0);
    let stderr = Buffer.alloc(0);
    let timedOut = false;
    let overflow = false;
    let settled = false;
    let timer;
    let child;

    const killTree = () => {
      if (!child?.pid) return;

      try {
        if (process.platform !== 'win32') {
          process.kill(-child.pid, 'SIGKILL');
        } else {
          child.kill('SIGKILL');
        }
      } catch {
        try {
          child.kill('SIGKILL');
        } catch {}
      }
    };

    const fail = error => {
      if (settled) return;
      settled = true;
      if (timer) clearTimeout(timer);
      reject(error);
    };

    try {
      child = spawn(binary, args, {
        shell: false,
        detached: process.platform !== 'win32',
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
      fail(new InspectorError(
        'failed',
        'PROCESS_START_FAILED',
        `No se pudo iniciar el proceso: ${error.message}`
      ));
      return;
    }

    timer = setTimeout(() => {
      timedOut = true;
      killTree();
    }, timeoutMs);
    timer.unref?.();

    child.stdout.on('data', chunk => {
      if (stdout.length + chunk.length > maxOutputBytes) {
        overflow = true;
        killTree();
      } else {
        stdout = Buffer.concat([stdout, chunk]);
      }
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

    child.once('error', error => fail(new InspectorError(
      'failed',
      'PROCESS_START_FAILED',
      `No se pudo iniciar el proceso: ${error.message}`
    )));

    child.once('close', code => {
      if (settled) return;
      if (timer) clearTimeout(timer);

      if (timedOut) {
        return fail(new InspectorError(
          'timeout',
          'PROCESS_TIMEOUT',
          'El procesamiento superó el tiempo permitido.'
        ));
      }

      if (overflow) {
        return fail(new InspectorError(
          'failed',
          'OUTPUT_LIMIT',
          'El proceso superó el límite de salida permitido.'
        ));
      }

      if (code !== 0) {
        const diagnostic = stderr.toString('utf8').trim().slice(0, 2000);
        return fail(new InspectorError(
          'corrupted',
          'DECODE_FAILED',
          diagnostic || 'El archivo no pudo procesarse completamente.'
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

  const [numerator, denominator, ...extra] = value.split('/').map(Number);

  if (
    extra.length ||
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
  const binary =
    options.ffprobePath ||
    process.env.FFPROBE_PATH ||
    'ffprobe';

  const result = await runBinary(binary, [
    '-v', 'error',
    '-protocol_whitelist', 'file,pipe',
    '-show_format',
    '-show_streams',
    '-of', 'json',
    '-i', filePath
  ], {
    cwd: options.cwd,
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

  if (!streams.length || streams.length > limits.maxStreams) {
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

  if (streams.some(stream =>
    !['video', 'audio'].includes(stream.codec_type) ||
    !Number.isSafeInteger(Number(stream.index)) ||
    Number(stream.index) < 0
  )) {
    throw new InspectorError(
      'unsupported',
      'UNSUPPORTED_STREAM',
      'El archivo contiene una pista multimedia no admitida.'
    );
  }

  const video = streams.filter(stream => stream.codec_type === 'video');
  const audio = streams.filter(stream => stream.codec_type === 'audio');

  if (!video.length) {
    throw new InspectorError(
      'invalid',
      'VIDEO_TRACK_MISSING',
      'El archivo no contiene una pista de vídeo.'
    );
  }

  const durations = [
    Number(metadata.format.duration),
    ...streams.map(stream => Number(stream.duration))
  ].filter(value => Number.isFinite(value) && value > 0);

  if (!durations.length) {
    throw new InspectorError(
      'corrupted',
      'DURATION_UNAVAILABLE',
      'No se pudo determinar la duración real.'
    );
  }

  const duration = Math.max(...durations);

  if (duration > limits.maxDurationSeconds) {
    throw new InspectorError(
      'invalid',
      'DURATION_LIMIT',
      'El vídeo supera la duración máxima permitida.'
    );
  }

  const videoDetails = video.map(stream => {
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

  const audioDetails = audio.map(stream => ({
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
  const binary =
    options.ffmpegPath ||
    process.env.FFMPEG_PATH ||
    'ffmpeg';

  await runBinary(binary, [
    '-nostdin', '-hide_banner', '-v', 'error', '-xerror',
    '-protocol_whitelist', 'file,pipe',
    '-max_alloc', String(HARD_LIMITS.maxAllocationBytes),
    '-threads', '2',
    '-i', filePath,
    '-map', '0:v',
    '-map', '0:a?',
    '-f', 'null',
    '-'
  ], {
    cwd: options.cwd,
    timeoutMs: limits.decodeTimeoutMs,
    maxOutputBytes: 1024
  });
}

async function listOutputFiles(
  directory,
  prefix,
  extension,
  maximum,
  maxFileBytes
) {
  const names = (await fs.readdir(directory))
    .filter(name => name.startsWith(prefix) && name.endsWith(extension))
    .sort();

  if (names.length > maximum) {
    throw new InspectorError(
      'failed',
      'EXTRACTION_COUNT_LIMIT',
      'La extracción superó el número máximo de archivos.'
    );
  }

  const files = [];

  for (const name of names) {
    const fullPath = path.join(directory, name);
    const stat = await fs.lstat(fullPath);

    if (
      !stat.isFile() ||
      stat.isSymbolicLink() ||
      stat.size <= 0 ||
      stat.size > maxFileBytes
    ) {
      throw new InspectorError(
        'failed',
        'INVALID_EXTRACTION_OUTPUT',
        'FFmpeg produjo un archivo de extracción inválido.'
      );
    }

    files.push({
      name,
      path: fullPath,
      sizeBytes: stat.size,
      sha256: await calculateSha256(fullPath)
    });
  }

  return files;
}

async function enforceOutputSize(directory, maximumBytes) {
  let total = 0;

  async function walk(current) {
    const entries = await fs.readdir(current, {
      withFileTypes: true
    });

    for (const entry of entries) {
      const fullPath = path.join(current, entry.name);
      const stat = await fs.lstat(fullPath);

      if (stat.isSymbolicLink()) {
        throw new InspectorError(
          'failed',
          'UNSAFE_EXTRACTION_OUTPUT',
          'Se detectó un enlace simbólico en los resultados extraídos.'
        );
      }

      if (stat.isDirectory()) {
        await walk(fullPath);
      } else if (stat.isFile()) {
        total += stat.size;

        if (total > maximumBytes) {
          throw new InspectorError(
            'failed',
            'EXTRACTED_SIZE_LIMIT',
            'Los archivos extraídos superan el tamaño permitido.'
          );
        }
      } else {
        throw new InspectorError(
          'failed',
          'UNSAFE_EXTRACTION_OUTPUT',
          'Se detectó un elemento no permitido en los resultados extraídos.'
        );
      }
    }
  }

  await walk(directory);
  return total;
}

async function extractFrames(
  filePath,
  outputDirectory,
  options,
  limits,
  streamIndex,
  frameBudget,
  sourceFps
) {
  const binary =
    options.ffmpegPath ||
    process.env.FFMPEG_PATH ||
    'ffmpeg';

  const streamDirectory = path.join(
    outputDirectory,
    `video-stream-${streamIndex}`
  );

  await fs.mkdir(streamDirectory, { mode: 0o700 });

  const pattern = path.join(streamDirectory, 'frame-%03d.jpg');

  // Muestreo uniforme hasta 4 fps, sin inventar fotogramas
  // en vídeos lentos.
  const samplingFps = sourceFps > 0
    ? Math.min(limits.framesPerSecond, sourceFps)
    : limits.framesPerSecond;

  const frameFilter =
    `fps=${samplingFps},` +
    'scale=512:512:force_original_aspect_ratio=decrease,format=yuvj420p';

  await runBinary(binary, [
    '-nostdin', '-hide_banner', '-v', 'error', '-xerror',
    '-protocol_whitelist', 'file,pipe',
    '-threads', '2',
    '-i', filePath,
    '-map', `0:${streamIndex}`,
    '-vf', frameFilter,
    '-vsync', '0',
    '-frames:v', String(frameBudget),
    '-threads:v', '1',
    '-strict', 'unofficial',
    '-q:v', '4',
    '-f', 'image2',
    pattern
  ], {
    cwd: streamDirectory,
    timeoutMs: limits.extractionTimeoutMs,
    maxOutputBytes: 1024
  });

  const frames = await listOutputFiles(
    streamDirectory,
    'frame-',
    '.jpg',
    frameBudget,
    limits.maxFrameBytes
  );

  if (!frames.length) {
    throw new InspectorError(
      'failed',
      'FRAME_EXTRACTION_EMPTY',
      `No se pudieron extraer fotogramas de la pista ${streamIndex}.`
    );
  }

  return {
    streamIndex,
    files: frames
  };
}

async function extractAudio(
  filePath,
  outputDirectory,
  options,
  limits,
  streamIndex
) {
  const binary =
    options.ffmpegPath ||
    process.env.FFMPEG_PATH ||
    'ffmpeg';

  const streamDirectory = path.join(
    outputDirectory,
    `audio-stream-${streamIndex}`
  );

  await fs.mkdir(streamDirectory, { mode: 0o700 });

  const pattern = path.join(streamDirectory, 'audio-%03d.wav');

  await runBinary(binary, [
    '-nostdin', '-hide_banner', '-v', 'error', '-xerror',
    '-protocol_whitelist', 'file,pipe',
    '-threads', '2',
    '-i', filePath,
    '-map', `0:${streamIndex}`,
    '-vn',
    '-ac', '1',
    '-ar', '16000',
    '-c:a', 'pcm_s16le',
    '-f', 'segment',
    '-segment_time', String(limits.audioSegmentSeconds),
    '-reset_timestamps', '1',
    pattern
  ], {
    cwd: streamDirectory,
    timeoutMs: limits.extractionTimeoutMs,
    maxOutputBytes: 1024
  });

  const files = await listOutputFiles(
    streamDirectory,
    'audio-',
    '.wav',
    limits.maxAudioSegments,
    1024 * 1024
  );

  if (!files.length) {
    throw new InspectorError(
      'failed',
      'AUDIO_EXTRACTION_EMPTY',
      `No se pudo extraer audio de la pista ${streamIndex}.`
    );
  }

  return {
    streamIndex,
    files
  };
}
function createReport(jobId, state, details = {}) {
  return {
    inspector: 'LIRA_MEDIA_INSPECTOR',
    version: 2,
    jobId: typeof jobId === 'string' ? jobId : null,
    state,
    inspectedAt: new Date().toISOString(),
    sha256: details.sha256 || null,
    fileSizeBytes: details.fileSizeBytes ?? null,
    metadata: details.metadata || null,
    artifacts: details.artifacts || null,
    validation: {
      signatureVerified: details.signatureVerified === true,
      metadataVerified: details.metadataVerified === true,
      decodingVerified: details.decodingVerified === true,
      integrityVerified: details.integrityVerified === true,
      framesExtracted: details.framesExtracted === true,
      audioExtracted: details.audioExtracted === true
    },
    error: details.error || null
  };
}

async function inspectMediaFile(filePath, options = {}) {
  const jobId = options.jobId || null;
  let inputInfo = null;
  let originalHash = null;
  let metadataDetails = null;
  let jobDirectory = null;
  let succeeded = false;

  try {
    const limits = getLimits(options.limits || {});
    const inputRoot = options.inputRoot ||
      process.env.STICKER_INSPECTOR_INPUT_DIR;
    const outputRoot = options.outputRoot ||
      process.env.STICKER_INSPECTOR_OUTPUT_DIR;

    if (!inputRoot || !outputRoot) {
      throw new InspectorError(
        'failed',
        'DIRECTORY_CONFIG_MISSING',
        'No se configuraron los directorios privados de entrada y salida.'
      );
    }

    inputInfo = await resolveInputFile(
      filePath,
      inputRoot,
      limits.maxFileBytes
    );

    const outputRootReal = await fs.realpath(outputRoot);

    if (
      isInsideDirectory(inputInfo.root, outputRootReal) ||
      isInsideDirectory(outputRootReal, inputInfo.root)
    ) {
      throw new InspectorError(
        'failed',
        'DIRECTORIES_OVERLAP',
        'Los directorios privados de entrada y salida deben estar separados.'
      );
    }

    const outputStat = await fs.stat(outputRootReal);

    if (!outputStat.isDirectory()) {
      throw new InspectorError(
        'failed',
        'OUTPUT_ROOT_INVALID',
        'El directorio privado de salida no es válido.'
      );
    }

    jobDirectory = await fs.mkdtemp(
      path.join(outputRootReal, 'lira-inspect-')
    );

    await fs.chmod(jobDirectory, 0o700);

    const snapshotPath = path.join(jobDirectory, 'source.media');

    const snapshotStat = await copyStableSnapshot(
      inputInfo.path,
      snapshotPath,
      inputInfo.stat
    );

    originalHash = await calculateSha256(snapshotPath);

    if (originalHash !== snapshotStat.sha256) {
      throw new InspectorError(
        'corrupted',
        'SNAPSHOT_HASH_MISMATCH',
        'La copia privada no superó la verificación SHA-256.'
      );
    }

    const container = await detectContainer(snapshotPath);

    const metadata = await readMetadata(
      snapshotPath,
      { ...options, cwd: jobDirectory },
      limits
    );

    metadataDetails = validateMetadata(
      metadata,
      container,
      limits
    );

    await decodeEntireFile(
      snapshotPath,
      { ...options, cwd: jobDirectory },
      limits
    );

    const frames = [];

    // El presupuesto de 1.200 fotogramas es global para el trabajo,
    // no por pista. Se reparte entre todas las pistas de vídeo.
    if (limits.maxFrames < metadataDetails.videoStreams.length) {
      throw new InspectorError(
        'failed',
        'FRAME_BUDGET_TOO_SMALL',
        'El presupuesto de fotogramas no alcanza para inspeccionar todas las pistas de vídeo.'
      );
    }

    const baseFrameBudget = Math.floor(
      limits.maxFrames / metadataDetails.videoStreams.length
    );

    const extraFrameBudgets =
      limits.maxFrames % metadataDetails.videoStreams.length;

    for (
      const [streamPosition, stream]
      of metadataDetails.videoStreams.entries()
    ) {
      const frameBudget = baseFrameBudget +
        (streamPosition < extraFrameBudgets ? 1 : 0);

      frames.push(await extractFrames(
        snapshotPath,
        jobDirectory,
        options,
        limits,
        stream.index,
        frameBudget,
        stream.fps
      ));

      await enforceOutputSize(
        jobDirectory,
        HARD_LIMITS.maxExtractedBytes
      );
    }
        const audio = [];

    for (const stream of metadataDetails.audioStreams) {
      audio.push(await extractAudio(
        snapshotPath,
        jobDirectory,
        options,
        limits,
        stream.index
      ));

      await enforceOutputSize(
        jobDirectory,
        HARD_LIMITS.maxExtractedBytes
      );
    }

    const extractedBytes = await enforceOutputSize(
      jobDirectory,
      HARD_LIMITS.maxExtractedBytes
    );

    const snapshotFinal = await fs.stat(snapshotPath);
    const snapshotHash = await calculateSha256(snapshotPath);

    if (
      snapshotFinal.size !== snapshotStat.size ||
      snapshotFinal.mtimeMs !== snapshotStat.mtimeMs ||
      snapshotHash !== originalHash
    ) {
      throw new InspectorError(
        'corrupted',
        'SNAPSHOT_CHANGED',
        'La copia privada cambió durante la inspección.'
      );
    }

    const artifacts = {
      directory: jobDirectory,
      snapshot: snapshotPath,
      frames,
      audioSegments: audio,
      extractedBytes
    };

    succeeded = true;

    return createReport(jobId, 'valid', {
      sha256: originalHash,
      fileSizeBytes: snapshotStat.size,
      metadata: metadataDetails,
      artifacts,
      signatureVerified: true,
      metadataVerified: true,
      decodingVerified: true,
      integrityVerified: true,
      framesExtracted:
        frames.length === metadataDetails.videoStreams.length &&
        frames.length > 0,
      audioExtracted:
        audio.length === metadataDetails.audioStreams.length
    });
  } catch (error) {
    const state = error instanceof InspectorError
      ? error.state
      : 'failed';

    return createReport(jobId, state, {
      sha256: originalHash,
      fileSizeBytes: inputInfo?.stat?.size ?? null,
      metadata: metadataDetails,
      error: {
        code: error.code || 'INTERNAL_ERROR',
        message: error.message || 'Error interno del inspector.'
      }
    });
  } finally {
    if (jobDirectory && !succeeded) {
      await fs.rm(jobDirectory, {
        recursive: true,
        force: true
      }).catch(() => {});
    }
  }
}

module.exports = {
  inspectMediaFile,
  InspectorError,
  HARD_LIMITS
};
