'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');

const {
  loadModelSession,
  getModelDirectory
} = require('./models/model-loader');

const SAMPLE_RATE = 16000;
const MAX_DURATION_SECONDS = 10;
const MAX_SAMPLES = SAMPLE_RATE * MAX_DURATION_SECONDS;
const MAX_AUDIO_BYTES = 1024 * 1024;
const CLASS_COUNT = 521;
const INPUT_NAME = 'waveform';
const OUTPUT_NAME = 'output_0';
const DEFAULT_REVIEW_THRESHOLD = 0.85;

// Estas clases generan revisión, no rechazo automático.
const REVIEW_CLASS_RULES = Object.freeze([
  { index: 11, category: 'AUDIO_SCREAMING_DETECTED', label: /^screaming$/i },
  { index: 19, category: 'AUDIO_CRYING_DETECTED', label: /^crying,\s*sobbing$/i },
  { index: 22, category: 'AUDIO_WAIL_OR_MOAN_DETECTED', label: /^wail,\s*moan$/i },
  { index: 33, category: 'AUDIO_GROAN_DETECTED', label: /^groan$/i },
  { index: 317, category: 'AUDIO_SIREN_DETECTED', label: /^police car\s*\(siren\)$/i },
  { index: 318, category: 'AUDIO_SIREN_DETECTED', label: /^ambulance\s*\(siren\)$/i },
  { index: 319, category: 'AUDIO_SIREN_DETECTED', label: /^fire engine,\s*fire truck\s*\(siren\)$/i },
  { index: 382, category: 'AUDIO_ALARM_DETECTED', label: /^alarm$/i },
  { index: 390, category: 'AUDIO_SIREN_DETECTED', label: /^siren$/i },
  { index: 393, category: 'AUDIO_SMOKE_ALARM_DETECTED', label: /^smoke detector,\s*smoke alarm$/i },
  { index: 394, category: 'AUDIO_FIRE_ALARM_DETECTED', label: /^fire alarm$/i },
  { index: 420, category: 'AUDIO_EXPLOSION_SOUND_DETECTED', label: /^explosion$/i },
  { index: 421, category: 'AUDIO_GUNFIRE_SOUND_DETECTED', label: /^gunshot,\s*gunfire$/i }
]);

function parseCsvLine(line) {
  const fields = [];
  let field = '';
  let quoted = false;

  for (let index = 0; index < line.length; index += 1) {
    const character = line[index];

    if (character === '"') {
      if (quoted && line[index + 1] === '"') {
        field += '"';
        index += 1;
      } else {
        quoted = !quoted;
      }
    } else if (character === ',' && !quoted) {
      fields.push(field.trim());
      field = '';
    } else {
      field += character;
    }
  }

  if (quoted) {
    throw new Error('El CSV de clases contiene comillas sin cerrar.');
  }

  fields.push(field.trim());
  return fields;
}

function parseClassMap(csv) {
  if (typeof csv !== 'string' || !csv.trim()) {
    throw new Error('El mapa de clases de YAMNet está vacío.');
  }

  const lines = csv.replace(/^\uFEFF/, '').split(/\r?\n/)
    .filter(line => line.trim());
  const header = parseCsvLine(lines.shift() || '')
    .map(value => value.toLowerCase());

  if (
    header.length < 3 ||
    header[0] !== 'index' ||
    header[1] !== 'mid' ||
    header[2] !== 'display_name'
  ) {
    throw new Error('La cabecera del mapa de clases de YAMNet no coincide.');
  }

  const classes = new Map();

  for (const line of lines) {
    const fields = parseCsvLine(line);
    const index = Number(fields[0]);
    const mid = fields[1];
    const displayName = fields[2];

    if (
      !Number.isInteger(index) ||
      index < 0 ||
      index >= CLASS_COUNT ||
      !mid ||
      !displayName ||
      classes.has(index)
    ) {
      throw new Error('El mapa de clases de YAMNet contiene una fila inválida.');
    }

    classes.set(index, { mid, displayName });
  }

  if (classes.size !== CLASS_COUNT) {
    throw new Error(
      `El mapa de clases debe contener ${CLASS_COUNT} clases; contiene ${classes.size}.`
    );
  }

  for (let index = 0; index < CLASS_COUNT; index += 1) {
    if (!classes.has(index)) {
      throw new Error(`Falta la clase ${index} en el mapa de YAMNet.`);
    }
  }

  for (const rule of REVIEW_CLASS_RULES) {
    const item = classes.get(rule.index);

    if (!item || !rule.label.test(item.displayName)) {
      throw new Error(
        `La clase ${rule.index} no coincide con la etiqueta esperada de YAMNet.`
      );
    }
  }

  return classes;
}

