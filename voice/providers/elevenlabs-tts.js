'use strict';

async function synthesize({
  text,
  config
} = {}) {
  if (!config || !config.enabled) {
    throw new Error('ElevenLabs no está habilitado.');
  }

  if (!config.apiKey || !config.voiceId || !config.model) {
    throw new Error(
      'Falta la configuración necesaria de ElevenLabs.'
    );
  }

  if (typeof text !== 'string' || !text.trim()) {
    throw new Error('El texto para sintetizar está vacío.');
  }

  if (typeof fetch !== 'function') {
    throw new Error(
      'El entorno de Node.js no dispone de fetch.'
    );
  }

  const baseUrl = String(
    config.endpointBaseUrl || 'https://api.elevenlabs.io/v1'
  ).replace(/\/+$/, '');

  const voiceId = encodeURIComponent(config.voiceId);
  const outputFormat = encodeURIComponent(
    config.outputFormat || 'mp3_44100_128'
  );

  const url =
    `${baseUrl}/text-to-speech/${voiceId}` +
    `?output_format=${outputFormat}`;

  let response;

  try {
    response = await fetch(url, {
      method: 'POST',
      headers: {
        'xi-api-key': config.apiKey,
        'Content-Type': 'application/json',
        'Accept': 'audio/mpeg'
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
      signal: AbortSignal.timeout(30000)
    });
  } catch (error) {
    if (error.name === 'TimeoutError') {
      throw new Error(
        'ElevenLabs tardó demasiado en generar la voz.'
      );
    }

    throw new Error(
      'No fue posible conectar con ElevenLabs.'
    );
  }

  if (!response.ok) {
    const status = response.status;

    if (status === 401 || status === 403) {
      throw new Error(
        'ElevenLabs rechazó las credenciales configuradas.'
      );
    }

    if (status === 429) {
      throw new Error(
        'Se alcanzó el límite de solicitudes de ElevenLabs.'
      );
    }

    throw new Error(
      `ElevenLabs no pudo generar el audio. Código: ${status}.`
    );
  }

  const contentType =
    response.headers.get('content-type') || 'audio/mpeg';

  if (!contentType.toLowerCase().startsWith('audio/')) {
    throw new Error(
      'ElevenLabs devolvió un formato de respuesta inesperado.'
    );
  }

  const audioBuffer = Buffer.from(
    await response.arrayBuffer()
  );

  if (audioBuffer.length === 0) {
    throw new Error(
      'ElevenLabs devolvió un audio vacío.'
    );
  }

  if (audioBuffer.length > 15 * 1024 * 1024) {
    throw new Error(
      'El audio generado supera el tamaño permitido.'
    );
  }

  return {
    audio: audioBuffer,
    contentType
  };
}

module.exports = {
  synthesize
};
