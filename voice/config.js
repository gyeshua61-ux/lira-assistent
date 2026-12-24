'use strict';

const DEFAULTS = Object.freeze({
  maxAudioBytes: 20 * 1024 * 1024,
  maxAudioDurationSeconds: 300,
  maxTextCharacters: 10000
});

function readVoiceConfig(env = process.env) {
  const enabled = String(
    env.LIRA_VOICE_ENABLED || 'true'
  ).trim().toLowerCase() === 'true';

  const maxAudioBytes = positiveInteger(
    env.LIRA_VOICE_MAX_AUDIO_BYTES,
    DEFAULTS.maxAudioBytes
  );

  const maxAudioDurationSeconds = positiveInteger(
    env.LIRA_VOICE_MAX_AUDIO_SECONDS,
    DEFAULTS.maxAudioDurationSeconds
  );

  const maxTextCharacters = positiveInteger(
    env.LIRA_VOICE_MAX_TEXT_CHARACTERS,
    DEFAULTS.maxTextCharacters
  );

  return Object.freeze({
    enabled,

    // El reconocimiento de voz se ejecuta localmente
    // en Android mediante el motor Sherpa.
    speechToText: Object.freeze({
      provider: 'android',
      enabled: false,
      maxAudioBytes,
      maxAudioDurationSeconds
    }),

    // La síntesis y reproducción de voz se ejecutan
    // localmente en Android mediante Sherpa-ONNX.
    textToSpeech: Object.freeze({
      provider: 'android',
      enabled: false,
      maxTextCharacters
    })
  });
}

function positiveInteger(value, fallback) {
  if (value === undefined || value === null || value === '') {
    return fallback;
  }

  const parsed = Number(value);

  if (!Number.isSafeInteger(parsed) || parsed <= 0) {
    throw new Error(
      'La configuración de límites de voz debe ser un entero positivo.'
    );
  }

  return parsed;
}

module.exports = {
  readVoiceConfig,
  DEFAULTS
};
