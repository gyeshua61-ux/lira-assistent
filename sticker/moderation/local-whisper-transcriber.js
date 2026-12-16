'use strict';

const fs = require('node:fs/promises');
const fsNative = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawn } = require('node:child_process');

const SAMPLE_RATE = 16000;
const MAX_AUDIO_BYTES = 1024 * 1024;
const MAX_SEGMENTS = 30;
const MAX_TEXT_LENGTH = 32768;
const MAX_STDERR_BYTES = 8192;
const DEFAULT_TIMEOUT_MS = 60000;

function reviewResult(category) {
  return {
    status: 'review',
    text: '',
    categories: [category]
  };
}

function isObject(value) {
  return Boolean(value) &&
    typeof value === 'object' &&
    !Array.isArray(value);
}

async function validateWav(audioPath) {
  if (
    typeof audioPath !== 'string' ||
    !path.isAbsolute(audioPath)
  ) {
    throw new Error('WHISPER_AUDIO_PATH_INVALID');
  }

  const stat = await fs.lstat(audioPath);

  if (
    !stat.isFile() ||
    stat.isSymbolicLink() ||
    stat.size < 44 ||
    stat.size > MAX_AUDIO_BYTES
  ) {
    throw new Error('WHISPER_AUDIO_FILE_INVALID');
  }

  const handle = await fs.open(
    audioPath,
    fsNative.constants.O_RDONLY |
      (fsNative.constants.O_NOFOLLOW || 0)
  );

  try {
    const header = Buffer.alloc(44);
    const { bytesRead } = await handle.read(
      header,
      0,
      header.length,
      0
    );

    if (
      bytesRead < 44 ||
      header.toString('ascii', 0, 4) !== 'RIFF' ||
      header.toString('ascii', 8, 12) !== 'WAVE'
    ) {
      throw new Error('WHISPER_WAV_INVALID');
    }

    const riffSize = header.readUInt32LE(4) + 8;

    if (riffSize !== stat.size) {
      throw new Error('WHISPER_WAV_SIZE_INVALID');
    }

    let offset = 12;
    let format = null;
    let dataSize = null;

    while (offset + 8 <= header.length) {
      const id = header.toString(
        'ascii',
        offset,
        offset + 4
      );

      const size = header.readUInt32LE(offset + 4);
      const start = offset + 8;

      if (id === 'fmt ') {
        if (size < 16) {
          throw new Error('WHISPER_WAV_FORMAT_INVALID');
        }

        format = {
          codec: header.readUInt16LE(start),
          channels: header.readUInt16LE(start + 2),
          rate: header.readUInt32LE(start + 4),
          byteRate: header.readUInt32LE(start + 8),
          alignment: header.readUInt16LE(start + 12),
          bits: header.readUInt16LE(start + 14)
        };
      }

      if (id === 'data') {
        dataSize = size;
        break;
      }

      offset = start + size + (size % 2);
    }

    if (
      !format ||
      dataSize === null ||
      format.codec !== 1 ||
      format.channels !== 1 ||
      format.rate !== SAMPLE_RATE ||
      format.byteRate !== SAMPLE_RATE * 2 ||
      format.alignment !== 2 ||
      format.bits !== 16 ||
      dataSize <= 0 ||
      dataSize % 2 !== 0 ||
      dataSize > SAMPLE_RATE * 10 * 2
    ) {
      throw new Error('WHISPER_WAV_FORMAT_UNSUPPORTED');
    }

    const after = await handle.stat();

    if (
      after.size !== stat.size ||
      after.ino !== stat.ino ||
      after.mtimeMs !== stat.mtimeMs
    ) {
      throw new Error('WHISPER_AUDIO_CHANGED');
    }

    return true;
  } finally {
    await handle.close();
  }
}

function runWhisper(binary, args, options) {
  return new Promise((resolve, reject) => {
    let child;
    let timer;
    let settled = false;
    let stderr = Buffer.alloc(0);

    const finish = (error) => {
      if (settled) return;
      settled = true;

      if (timer) clearTimeout(timer);

      if (error) reject(error);
      else resolve();
    };

    try {
      child = spawn(binary, args, {
        shell: false,
        detached: process.platform !== 'win32',
        windowsHide: true,
        cwd: options.cwd,
        env: {
          PATH: process.env.PATH || '/usr/bin:/bin',
          LD_LIBRARY_PATH: options.libraryPath,
          LANG: 'C.UTF-8',
          LC_ALL: 'C.UTF-8'
        },
        stdio: ['ignore', 'ignore', 'pipe']
      });
    } catch {
      finish(new Error('WHISPER_PROCESS_START_FAILED'));
      return;
    }

    const killTree = () => {
      if (!child || child.exitCode !== null) return;

      try {
        if (process.platform !== 'win32') {
          process.kill(-child.pid, 'SIGKILL');
        } else {
          child.kill('SIGKILL');
        }
      } catch {}
    };

    timer = setTimeout(() => {
      killTree();
      finish(new Error('WHISPER_TIMEOUT'));
    }, options.timeoutMs);

    timer.unref?.();

    child.stderr.on('data', chunk => {
      const remaining = MAX_STDERR_BYTES - stderr.length;

      if (remaining > 0) {
        stderr = Buffer.concat([
          stderr,
          chunk.subarray(0, remaining)
        ]);
      }
    });

    child.once('error', () => {
      finish(new Error('WHISPER_PROCESS_START_FAILED'));
    });

    child.once('close', code => {
      if (settled) return;

      if (code !== 0) {
        finish(new Error('WHISPER_PROCESS_FAILED'));
        return;
      }

      finish();
    });
  });
}