function parsePcmWavBuffer(buffer) {
  if (
    !Buffer.isBuffer(buffer) ||
    buffer.length < 44 ||
    buffer.toString('ascii', 0, 4) !== 'RIFF' ||
    buffer.toString('ascii', 8, 12) !== 'WAVE'
  ) {
    throw new Error('El audio no es un archivo WAV RIFF válido.');
  }

  const riffEnd = buffer.readUInt32LE(4) + 8;

  if (riffEnd < 12 || riffEnd > buffer.length) {
    throw new Error('El tamaño RIFF del WAV no es válido.');
  }

  let format = null;
  let audioData = null;
  let offset = 12;

  while (offset + 8 <= riffEnd) {
    const chunkId = buffer.toString('ascii', offset, offset + 4);
    const chunkSize = buffer.readUInt32LE(offset + 4);
    const chunkStart = offset + 8;
    const chunkEnd = chunkStart + chunkSize;

    if (chunkEnd > riffEnd) {
      throw new Error('Un bloque del WAV excede el tamaño RIFF.');
    }

    if (chunkId === 'fmt ') {
      if (chunkSize < 16) {
        throw new Error('El bloque fmt del WAV está incompleto.');
      }

      format = {
        audioFormat: buffer.readUInt16LE(chunkStart),
        channels: buffer.readUInt16LE(chunkStart + 2),
        sampleRate: buffer.readUInt32LE(chunkStart + 4),
        byteRate: buffer.readUInt32LE(chunkStart + 8),
        blockAlign: buffer.readUInt16LE(chunkStart + 12),
        bitsPerSample: buffer.readUInt16LE(chunkStart + 14)
      };
    } else if (chunkId === 'data' && audioData === null) {
      audioData = buffer.subarray(chunkStart, chunkEnd);
    }

    offset = chunkEnd + (chunkSize % 2);
  }

  if (!format || !audioData) {
    throw new Error('El WAV debe contener bloques fmt y data.');
  }

  if (
    format.audioFormat !== 1 ||
    format.channels !== 1 ||
    format.sampleRate !== SAMPLE_RATE ||
    format.byteRate !== SAMPLE_RATE * 2 ||
    format.blockAlign !== 2 ||
    format.bitsPerSample !== 16
  ) {
    throw new Error(
      'El WAV debe ser PCM16, mono y de 16000 Hz para YAMNet.'
    );
  }

  if (
    audioData.length === 0 ||
    audioData.length % 2 !== 0 ||
    audioData.length / 2 > MAX_SAMPLES
  ) {
    throw new Error('La duración o el tamaño del audio WAV no es válido.');
  }

  const sampleCount = audioData.length / 2;
    const waveform = new Float32Array(sampleCount);

  for (let index = 0; index < sampleCount; index += 1) {
    waveform[index] = audioData.readInt16LE(index * 2) / 32768;
  }

  return waveform;
}

async function readAudioWaveform(audioPath) {
  if (typeof audioPath !== 'string' || !path.isAbsolute(audioPath)) {
    throw new Error('La ruta del audio no es válida.');
  }

  const stat = await fs.lstat(audioPath);

  if (
    !stat.isFile() ||
    stat.isSymbolicLink() ||
    stat.size <= 0 ||
    stat.size > MAX_AUDIO_BYTES
  ) {
    throw new Error('El archivo WAV no es válido o excede el límite.');
  }

  return parsePcmWavBuffer(await fs.readFile(audioPath));
}

