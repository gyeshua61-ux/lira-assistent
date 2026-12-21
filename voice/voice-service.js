
'use strict';

function createVoiceService({
  config,
  speechToTextProvider,
  textToSpeechProvider
} = {}) {
  if (!config || typeof config !== 'object') {
    throw new Error('La configuración vocal de LIRA es obligatoria.');
  }

  function createServiceError(message, statusCode = 503) {
    const error = new Error(message);
    error.statusCode = statusCode;
    return error;
  }

  function requireProvider(provider, method, message) {
    if (!provider || typeof provider[method] !== 'function') {
      throw createServiceError(message);
    }
  }

  async function transcribe({
    audio,
    filename = 'lira-audio.webm',
    contentType = 'audio/webm',
    durationSeconds
  } = {}) {
    const settings = config.speechToText;

    if (!settings || !settings.enabled) {
      throw createServiceError(
        'La función de escucha de LIRA no está disponible.'
      );
    }

    const audioBuffer = Buffer.isBuffer(audio)
      ? audio
      : audio instanceof Uint8Array
        ? Buffer.from(audio)
        : null;

    if (!audioBuffer || audioBuffer.length === 0) {
      throw createServiceError(
        'Debes enviar un archivo de audio válido.',
        400
      );
    }

    if (audioBuffer.length > settings.maxAudioBytes) {
      throw createServiceError(
        'El archivo de audio supera el límite permitido.',
        413
      );
    }

    if (
      durationSeconds !== undefined &&
      (
        !Number.isFinite(durationSeconds) ||
        durationSeconds <= 0 ||
        durationSeconds > settings.maxAudioDurationSeconds
      )
    ) {
      throw createServiceError(
        'La duración del audio no es válida o supera el límite.',
        400
      );
    }

    if (
      typeof contentType !== 'string' ||
      !contentType.toLowerCase().startsWith('audio/')
    ) {
      throw createServiceError(
        'El formato del archivo debe ser de audio.',
        400
      );
    }

    requireProvider(
      speechToTextProvider,
      'transcribe',
      'El proveedor de escucha no está configurado.'
    );

    const result = await speechToTextProvider.transcribe({
      audio: audioBuffer,
      filename,
      contentType,
      config: settings
    });

    if (
      !result ||
      typeof result.text !== 'string' ||
      !result.text.trim()
    ) {
      throw createServiceError(
        'No se pudo reconocer el contenido del audio.',
        502
      );
    }

    return {
      text: result.text.trim(),
      provider: settings.provider
    };
  }

  async function speak(text) {
    const settings = config.textToSpeech;

    if (!settings || !settings.enabled) {
      throw createServiceError(
        'La función de voz de LIRA no está disponible.'
      );
    }

    if (typeof text !== 'string' || !text.trim()) {
      throw createServiceError(
        'El texto que LIRA debe pronunciar está vacío.',
        400
      );
    }

    const normalizedText = text.trim();

    if (normalizedText.length > settings.maxTextCharacters) {
      throw createServiceError(
        'El texto supera el límite permitido para la voz.',
        400
      );
    }

    requireProvider(
      textToSpeechProvider,
      'synthesize',
      'El proveedor de voz no está configurado.'
    );

    const result = await textToSpeechProvider.synthesize({
      text: normalizedText,
      config: settings
    });

    const audio = result && (
      Buffer.isBuffer(result.audio)
        ? result.audio
        : result.audio instanceof Uint8Array
          ? Buffer.from(result.audio)
          : null
    );

    if (!audio || audio.length === 0) {
      throw createServiceError(
        'El proveedor no generó un audio válido.',
        502
      );
    }

    return {
      audio,
      contentType:
        typeof result.contentType === 'string'
          ? result.contentType
          : 'audio/mpeg',
      provider: settings.provider
    };
  }

  function getStatus() {
    return {
      enabled: config.enabled === true,
      speechToText: {
        provider: config.speechToText?.provider || null,
        enabled: config.speechToText?.enabled === true
      },
      textToSpeech: {
        provider: config.textToSpeech?.provider || null,
        enabled: config.textToSpeech?.enabled === true
      }
    };
  }

  return Object.freeze({
    transcribe,
    speak,
    getStatus
  });
}

module.exports = {
  createVoiceService
};