function createLocalWhisperTranscriber(options = {}) {
  if (!isObject(options)) {
    throw new TypeError('WHISPER_OPTIONS_INVALID');
  }

  const binary = options.binary ||
    process.env.WHISPER_CLI_PATH ||
    '/data/whisper/whisper-1.8.4-linux-x64/whisper-cli';

  const model = Object.prototype.hasOwnProperty.call(
    options,
    'model'
  )
    ? options.model
    : process.env.WHISPER_MODEL_PATH;

  const libraryPath = options.libraryPath ||
    path.dirname(binary);

  const timeoutMs = Number(options.timeoutMs) ||
    DEFAULT_TIMEOUT_MS;

  let busy = false;

  async function transcribeAudioSegment(audioPath) {
    if (busy) {
      return reviewResult('WHISPER_BUSY');
    }

    if (
      !model ||
      !path.isAbsolute(model) ||
      !path.isAbsolute(binary) ||
      !path.isAbsolute(libraryPath)
    ) {
      return reviewResult('WHISPER_CONFIGURATION_MISSING');
    }

    busy = true;

    let temporaryDirectory;

    try {
      await validateWav(audioPath);

      const [binaryStat, modelStat] = await Promise.all([
        fs.lstat(binary),
        fs.lstat(model)
      ]);

      if (
        !binaryStat.isFile() ||
        binaryStat.isSymbolicLink() ||
        !modelStat.isFile() ||
        modelStat.isSymbolicLink() ||
        modelStat.size <= 0
      ) {
        return reviewResult('WHISPER_FILES_INVALID');
      }

      temporaryDirectory = await fs.mkdtemp(
        path.join(os.tmpdir(), 'lira-whisper-')
      );

      await fs.chmod(temporaryDirectory, 0o700);

      const outputPrefix = path.join(
        temporaryDirectory,
        'transcription'
      );

      const outputFile = `${outputPrefix}.txt`;

      const args = [
        '-m', model,
        '-f', audioPath,
        '-l', 'auto',
        '-t', '1',
        '-nt',
        '-np',
        '-otxt',
        '-of', outputPrefix
      ];

      await runWhisper(binary, args, {
        cwd: temporaryDirectory,
        libraryPath,
        timeoutMs
      });

      const outputStat = await fs.lstat(outputFile);

      if (
        !outputStat.isFile() ||
        outputStat.isSymbolicLink() ||
        outputStat.size > MAX_TEXT_LENGTH
      ) {
        return reviewResult('WHISPER_OUTPUT_INVALID');
      }

      const text = (
        await fs.readFile(outputFile, 'utf8')
      ).normalize('NFC').trim();

      if (text.length > MAX_TEXT_LENGTH) {
        return reviewResult('WHISPER_TEXT_LIMIT');
      }

      return {
        status: 'passed',
        text,
        categories: []
      };
    } catch (error) {
      const code = String(error.message || '');

      return reviewResult(
        code.startsWith('WHISPER_')
          ? code
          : 'WHISPER_TRANSCRIPTION_FAILED'
      );
    } finally {
      if (temporaryDirectory) {
        await fs.rm(temporaryDirectory, {
          recursive: true,
          force: true
        }).catch(() => {});
      }

      busy = false;
    }
  }

  async function transcribeSegments(files) {
    if (!Array.isArray(files) || files.length === 0) {
      return reviewResult('WHISPER_SEGMENTS_MISSING');
    }

    if (files.length > MAX_SEGMENTS) {
      return reviewResult('WHISPER_SEGMENT_LIMIT');
    }

    const texts = [];

    for (const file of files) {
      if (!isObject(file) || typeof file.path !== 'string') {
        return reviewResult('WHISPER_SEGMENT_INVALID');
      }

      const result = await transcribeAudioSegment(file.path);

      if (result.status !== 'passed') {
        return result;
      }

      if (result.text) texts.push(result.text);
    }

    return {
      status: 'passed',
      text: texts.join('\n').slice(0, MAX_TEXT_LENGTH),
      categories: []
    };
  }

  return Object.freeze({
    transcribeAudioSegment,
    transcribeSegments
  });
}

module.exports = {
  createLocalWhisperTranscriber,
  validateWav,
  MAX_SEGMENTS,
  MAX_AUDIO_BYTES,
  MAX_TEXT_LENGTH
};

