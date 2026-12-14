'use strict';

const fs = require('node:fs/promises');
const path = require('node:path');

const ANALYZER_NAME = 'LIRA_CLOUDFLARE_WHISPER';
const ANALYZER_VERSION = '1.0.0';
const MODEL = '@cf/openai/whisper-large-v3-turbo';
const DEFAULT_BASE_URL = 'https://api.cloudflare.com/client/v4';
const DEFAULT_TIMEOUT_MS = 20000;
const MAX_AUDIO_BYTES = 1024 * 1024;
const ACCOUNT_ID_PATTERN = /^[a-f0-9]{32}$/i;

function reviewResult(category) {
  return { status: 'review', categories: [category] };
}

function isObject(value) {
  return Boolean(value) && typeof value === 'object' && !Array.isArray(value);
}

function isWav(buffer) {
  return Buffer.isBuffer(buffer) &&
    buffer.length >= 44 &&
    buffer.toString('ascii', 0, 4) === 'RIFF' &&
    buffer.toString('ascii', 8, 12) === 'WAVE';
}

function createCloudflareWhisperAnalyzer(options = {}) {
  const env = options.env || process.env;
  const accountId = options.accountId || env.CLOUDFLARE_ACCOUNT_ID || '';
  const apiToken = options.apiToken || env.CLOUDFLARE_API_TOKEN || '';
  const baseUrl = options.baseUrl || DEFAULT_BASE_URL;
  const fetchImpl = options.fetch || globalThis.fetch;
  const requestedTimeout = options.timeoutMs;
  const timeoutMs = Number.isSafeInteger(requestedTimeout)
    ? Math.min(Math.max(requestedTimeout, 1000), 30000)
    : DEFAULT_TIMEOUT_MS;

  async function analyze(audioPath) {
    if (typeof accountId !== 'string' || !ACCOUNT_ID_PATTERN.test(accountId)) {
      return reviewResult('CLOUDFLARE_ACCOUNT_ID_MISSING_OR_INVALID');
    }
    if (typeof apiToken !== 'string' || !apiToken.trim()) {
      return reviewResult('CLOUDFLARE_API_TOKEN_MISSING');
    }
    if (typeof fetchImpl !== 'function') {
      return reviewResult('CLOUDFLARE_FETCH_UNAVAILABLE');
    }
    if (typeof audioPath !== 'string' || !path.isAbsolute(audioPath)) {
      return reviewResult('CLOUDFLARE_AUDIO_PATH_INVALID');
    }

    let audioBuffer;
    try {
      const stat = await fs.lstat(audioPath);
      if (!stat.isFile() || stat.isSymbolicLink() || stat.size < 44 || stat.size > MAX_AUDIO_BYTES) {
        return reviewResult('CLOUDFLARE_AUDIO_SIZE_OR_TYPE_INVALID');
      }
      audioBuffer = await fs.readFile(audioPath);
      if (audioBuffer.length !== stat.size || !isWav(audioBuffer)) {
        return reviewResult('CLOUDFLARE_AUDIO_WAV_INVALID');
      }
    } catch {
      return reviewResult('CLOUDFLARE_AUDIO_READ_FAILED');
    }

    let endpoint;
    try {
      endpoint = new URL(`${String(baseUrl).replace(/\/+$/, '')}/accounts/${accountId}/ai/run/${MODEL}`);
    } catch {
      return reviewResult('CLOUDFLARE_URL_INVALID');
    }

    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    timer.unref?.();

    try {
      const response = await fetchImpl(endpoint, {
        method: 'POST',
        headers: {
          Authorization: `Bearer ${apiToken}`,
          Accept: 'application/json',
          'Content-Type': 'application/json'
        },
        body: JSON.stringify({
          audio: audioBuffer.toString('base64'),
          task: 'transcribe',
          vad_filter: true,
          condition_on_previous_text: false
        }),
        signal: controller.signal
      });

      if (!response.ok) {
        const category = response.status === 429
          ? 'CLOUDFLARE_QUOTA_EXCEEDED'
          : response.status === 401
            ? 'CLOUDFLARE_AUTH_FAILED'
            : response.status === 403
              ? 'CLOUDFLARE_PERMISSION_DENIED'
              : response.status === 413
                ? 'CLOUDFLARE_AUDIO_REJECTED_SIZE_LIMIT'
                : `CLOUDFLARE_HTTP_${response.status}`;
        return reviewResult(category);
      }

      let payload;
      try {
        payload = await response.json();
      } catch {
        return reviewResult('CLOUDFLARE_JSON_INVALID');
      }

      if (!isObject(payload) || payload.success !== true ||
          !isObject(payload.result) || typeof payload.result.text !== 'string') {
        return reviewResult('CLOUDFLARE_RESPONSE_INVALID');
      }

      // Whisper es ASR, no un clasificador de vocalizaciones no verbales.
      // Ni una transcripción válida ni una respuesta vacía pueden aprobar audio.
      return reviewResult(payload.result.text.trim()
        ? 'CLOUDFLARE_ASR_ONLY_NONVERBAL_AUDIO_UNVERIFIED'
        : 'CLOUDFLARE_ASR_EMPTY_NONVERBAL_AUDIO_UNVERIFIED');
    } catch (error) {
      return reviewResult(error?.name === 'AbortError'
        ? 'CLOUDFLARE_TIMEOUT'
        : 'CLOUDFLARE_REQUEST_FAILED');
    } finally {
      clearTimeout(timer);
    }
  }

  return Object.freeze({
    name: ANALYZER_NAME,
    version: ANALYZER_VERSION,
    model: MODEL,
    analyze
  });
}

module.exports = {
  createCloudflareWhisperAnalyzer,
  isWav,
  MODEL,
  ANALYZER_NAME,
  ANALYZER_VERSION,
  MAX_AUDIO_BYTES
};
