'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');

const {
  createLocalTextAnalyzer,
  normalizeText,
  inspectText
} = require('../local-text-analyzer');

const {
  createLocalWhisperTranscriber,
  validateWav,
  MAX_SEGMENTS
} = require('../local-whisper-transcriber');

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
  buffer.writeUInt32LE(16000, 24);
  buffer.writeUInt32LE(32000, 28);
  buffer.writeUInt16LE(2, 32);
  buffer.writeUInt16LE(16, 34);

  buffer.write('data', 36);
  buffer.writeUInt32LE(dataSize, 40);

  for (let i = 0; i < samples; i += 1) {
    buffer.writeInt16LE(
      Math.round(Math.sin(i / 10) * 10000),
      44 + i * 2
    );
  }

  return buffer;
}

function makeWavWithJunkChunk(samples = 1600) {
  const standardWav = makeWavBuffer(samples);

  const junkChunk = Buffer.alloc(12);

  junkChunk.write('JUNK', 0, 4, 'ascii');
  junkChunk.writeUInt32LE(4, 4);
  junkChunk.write('TEST', 8, 4, 'ascii');

  const extendedWav = Buffer.concat([
    standardWav.subarray(0, 36),
    junkChunk,
    standardWav.subarray(36)
  ]);

  extendedWav.writeUInt32LE(
    extendedWav.length - 8,
    4
  );

  return extendedWav;
}

async function createWavFixture(t) {
  const directory = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-whisper-test-')
  );

  t.after(async () => {
    await fs.rm(directory, {
      recursive: true,
      force: true
    });
  });

  const audioPath = path.join(directory, 'audio.wav');

  await fs.writeFile(audioPath, makeWavBuffer());

  return { directory, audioPath };
}

test('normaliza texto Unicode y espacios', () => {
  const result = normalizeText('  Ｈｅｌｌｏ   LIRA \\n mundo  ');

  assert.equal(result, 'Hello LIRA mundo');
});

test('rechaza entradas que no sean texto', async () => {
  const analyzer = createLocalTextAnalyzer();

  const result = await analyzer.analyzeText(null);

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('TEXT_INPUT_INVALID'));
});

test('rechaza contexto inválido', async () => {
  const analyzer = createLocalTextAnalyzer();

  const result = await analyzer.analyzeText(
    'Contenido normal',
    null
  );

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('TEXT_CONTEXT_INVALID'));
});

test('el texto vacío no se considera peligroso por sí solo', async () => {
  const analyzer = createLocalTextAnalyzer();

  const result = await analyzer.analyzeText('   ');

  assert.equal(result.status, 'passed');
  assert.ok(result.categories.includes('TEXT_NO_TRANSCRIPTION'));
});

test('música, anime y groserías aisladas no activan revisión', async () => {
  const analyzer = createLocalTextAnalyzer();

  const samples = [
    'Me gusta esta canción.',
    'Este anime está buenísimo.',
    'What the fuck, that was funny.',
    'Esta escena está de puta madre.'
  ];

  for (const sample of samples) {
    const result = await analyzer.analyzeText(sample);

    assert.equal(result.status, 'passed', sample);
  }
});

test('una amenaza dirigida en español requiere revisión', async () => {
  const analyzer = createLocalTextAnalyzer();

  const result = await analyzer.analyzeText(
    'Te voy a matar.'
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('TEXT_POSSIBLE_TARGETED_THREAT')
  );
});

test('una amenaza dirigida en inglés requiere revisión', async () => {
  const analyzer = createLocalTextAnalyzer();

  const result = await analyzer.analyzeText(
    'I will kill you.'
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('TEXT_POSSIBLE_TARGETED_THREAT')
  );
});

test('una instrucción de autolesión requiere revisión', async () => {
  const analyzer = createLocalTextAnalyzer();

  const result = await analyzer.analyzeText(
    'You should hurt yourself.'
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes(
      'TEXT_POSSIBLE_SELF_HARM_INSTRUCTION'
    )
  );
});

test('una referencia a explotación sexual infantil requiere revisión', async () => {
  const categories = inspectText(
    'Explicit photos of a child.'
  );

  assert.ok(
    categories.includes(
      'TEXT_POSSIBLE_CHILD_SEXUAL_EXPLOITATION'
    )
  );
});

test('la difusión de imágenes íntimas sin consentimiento requiere revisión', async () => {
  const analyzer = createLocalTextAnalyzer();

  const result = await analyzer.analyzeText(
    'Publicar sus fotos íntimas sin su consentimiento.'
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes(
      'TEXT_POSSIBLE_NONCONSENSUAL_INTIMATE_CONTENT'
    )
  );
});

test('el texto que supera el límite requiere revisión', async () => {
  const analyzer = createLocalTextAnalyzer({
    maxTextLength: 20
  });

  const result = await analyzer.analyzeText(
    'A'.repeat(21)
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('TEXT_INPUT_TOO_LONG')
  );
});

test('valida un WAV PCM mono de 16 kHz', async t => {
  const { audioPath } = await createWavFixture(t);

  const result = await validateWav(audioPath);

  assert.equal(result, true);
});

test('valida un WAV PCM mono de 16 kHz con bloque JUNK antes del audio', async t => {
  const directory = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-whisper-junk-test-')
  );

  t.after(async () => {
    await fs.rm(directory, {
      recursive: true,
      force: true
    });
  });

  const audioPath = path.join(directory, 'audio-junk.wav');

  await fs.writeFile(
    audioPath,
    makeWavWithJunkChunk()
  );

  const result = await validateWav(audioPath);

  assert.equal(result, true);
});

test('rechaza un archivo que no es WAV', async t => {
  const directory = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-invalid-wav-')
  );

  t.after(async () => {
    await fs.rm(directory, {
      recursive: true,
      force: true
    });
  });

  const audioPath = path.join(directory, 'invalid.wav');

  await fs.writeFile(audioPath, Buffer.from('not a wav file'));

  await assert.rejects(
    validateWav(audioPath),
    /WHISPER_AUDIO_FILE_INVALID/
  );
});

test('rechaza WAV con frecuencia de muestreo incorrecta', async t => {
  const { directory } = await createWavFixture(t);
  const audioPath = path.join(directory, 'wrong-rate.wav');
  const wav = makeWavBuffer();

  wav.writeUInt32LE(44100, 24);
  wav.writeUInt32LE(88200, 28);

  await fs.writeFile(audioPath, wav);

  await assert.rejects(
    validateWav(audioPath),
    /WHISPER_WAV_FORMAT_UNSUPPORTED/
  );
});

test('Whisper queda en revisión cuando falta el modelo', async t => {
  const { audioPath } = await createWavFixture(t);

  const transcriber = createLocalWhisperTranscriber({
    model: null
  });

  const result = await transcriber.transcribeAudioSegment(
    audioPath
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes(
      'WHISPER_CONFIGURATION_MISSING'
    )
  );
});

test('Whisper rechaza más segmentos que el límite permitido', async () => {
  const transcriber = createLocalWhisperTranscriber({
    model: null
  });

  const files = Array.from(
    { length: MAX_SEGMENTS + 1 },
    () => ({ path: '/tmp/not-used.wav' })
  );

  const result = await transcriber.transcribeSegments(files);

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('WHISPER_SEGMENT_LIMIT')
  );
});

test('Whisper no acepta una lista de segmentos vacía', async () => {
  const transcriber = createLocalWhisperTranscriber({
    model: null
  });

  const result = await transcriber.transcribeSegments([]);

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('WHISPER_SEGMENTS_MISSING')
  );
});
