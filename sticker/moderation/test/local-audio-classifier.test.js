'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');

const {
  createOnnxAudioClassifier,
  parseCsvLine,
  parseClassMap,
  parsePcmWavBuffer,
  CLASS_COUNT,
  SAMPLE_RATE
} = require('../local-audio-classifier');

const EXPECTED_LABELS = {
  11: 'Screaming',
  19: 'Crying, sobbing',
  22: 'Wail, moan',
  33: 'Groan',
  317: 'Police car (siren)',
  318: 'Ambulance (siren)',
  319: 'Fire engine, fire truck (siren)',
  382: 'Alarm',
  390: 'Siren',
  393: 'Smoke detector, smoke alarm',
  394: 'Fire alarm',
  420: 'Explosion',
  421: 'Gunshot, gunfire'
};

function makeClassMapCsv() {
  const lines = ['index,mid,display_name'];

  for (let index = 0; index < CLASS_COUNT; index += 1) {
    const label = EXPECTED_LABELS[index] || `Class ${index}`;
    lines.push(`${index},/m/test${index},"${label}"`);
  }

  return lines.join('\n');
}

function makeWavBuffer(samples = 1600) {
  const dataSize = samples * 2;
  const buffer = Buffer.alloc(44 + dataSize);

  buffer.write('RIFF', 0);
  buffer.writeUInt32LE(36 + dataSize, 4);
  buffer.write('WAVE', 8);

  buffer.write('fmt ', 12);
  buffer.writeUInt32LE(16, 16);
  buffer.writeUInt16LE(1, 20);
  buffer.writeUInt16LE(1, 22);
  buffer.writeUInt32LE(SAMPLE_RATE, 24);
  buffer.writeUInt32LE(SAMPLE_RATE * 2, 28);
  buffer.writeUInt16LE(2, 32);
  buffer.writeUInt16LE(16, 34);

  buffer.write('data', 36);
  buffer.writeUInt32LE(dataSize, 40);

  for (let index = 0; index < samples; index += 1) {
    buffer.writeInt16LE(
      Math.round(Math.sin(index / 10) * 12000),
      44 + index * 2
    );
  }

  return buffer;
}

async function createAudioFixture(t, options = {}) {
  const directory = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-yamnet-test-')
  );

  t.after(async () => {
    await fs.rm(directory, {
      recursive: true,
      force: true
    });
  });

  const classMapPath = path.join(
    directory,
    'yamnet_class_map.csv'
  );

  const audioPath = path.join(directory, 'audio.wav');

  await fs.writeFile(
    classMapPath,
    options.csv || makeClassMapCsv()
  );

  await fs.writeFile(
    audioPath,
    options.wav || makeWavBuffer()
  );

  return { directory, classMapPath, audioPath };
}

function makeClassifier(classMapPath, probabilities, capture = {}) {
  const session = {
    inputNames: ['waveform'],
    outputNames: ['output_0'],

    async run(input) {
      capture.input = input.waveform;

      return {
        output_0: {
          dims: [1, CLASS_COUNT],
          data: Float32Array.from(probabilities)
        }
      };
    }
  };

  class FakeTensor {
    constructor(type, data, dims) {
      this.type = type;
      this.data = data;
      this.dims = dims;
    }
  }

  return createOnnxAudioClassifier({
    classMapPath,
    loadSession: async name => {
      assert.equal(name, 'audio');
      return session;
    },
    runtime: {
      Tensor: FakeTensor
    }
  });
}

test('parseCsvLine conserva comas dentro de campos entre comillas', () => {
  assert.deepEqual(
    parseCsvLine('421,/m/test,"Gunshot, gunfire"'),
    ['421', '/m/test', 'Gunshot, gunfire']
  );
});

test('el mapa de clases valida las 521 etiquetas esperadas', () => {
  const classes = parseClassMap(makeClassMapCsv());

  assert.equal(classes.size, CLASS_COUNT);
  assert.equal(classes.get(11).displayName, 'Screaming');
  assert.equal(classes.get(421).displayName, 'Gunshot, gunfire');
});

test('el mapa de clases incompleto se rechaza', () => {
  const csv = [
    'index,mid,display_name',
    '0,/m/test,Speech'
  ].join('\n');

  assert.throws(
    () => parseClassMap(csv),
    /521 clases/
  );
});

test('el WAV se convierte a muestras float32 mono de 16 kHz', () => {
  const waveform = parsePcmWavBuffer(makeWavBuffer());

  assert.ok(waveform instanceof Float32Array);
  assert.equal(waveform.length, 1600);
  assert.ok(waveform[10] > 0);
  assert.ok(waveform[10] <= 1);
});

test('un WAV con formato incompatible se rechaza', () => {
  const wav = makeWavBuffer();

  wav.writeUInt32LE(44100, 24);
  wav.writeUInt32LE(44100 * 2, 28);

  assert.throws(
    () => parsePcmWavBuffer(wav),
    /16000 Hz/
  );
});

test('YAMNet detecta gritos y devuelve revisión, no rechazo', async t => {
  const fixture = await createAudioFixture(t);
  const scores = new Float32Array(CLASS_COUNT);

  scores[11] = 0.94;

  const capture = {};
  const classifier = makeClassifier(
    fixture.classMapPath,
    scores,
    capture
  );

  const result = await classifier.analyzeAudioSegment(
    fixture.audioPath
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('AUDIO_SCREAMING_DETECTED')
  );
  assert.equal(result.detections[0].label, 'Screaming');
  assert.ok(capture.input);
  assert.equal(capture.input.type, 'float32');
  assert.deepEqual(capture.input.dims, [1600]);
});

test('música por sí sola no activa revisión acústica', async t => {
  const fixture = await createAudioFixture(t);
  const scores = new Float32Array(CLASS_COUNT);

  scores[132] = 0.99;

  const classifier = makeClassifier(
    fixture.classMapPath,
    scores
  );

  const result = await classifier.analyzeAudioSegment(
    fixture.audioPath
  );

  assert.equal(result.status, 'passed');
  assert.deepEqual(result.categories, []);
  assert.deepEqual(result.detections, []);
});

test('una inferencia sin eventos relevantes pasa el análisis', async t => {
  const fixture = await createAudioFixture(t);
  const scores = new Float32Array(CLASS_COUNT);

  const classifier = makeClassifier(
    fixture.classMapPath,
    scores
  );

  const result = await classifier.analyzeAudioSegment(
    fixture.audioPath
  );

  assert.equal(result.status, 'passed');
  assert.deepEqual(result.categories, []);
});
