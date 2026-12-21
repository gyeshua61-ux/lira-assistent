'use strict';

async function transcribe({
  audio,
  filename = 'lira-audio.webm',
  contentType = 'audio/webm',
  config
} = {}) {
  if (!config || !config.enabled) {
    throw new Error('Groq Whisper no está habilitado.');
  }

  if (!config.apiKey || !config.endpoint || !config.model) {
    throw new Error(
      'Falta la configuración necesaria de Groq Whisper.'
    );
  }

  if (!Buffer.isBuffer(audio) || audio.length === 0) {
    throw new Error('El audio enviado no es válido.');
  }

  if (typeof fetch !== 'function' || typeof FormData !== 'function') {
    throw new Error(
      'El entorno de Node.js no admite las funciones necesarias para enviar audio.'
    );
  }

  const form = new FormData();

  const audioBlob = new Blob(
    [audio],
    { type: contentType }
  );

  form.append('file', audioBlob, filename);
  form.append('model', config.model);
  form.append('response_format', 'json');
  form.append('language', 'es');

  let response;

  try {
    response = await fetch(config.endpoint, {
      method: 'POST',
      headers: {
        Authorization: `Bearer ${config.apiKey}`
      },
      body: form,
      signal: AbortSignal.timeout(60000)
    });
  } catch (error) {
    if (error.name === 'TimeoutError') {
      throw new Error(
        'Groq Whisper tardó demasiado en transcribir el audio.'
      );
    }

    throw new Error(
      'No fue posible conectar con Groq Whisper.'
    );
  }

  if (!response.ok) {
    const status = response.status;

    if (status === 401 || status === 403) {
      throw new Error(
        'Groq rechazó las credenciales configuradas.'
      );
    }

    if (status === 429) {
      throw new Error(
        'Se alcanzó el límite de solicitudes de Groq.'
      );
    }

    throw new Error(
      `Groq Whisper no pudo transcribir el audio. Código: ${status}.`
    );
  }

  let result;

  try {
    result = await response.json();
  } catch {
    throw new Error(
      'Groq Whisper devolvió una respuesta inválida.'
    );
  }

  if (
    !result ||
    typeof result.text !== 'string' ||
    !result.text.trim()
  ) {
    throw new Error(
      'Groq Whisper no reconoció palabras en el audio.'
    );
  }

  return {
    text: result.text.trim()
  };
}

module.exports = {
  transcribe
};
