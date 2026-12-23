'use strict';

const DEFAULTS = Object.freeze({
  speechToTextProvider: 'groq',
  textToSpeechProvider: 'elevenlabs',
  groqModel: 'whisper-large-v3-turbo',
  elevenLabsModel: 'eleven_multilingual_v2',
  elevenLabsOutputFormat: 'mp3_44100_128',
  elevenLabsStreamingOutputFormat: 'pcm_24000',
  maxAudioBytes: 20 * 1024 * 1024,
  maxAudioDurationSeconds: 300,
  maxTextCharacters: 5000
});

function readVoiceConfig(env = process.env) {
  const speechToTextProvider = String(
    env.LIRA_STT_PROVIDER || DEFAULTS.speechToTextProvider
  ).trim().toLowerCase();

  const textToSpeechProvider = String(
    env.LIRA_TTS_PROVIDER || DEFAULTS.textToSpeechProvider
  ).trim().toLowerCase();

  if (speechToTextProvider !== 'groq') {
    throw new Error('LIRA_STT_PROVIDER debe ser groq.');
  }

  if (textToSpeechProvider !== 'elevenlabs') {
    throw new Error('LIRA_TTS_PROVIDER debe ser elevenlabs.');
  }

  const groqApiKey =
    String(env.GROQ_API_KEY || '').trim() || null;

  const elevenLabsApiKey =
    String(env.ELEVENLABS_API_KEY || '').trim() || null;

  const elevenLabsVoiceId =
    String(env.ELEVENLABS_VOICE_ID || '').trim() || null;

  const enabledByEnvironment =
    String(env.LIRA_VOICE_ENABLED || 'true')
      .trim()
      .toLowerCase() === 'true';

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
    enabled: enabledByEnvironment &&
      Boolean(groqApiKey) &&
      Boolean(elevenLabsApiKey) &&
      Boolean(elevenLabsVoiceId),

    speechToText: Object.freeze({
      provider: speechToTextProvider,
      enabled: enabledByEnvironment && Boolean(groqApiKey),
      apiKey: groqApiKey,
      model: String(
        env.GROQ_WHISPER_MODEL || DEFAULTS.groqModel
      ).trim(),
      endpoint:
        'https://api.groq.com/openai/v1/audio/transcriptions',
      maxAudioBytes,
      maxAudioDurationSeconds
    }),

    textToSpeech: Object.freeze({
      provider: textToSpeechProvider,
      enabled: enabledByEnvironment &&
        Boolean(elevenLabsApiKey) &&
        Boolean(elevenLabsVoiceId),
      apiKey: elevenLabsApiKey,
      voiceId: elevenLabsVoiceId,
      model: String(
        env.ELEVENLABS_MODEL_ID || DEFAULTS.elevenLabsModel
      ).trim(),

      // Formato de la voz tradicional.
      outputFormat: String(
        env.ELEVENLABS_OUTPUT_FORMAT ||
        DEFAULTS.elevenLabsOutputFormat
      ).trim(),

      // Formato fijo del flujo de LIRA LIVE.
      // Android reproduce PCM16 mono a 24 kHz.
      streamingOutputFormat:
        DEFAULTS.elevenLabsStreamingOutputFormat,

      streamingSampleRate: 24000,
      streamingChannels: 1,

      endpointBaseUrl: 'https://api.elevenlabs.io/v1',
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
