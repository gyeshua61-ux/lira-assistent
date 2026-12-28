
'use strict';

const MAX_MESSAGE_LENGTH = 10000;
const MAX_HISTORY_MESSAGES = 30;
const MAX_HISTORY_CONTENT_LENGTH = 10000;
const LIVE_CONVERSATION_TYPES = ['member', 'admin'];

function createVoiceService({
  config,
  speechToTextProvider,
  textToSpeechProvider,
  streamingTextToSpeechProvider,
  processInformaticaMessage,
  processGroupMessage,
  processInformaticaMessageStream,
  processGroupMessageStream
} = {}) {
  if (!config || typeof config !== 'object') {
    throw new Error('La configuración vocal de LIRA es obligatoria.');
  }

  function createServiceError(message, statusCode = 503) {
    const error = new Error(message);
    error.statusCode = statusCode;
    return error;
  }

  function createAbortError(message) {
    const error = new Error(message);
    error.name = 'AbortError';
    return error;
  }

  function checkCancellation(signal, message) {
    if (signal?.aborted) {
      throw createAbortError(
        message || 'La conversación de LIRA fue cancelada.'
      );
    }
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

  function validateUser(user) {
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

    return user.uid.trim();
  }

  function validateConversationType(conversationType = 'member') {
    if (!LIVE_CONVERSATION_TYPES.includes(conversationType)) {
      throw createServiceError(
        'El tipo de conversación LIVE no es válido.',
        400
      );
    }

    return conversationType;
  }

  function getLastUserTurn(messages) {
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

    return {
      conversation,
      message: validateMessage(
        conversation[lastUserIndex].content
      ),
      history: conversation
        .slice(0, lastUserIndex)
        .slice(-MAX_HISTORY_MESSAGES)
    };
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

    if (
      Number.isFinite(settings.maxAudioBytes) &&
      audioBuffer.length > settings.maxAudioBytes
    ) {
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
        (
          Number.isFinite(settings.maxAudioDurationSeconds) &&
          durationSeconds > settings.maxAudioDurationSeconds
        )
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

    if (
      Number.isFinite(settings.maxTextCharacters) &&
      normalizedText.length > settings.maxTextCharacters
    ) {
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

    if (
      Number.isFinite(settings.maxTextCharacters) &&
      normalizedText.length > settings.maxTextCharacters
    ) {
      throw createServiceError(
        'El texto supera el límite permitido para la voz.',
        400
      );
    }

    checkCancellation(
      signal,
      'La generación de voz fue cancelada.'
    );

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

    checkCancellation(
      signal,
      'La generación de voz fue cancelada.'
    );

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
    conversationType = 'member',
    adminOnly,
    signal
  } = {}) {
    validateUser(user);
    checkCancellation(signal);

    const turn = getLastUserTurn(messages);
    let reply;

    if (area === 'informatica') {
      if (typeof processInformaticaMessage !== 'function') {
        throw createServiceError(
          'La conexión con el cerebro de LIRA todavía no está inicializada.'
        );
      }

      const result = await processInformaticaMessage(
        turn.message,
        turn.history,
        user,
        {
          area: 'informatica',
          signal
        }
      );

      checkCancellation(signal);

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

      const resolvedType = validateConversationType(
        adminOnly === true ? 'admin' : conversationType
      );

      const result = await processGroupMessage({
        groupId,
        actorId: user.uid,
        message: turn.message,
        adminOnly: resolvedType === 'admin'
      });

      checkCancellation(signal);

      reply = !result || result.enabled !== true
        ? result?.reply || 'LIRA no está disponible en este grupo.'
        : result.reply;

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
      choices: [{
        index: 0,
        message: {
          role: 'assistant',
          content: reply.trim()
        },
        finish_reason: 'stop'
      }]
    };
  }

  async function streamCustomLlm({
    messages,
    user,
    area = 'informatica',
    groupId = null,
    conversationType = 'member',
    signal,
    onChunk
  } = {}) {
    validateUser(user);

    if (typeof onChunk !== 'function') {
      throw createServiceError(
        'El receptor de fragmentos de LIRA no es válido.',
        400
      );
    }

    checkCancellation(signal);

    const turn = getLastUserTurn(messages);

    let streamProcessor;
    let processorArguments;
    let resolvedConversationType = 'member';

    if (area === 'informatica') {
      if (typeof processInformaticaMessageStream !== 'function') {
        throw createServiceError(
          'El streaming del cerebro de Informática todavía no está conectado.'
        );
      }

      streamProcessor = processInformaticaMessageStream;

      processorArguments = [
        turn.message,
        turn.history,
        user,
        onChunk,
        {
          signal,
          area: 'informatica'
        }
      ];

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

      resolvedConversationType =
        validateConversationType(conversationType);

      if (typeof processGroupMessageStream !== 'function') {
        throw createServiceError(
          'El streaming de LIRA Grupos todavía no está conectado.',
          503
        );
      }

      streamProcessor = processGroupMessageStream;

      processorArguments = [{
        groupId,
        actorId: user.uid,
        message: turn.message,
        history: turn.history,
        conversationType: resolvedConversationType,
        adminOnly: resolvedConversationType === 'admin',
        signal,
        onChunk
      }];

    } else {
      throw createServiceError(
        'El área solicitada no es válida.',
        400
      );
    }

    let emittedText = '';

    const guardedOnChunk = async chunk => {
      checkCancellation(signal);

      if (typeof chunk !== 'string' || !chunk) {
        return;
      }

      emittedText += chunk;

      if (emittedText.length > MAX_MESSAGE_LENGTH) {
        throw createServiceError(
          'La respuesta de LIRA supera el límite permitido.',
          502
        );
      }

      await onChunk(chunk);

      checkCancellation(signal);
    };

    if (area === 'informatica') {
      processorArguments[3] = guardedOnChunk;
    } else {
      processorArguments[0].onChunk = guardedOnChunk;
    }

    checkCancellation(signal);

    const result = await streamProcessor(...processorArguments);

    checkCancellation(signal);

    const finalText =
      typeof result === 'string'
        ? result
        : typeof result?.reply === 'string'
          ? result.reply
          : typeof result?.text === 'string'
            ? result.text
            : '';

    const normalizedText = finalText.trim();

    if (!normalizedText) {
      throw createServiceError(
        'El streaming del cerebro de LIRA no devolvió una respuesta válida.',
        502
      );
    }

    if (normalizedText.length > MAX_MESSAGE_LENGTH) {
      throw createServiceError(
        'La respuesta de LIRA supera el límite permitido.',
        502
      );
    }

    return {
      text: normalizedText,
      model: 'lira',
      streamed: emittedText.length > 0
    };
  }

  async function respondLive({
    messages,
    user,
    area = 'informatica',
    groupId = null,
    conversationType = 'member',
    signal,
    onAudioChunk
  } = {}) {
    if (typeof onAudioChunk !== 'function') {
      throw createServiceError(
        'No se configuró el receptor de audio de LIRA LIVE.',
        400
      );
    }

    checkCancellation(
      signal,
      'La conversación LIVE fue cancelada.'
    );

    const completion = await completeCustomLlm({
      messages,
      user,
      area,
      groupId,
      conversationType,
      signal
    });

    const reply =
      completion?.choices?.[0]?.message?.content;

    if (typeof reply !== 'string' || !reply.trim()) {
      throw createServiceError(
        'LIRA no generó una respuesta válida para LIVE.',
        502
      );
    }

    checkCancellation(
      signal,
      'La conversación LIVE fue cancelada.'
    );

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
      },

      live: {
        textStreaming: true,
        localAndroidTts: true,
        groupStreaming:
          typeof processGroupMessageStream === 'function'
      }
    };
  }

  return Object.freeze({
    transcribe,
    speak,
    streamSpeech,
    completeCustomLlm,
    streamCustomLlm,
    respondLive,
    getStatus
  });
}

module.exports = {
  createVoiceService
};
