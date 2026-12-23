'use strict';

const MAX_MESSAGE_LENGTH = 10000;
const MAX_HISTORY_MESSAGES = 30;
const MAX_HISTORY_CONTENT_LENGTH = 10000;

function createVoiceService({
  config,
  speechToTextProvider,
  textToSpeechProvider,
  streamingTextToSpeechProvider,
  processInformaticaMessage,
  processGroupMessage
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

  function validateMessage(message) {
    if (typeof message !== 'string') {
      throw createServiceError('El mensaje debe ser texto.', 400);
    }

    const cleanMessage = message.trim();

    if (!cleanMessage) {
      throw createServiceError('El mensaje está vacío.', 400);
    }

    if (cleanMessage.length > MAX_MESSAGE_LENGTH) {
      throw createServiceError('El mensaje es demasiado largo.', 400);
    }

    return cleanMessage;
  }

  function validateHistory(messages) {
    if (!Array.isArray(messages)) {
      throw createServiceError('El historial no es válido.', 400);
    }

    const conversation = messages.filter(item =>
      item &&
      typeof item === 'object' &&
      ['user', 'assistant'].includes(item.role) &&
      typeof item.content === 'string'
    );

    if (conversation.length > MAX_HISTORY_MESSAGES + 1) {
      throw createServiceError(
        'El historial contiene demasiados mensajes.',
        400
      );
    }

    return conversation.map(item => {
      const content = item.content.trim();

      if (
        !content ||
        content.length > MAX_HISTORY_CONTENT_LENGTH
      ) {
        throw createServiceError(
          'Un mensaje del historial no es válido.',
          400
        );
      }

      return {
        role: item.role,
        content
      };
    });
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

  /*
   * Generación de voz progresiva para LIRA LIVE.
   *
   * El proveedor recibe el texto completo del cerebro
   * y transmite el PCM a medida que ElevenLabs lo genera.
   * No se acumula el audio completo en memoria.
   */
  async function streamSpeech({
    text,
    signal,
    onAudioChunk
  } = {}) {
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

    if (signal && signal.aborted) {
      const error = new Error(
        'La generación de voz fue cancelada.'
      );

      error.name = 'AbortError';
      throw error;
    }

    if (typeof onAudioChunk !== 'function') {
      throw createServiceError(
        'No se configuró el receptor de audio de LIRA LIVE.',
        400
      );
    }

    const provider =
      streamingTextToSpeechProvider ||
      textToSpeechProvider;

    requireProvider(
      provider,
      'streamSpeech',
      'El proveedor de voz progresiva no está configurado.'
    );

    const result = await provider.streamSpeech({
      text: normalizedText,
      config: settings,
      signal,
      onAudioChunk
    });

    if (
      !result ||
      result.sampleRate !== 24000 ||
      result.channels !== 1 ||
      result.outputFormat !== 'pcm_24000' ||
      !Number.isSafeInteger(result.bytesSent) ||
      result.bytesSent <= 0
    ) {
      throw createServiceError(
        'El proveedor no generó un flujo PCM válido para LIRA LIVE.',
        502
      );
    }

    return {
      contentType: 'audio/pcm',
      outputFormat: 'pcm_24000',
      sampleRate: 24000,
      channels: 1,
      bytesSent: result.bytesSent,
      provider: settings.provider
    };
  }
    async function completeCustomLlm({
    messages,
    user,
    area = 'informatica',
    groupId = null,
    adminOnly = false
  } = {}) {
    if (
      !user ||
      typeof user.uid !== 'string' ||
      !user.uid.trim()
    ) {
      throw createServiceError(
        'Se necesita un usuario autenticado para consultar LIRA.',
        401
      );
    }

    const conversation = validateHistory(messages);

    const lastUserIndex = conversation
      .map(item => item.role)
      .lastIndexOf('user');

    if (lastUserIndex < 0) {
      throw createServiceError(
        'No se encontró un mensaje del usuario.',
        400
      );
    }

    const message = validateMessage(
      conversation[lastUserIndex].content
    );

    let reply;

    if (area === 'informatica') {
      if (typeof processInformaticaMessage !== 'function') {
        throw createServiceError(
          'La conexión con el cerebro de LIRA todavía no está inicializada.'
        );
      }

      const history = conversation
        .slice(0, lastUserIndex)
        .slice(-MAX_HISTORY_MESSAGES);

      const result = await processInformaticaMessage(
        message,
        history,
        user
      );

      reply = typeof result === 'string'
        ? result
        : result?.reply;

    } else if (area === 'groups') {
      if (
        typeof groupId !== 'string' ||
        !groupId.trim()
      ) {
        throw createServiceError(
          'No se identificó el grupo de esta conversación.',
          400
        );
      }

      if (typeof processGroupMessage !== 'function') {
        throw createServiceError(
          'La conexión con LIRA Grupos todavía no está inicializada.'
        );
      }

      const result = await processGroupMessage({
        groupId,
        actorId: user.uid,
        message,
        adminOnly: adminOnly === true
      });

      if (!result || result.enabled !== true) {
        reply = result?.reply ||
          'LIRA no está disponible en este grupo.';
      } else {
        reply = result.reply;
      }

    } else {
      throw createServiceError(
        'El área solicitada no es válida.',
        400
      );
    }

    if (typeof reply !== 'string' || !reply.trim()) {
      throw createServiceError(
        'El cerebro de LIRA no devolvió una respuesta válida.',
        502
      );
    }

    const now = Math.floor(Date.now() / 1000);

    return {
      id: `chatcmpl-lira-${now}`,
      object: 'chat.completion',
      created: now,
      model: 'lira',
      choices: [
        {
          index: 0,
          message: {
            role: 'assistant',
            content: reply.trim()
          },
          finish_reason: 'stop'
        }
      ]
    };
  }

  /*
   * Turno completo de LIRA LIVE:
   *
   * 1. Consulta el cerebro de Informática o Grupos.
   * 2. Conserva la respuesta textual original.
   * 3. Envía esa respuesta a ElevenLabs.
   * 4. Entrega los fragmentos PCM al router conforme llegan.
   *
   * La cancelación detiene la generación de audio.
   */
  async function respondLive({
    messages,
    user,
    area = 'informatica',
    groupId = null,
    signal,
    onAudioChunk
  } = {}) {
    if (typeof onAudioChunk !== 'function') {
      throw createServiceError(
        'No se configuró el receptor de audio de LIRA LIVE.',
        400
      );
    }

    if (signal && signal.aborted) {
      const error = new Error(
        'La conversación LIVE fue cancelada.'
      );

      error.name = 'AbortError';
      throw error;
    }

    const completion = await completeCustomLlm({
      messages,
      user,
      area,
      groupId
    });

    const reply =
      completion?.choices?.[0]?.message?.content;

    if (typeof reply !== 'string' || !reply.trim()) {
      throw createServiceError(
        'LIRA no generó una respuesta válida para LIVE.',
        502
      );
    }

    if (signal && signal.aborted) {
      const error = new Error(
        'La conversación LIVE fue cancelada.'
      );

      error.name = 'AbortError';
      throw error;
    }

    const audio = await streamSpeech({
      text: reply,
      signal,
      onAudioChunk
    });

    return {
      text: reply,
      audio,
      model: 'lira'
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
    streamSpeech,
    completeCustomLlm,
    respondLive,
    getStatus
  });
}

module.exports = {
  createVoiceService
};
