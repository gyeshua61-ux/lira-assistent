'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');

const {
  createCloudflareWhisperAnalyzer,
  MODEL,
  MAX_AUDIO_BYTES
} = require('../cloudflare-whisper');

async function createWav(size = 64) {
  const directory = await fs.mkdtemp(path.join(os.tmpdir(), 'lira-cf-whisper-'));
  const filePath = path.join(directory, 'segment.wav');
  const buffer = Buffer.alloc(size);
  buffer.write('RIFF', 0, 'ascii');
  buffer.write('WAVE', 8, 'ascii');
  await fs.writeFile(filePath, buffer);
  return {
    filePath,
    cleanup: () => fs.rm(directory, { recursive: true, force: true })
  };
}

function credentials() {
  return {
    CLOUDFLARE_ACCOUNT_ID: 'a'.repeat(32),
    CLOUDFLARE_API_TOKEN: 'test-token'
  };
}

function jsonResponse(payload, status = 200) {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => payload
  };
}

test('sin credenciales, queda en revisión y no llama a Cloudflare', async () => {
  let calls = 0;
  const analyzer = createCloudflareWhisperAnalyzer({
    env: {},
    fetch: async () => { calls += 1; throw new Error('No debe llamar'); }
  });
  const result = await analyzer.analyze('/tmp/audio.wav');
  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('CLOUDFLARE_ACCOUNT_ID_MISSING_OR_INVALID'));
  assert.equal(calls, 0);
});

test('envía WAV en Base64 al modelo oficial y nunca lo aprueba', async () => {
  const fixture = await createWav();
  let requestUrl;
  let requestOptions;
  try {
    const analyzer = createCloudflareWhisperAnalyzer({
      env: credentials(),
      fetch: async (url, options) => {
        requestUrl = String(url);
        requestOptions = options;
        return jsonResponse({ success: true, result: { text: 'voz de prueba' } });
      }
    });
    const result = await analyzer.analyze(fixture.filePath);
    assert.equal(requestUrl,
      `https://api.cloudflare.com/client/v4/accounts/${'a'.repeat(32)}/ai/run/${MODEL}`);
    assert.equal(requestOptions.method, 'POST');
    assert.equal(requestOptions.headers.Authorization, 'Bearer test-token');
    assert.equal(JSON.parse(requestOptions.body).audio,
      Buffer.from(await fs.readFile(fixture.filePath)).toString('base64'));
    assert.equal(result.status, 'review');
    assert.ok(result.categories.includes('CLOUDFLARE_ASR_ONLY_NONVERBAL_AUDIO_UNVERIFIED'));
  } finally {
    await fixture.cleanup();
  }
});

test('una transcripción vacía tampoco libera el audio', async () => {
  const fixture = await createWav();
  try {
    const analyzer = createCloudflareWhisperAnalyzer({
      env: credentials(),
      fetch: async () => jsonResponse({ success: true, result: { text: '' } })
    });
    const result = await analyzer.analyze(fixture.filePath);
    assert.equal(result.status, 'review');
    assert.ok(result.categories.includes('CLOUDFLARE_ASR_EMPTY_NONVERBAL_AUDIO_UNVERIFIED'));
  } finally {
    await fixture.cleanup();
  }
});

test('rechaza archivos que no sean WAV antes de llamar al proveedor', async () => {
  const fixture = await createWav();
  let calls = 0;
  try {
    await fs.writeFile(fixture.filePath, Buffer.from('not a wav file'));
    const analyzer = createCloudflareWhisperAnalyzer({
      env: credentials(),
      fetch: async () => { calls += 1; return jsonResponse({}); }
    });
    const result = await analyzer.analyze(fixture.filePath);
    assert.equal(result.status, 'review');
    assert.equal(calls, 0);
    assert.ok(result.categories.includes('CLOUDFLARE_AUDIO_SIZE_OR_TYPE_INVALID'));
  } finally {
    await fixture.cleanup();
  }
});

test('el límite local impide enviar archivos grandes', async () => {
  const fixture = await createWav(MAX_AUDIO_BYTES + 1);
  let calls = 0;
  try {
    const analyzer = createCloudflareWhisperAnalyzer({
      env: credentials(),
      fetch: async () => { calls += 1; return jsonResponse({}); }
    });
    const result = await analyzer.analyze(fixture.filePath);
    assert.equal(result.status, 'review');
    assert.equal(calls, 0);
    assert.ok(result.categories.includes('CLOUDFLARE_AUDIO_SIZE_OR_TYPE_INVALID'));
  } finally {
    await fixture.cleanup();
  }
});

test('la cuota agotada queda en revisión sin reintentos', async () => {
  const fixture = await createWav();
  let calls = 0;
  try {
    const analyzer = createCloudflareWhisperAnalyzer({
      env: credentials(),
      fetch: async () => { calls += 1; return jsonResponse({}, 429); }
    });
    const result = await analyzer.analyze(fixture.filePath);
    assert.equal(result.status, 'review');
    assert.equal(calls, 1);
    assert.ok(result.categories.includes('CLOUDFLARE_QUOTA_EXCEEDED'));
  } finally {
    await fixture.cleanup();
  }
});