function validateReviewThreshold(value) {
  if (value === undefined) return DEFAULT_REVIEW_THRESHOLD;

  const threshold = Number(value);

  if (!Number.isFinite(threshold) || threshold < 0.5 || threshold > 1) {
    throw new RangeError('reviewThreshold debe estar entre 0.5 y 1.');
  }

  return threshold;
}

function createOnnxAudioClassifier(options = {}) {
  if (!options || typeof options !== 'object' || Array.isArray(options)) {
    throw new TypeError('La configuración del clasificador de audio no es válida.');
  }

  const loadSession = options.loadSession || loadModelSession;
  const runtime = options.runtime || require('onnxruntime-node');
  const classMapPath = options.classMapPath ||
    path.join(getModelDirectory(), 'yamnet_class_map.csv');
  const reviewThreshold = validateReviewThreshold(options.reviewThreshold);

  if (typeof loadSession !== 'function' || typeof runtime.Tensor !== 'function') {
    throw new TypeError('ONNX Runtime no está disponible para YAMNet.');
  }

  let classMapPromise = null;

  async function getClassMap() {
    if (!classMapPromise) {
      classMapPromise = fs.readFile(classMapPath, 'utf8')
        .then(parseClassMap)
        .catch(error => {
          classMapPromise = null;
          throw error;
        });
    }

    return classMapPromise;
  }

  async function analyzeAudioSegment(audioPath) {
    const [waveform, classMap, session] = await Promise.all([
      readAudioWaveform(audioPath),
      getClassMap(),
      loadSession('audio')
    ]);

    if (
      !Array.isArray(session.inputNames) ||
      !session.inputNames.includes(INPUT_NAME) ||
      !Array.isArray(session.outputNames) ||
      !session.outputNames.includes(OUTPUT_NAME)
    ) {
      throw new Error('El contrato de entradas o salidas de YAMNet no coincide.');
    }

    const tensor = new runtime.Tensor(
      'float32',
      waveform,
      [waveform.length]
    );

    const outputs = await session.run({
      [INPUT_NAME]: tensor
    });

    const scores = outputs?.[OUTPUT_NAME];

    if (
      !scores ||
      !scores.dims ||
      !scores.data ||
      scores.dims.length !== 2 ||
      Number(scores.dims[0]) < 1 ||
      Number(scores.dims[1]) !== CLASS_COUNT ||
      scores.data.length !== Number(scores.dims[0]) * CLASS_COUNT
    ) {
      throw new Error('La salida de puntuaciones de YAMNet no es válida.');
    }

    const frameCount = Number(scores.dims[0]);
    const maximumScores = new Float32Array(CLASS_COUNT);

    for (let frame = 0; frame < frameCount; frame += 1) {
      const frameOffset = frame * CLASS_COUNT;

      for (let classIndex = 0; classIndex < CLASS_COUNT; classIndex += 1) {
        const score = Number(scores.data[frameOffset + classIndex]);

        if (!Number.isFinite(score) || score < 0 || score > 1) {
          throw new Error('YAMNet devolvió una puntuación fuera de rango.');
        }

        if (score > maximumScores[classIndex]) {
          maximumScores[classIndex] = score;
        }
      }
    }

    const detections = [];

    for (const rule of REVIEW_CLASS_RULES) {
      const classInfo = classMap.get(rule.index);
      const confidence = maximumScores[rule.index];

      if (confidence >= reviewThreshold) {
        detections.push({
          category: rule.category,
          label: classInfo.displayName,
          confidence
        });
      }
    }

    const categories = [...new Set(
      detections.map(item => item.category)
    )];

    return {
      status: categories.length > 0 ? 'review' : 'passed',
      categories,
      detections
    };
  }

  return Object.freeze({
    analyzeAudioSegment
  });
}

module.exports = {
  createOnnxAudioClassifier,
  parseCsvLine,
  parseClassMap,
  parsePcmWavBuffer,
  REVIEW_CLASS_RULES,
  SAMPLE_RATE,
  CLASS_COUNT,
  DEFAULT_REVIEW_THRESHOLD
};
