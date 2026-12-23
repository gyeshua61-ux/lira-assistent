'use strict';

const MAX_AUDIO_BYTES = 15 * 1024 * 1024;
const REQUEST_TIMEOUT_MS = 60000;
const OUTPUT_FORMAT = 'pcm_24000';

function createProviderError(message, statusCode = 502) {
  const error = new Error(message);
  error.statusCode = statusCode;
  return error;
}

function createAbortError() {
  const error = new Error(
    'La generación de voz fue cancelada.'
  );

  error.name = 'AbortError';

  return error;
}

function resolveRequestError(error, signal, timeoutSignal) {
  if (signal && signal.aborted) {
    return createAbortError();
  }

  if (
    timeoutSignal &&
    timeoutSignal.aborted
  ) {
    return createProviderError(
      'ElevenLabs tardó demasiado en generar la voz.',
      504
    );
  }

  if (error && error.name === 'TimeoutError') {
    return createProviderError(
      'ElevenLabs tardó demasiado en generar la voz.',
      504
    );
  }

  return createProviderError(
    'No fue posible conectar con ElevenLabs.'
  );
}

async function streamSpeech({
  text,
  config,
  signal,
  onAudioChunk
} = {}) {
  if (!config || !config.enabled) {
    throw createProviderError(
      'ElevenLabs no está habilitado.',
      503
    );
  }

  if (
    !config.apiKey ||
    !config.voiceId ||
    !config.model
  ) {
    throw createProviderError(
      'Falta la configuración necesaria de ElevenLabs.',
      503
    );
  }

  if (
    typeof text !== 'string' ||
    !text.trim()
  ) {
    throw createProviderError(
      'El texto para sintetizar está vacío.',
      400
    );
  }

  if (
    typeof onAudioChunk !== 'function'
  ) {
    throw createProviderError(
      'No se configuró el receptor de fragmentos de audio.',
      400
    );
  }

  if (signal && signal.aborted) {
    throw createAbortError();
  }

  if (typeof fetch !== 'function') {
    throw createProviderError(
      'El entorno de Node.js no dispone de fetch.',
      503
    );
  }

  if (
    typeof AbortSignal.timeout !== 'function' ||
    typeof AbortSignal.any !== 'function'
  ) {
    throw createProviderError(
      'El entorno de Node.js no admite la cancelación necesaria para LIRA LIVE.',
      503
    );
  }

  const baseUrl = String(
    config.endpointBaseUrl ||
      'https://api.elevenlabs.io/v1'
  ).replace(/\/+$/, '');

  const voiceId = encodeURIComponent(
    String(config.voiceId).trim()
  );

  const url =
    `${baseUrl}/text-to-speech/${voiceId}/stream`;

  const requestUrl = new URL(url);

  /*
   * LIRA LIVE reproduce PCM16 mono a 24 kHz.
   * No se utiliza MP3 ni se envía audio comprimido
   * al reproductor PCM de Android.
   */
  requestUrl.searchParams.set(
    'output_format',
    OUTPUT_FORMAT
  );

  const timeoutSignal = AbortSignal.timeout(
    REQUEST_TIMEOUT_MS
  );

  const requestSignal = signal
    ? AbortSignal.any([
        signal,
        timeoutSignal
      ])
    : timeoutSignal;

  let response;

  try {
    response = await fetch(requestUrl, {
      method: 'POST',

      headers: {
        'xi-api-key': config.apiKey,
        'Content-Type': 'application/json',
        Accept: 'audio/pcm'
      },

      body: JSON.stringify({
        text: text.trim(),
        model_id: config.model,

        voice_settings: {
          stability: 0.5,
          similarity_boost: 0.75,
          style: 0.3,
          use_speaker_boost: true
        }
      }),

      signal: requestSignal
    });
  } catch (error) {
    throw resolveRequestError(
      error,
      signal,
      timeoutSignal
    );
  }

  if (!response.ok) {
    const status = response.status;

    if (status === 401 || status === 403) {
      throw createProviderError(
        'ElevenLabs rechazó las credenciales configuradas.',
        502
      );
    }

    if (status === 404) {
      throw createProviderError(
        'No se encontró la voz configurada en ElevenLabs.',
        502
      );
    }

    if (status === 422) {
      throw createProviderError(
        'ElevenLabs rechazó los parámetros de generación de voz.',
        502
      );
    }

    if (status === 429) {
      throw createProviderError(
        'Se alcanzó el límite de solicitudes de ElevenLabs.',
        503
      );
    }

    throw createProviderError(
      `ElevenLabs no pudo generar el audio. Código: ${status}.`
    );
  }

  const contentType = (
    response.headers.get('content-type') || ''
  ).toLowerCase();

  if (
    !contentType.startsWith('audio/') &&
    !contentType.startsWith('application/octet-stream')
  ) {
    throw createProviderError(
      'ElevenLabs devolvió un formato de audio inesperado.'
    );
  }

  const declaredLength = Number(
    response.headers.get('content-length')
  );

  if (
    Number.isFinite(declaredLength) &&
    declaredLength > MAX_AUDIO_BYTES
  ) {
    throw createProviderError(
      'El audio generado supera el tamaño permitido.',
      413
    );
  }

  if (!response.body) {
    throw createProviderError(
      'ElevenLabs no devolvió un flujo de audio.'
    );
  }

  let totalBytes = 0;

  try {
    for await (const receivedChunk of response.body) {
      if (signal && signal.aborted) {
        throw createAbortError();
      }

      const chunk = Buffer.from(receivedChunk);

      if (chunk.length === 0) {
        continue;
      }

      totalBytes += chunk.length;

      if (totalBytes > MAX_AUDIO_BYTES) {
        throw createProviderError(
          'El audio generado supera el tamaño permitido.',
          413
        );
      }

      /*
       * Esperar al receptor permite aplicar
       * contrapresión y evita acumular todo el audio
       * en memoria antes de enviarlo a Android.
       */
      await onAudioChunk(chunk);
    }
  } catch (error) {
    if (
      error &&
      (
        error.name === 'AbortError' ||
        Number.isInteger(error.statusCode)
      )
    ) {
      throw error;
    }

    throw resolveRequestError(
      error,
      signal,
      timeoutSignal
    );
  }

  if (totalBytes === 0) {
    throw createProviderError(
      'ElevenLabs devolvió un audio vacío.'
    );
  }

  return {
    contentType: 'audio/pcm',
    outputFormat: OUTPUT_FORMAT,
    sampleRate: 24000,
    channels: 1,
    bytesSent: totalBytes
  };
}

module.exports = {
  streamSpeech
};
