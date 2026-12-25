'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const {
  createVoiceService
} = require('../voice/voice-service');

function createTestConfig(overrides = {}) {
  return {
    enabled: true,

    speechToText: {
      provider: 'groq',
      enabled: true,
      maxAudioBytes: 1024,
      maxAudioDurationSeconds: 60,
      ...overrides.speechToText
    },

    textToSpeech: {
      provider: 'elevenlabs',
      enabled: true,
      maxTextCharacters: 10000,
      ...overrides.textToSpeech
    }
  };
}

function createBasicProviders() {
  return {
    speechToTextProvider: {
      async transcribe() {
        return {
          text: 'Hola LIRA'
        };
      }
    },

    textToSpeechProvider: {
      async synthesize() {
        return {
          audio: Buffer.from('audio')
        };
      }
    }
  };
}

function createStreamingProvider(overrides = {}) {
  return {
    async streamSpeech({
      text,
      config,
      signal,
      onAudioChunk
    }) {
      if (overrides.beforeStream) {
        await overrides.beforeStream({
          text,
          config,
          signal
        });
      }

      if (signal?.aborted) {
        const error = new Error('Cancelado');
        error.name = 'AbortError';
        throw error;
      }

      const chunks = [
        Buffer.from([1, 2, 3, 4]),
        Buffer.from([5, 6, 7, 8])
      ];

      let bytesSent = 0;

      for (const chunk of chunks) {
        if (signal?.aborted) {
          const error = new Error('Cancelado');
          error.name = 'AbortError';
          throw error;
        }

        await onAudioChunk(chunk);
        bytesSent += chunk.length;
      }

      if (overrides.result) {
        return overrides.result;
      }

      return {
        contentType: 'audio/pcm',
        outputFormat: 'pcm_24000',
        sampleRate: 24000,
        channels: 1,
        bytesSent
      };
    }
  };
}

function createService(overrides = {}) {
  const providers = createBasicProviders();

  return createVoiceService({
    config: createTestConfig(),
    ...providers,
    ...overrides
  });
}

test('transcribe devuelve el texto reconocido', async () => {
  const service = createService();

  const result = await service.transcribe({
    audio: Buffer.from('audio'),
    filename: 'prueba.webm',
    contentType: 'audio/webm',
    durationSeconds: 5
  });

  assert.deepEqual(result, {
    text: 'Hola LIRA',
    provider: 'groq'
  });
});

test('transcribe rechaza un audio vacío', async () => {
  const service = createService();

  await assert.rejects(
    service.transcribe({
      audio: Buffer.alloc(0)
    }),
    {
      statusCode: 400
    }
  );
});

test('transcribe rechaza audio que supera el límite', async () => {
  const service = createService();

  await assert.rejects(
    service.transcribe({
      audio: Buffer.alloc(1025),
      contentType: 'audio/webm'
    }),
    {
      statusCode: 413
    }
  );
});

test('transcribe rechaza formatos que no son audio', async () => {
  const service = createService();

  await assert.rejects(
    service.transcribe({
      audio: Buffer.from('contenido'),
      contentType: 'text/plain'
    }),
    {
      statusCode: 400
    }
  );
});

test('speak devuelve el audio generado', async () => {
  const expectedAudio = Buffer.from('audio de LIRA');

  const service = createService({
    textToSpeechProvider: {
      async synthesize({ text }) {
        assert.equal(text, 'Hola, estoy aquí.');

        return {
          audio: expectedAudio,
          contentType: 'audio/mpeg'
        };
      }
    }
  });

  const result = await service.speak('Hola, estoy aquí.');

  assert.deepEqual(result.audio, expectedAudio);
  assert.equal(result.contentType, 'audio/mpeg');
  assert.equal(result.provider, 'elevenlabs');
});

test('speak rechaza textos que superan el límite', async () => {
  const service = createService();

  await assert.rejects(
    service.speak('A'.repeat(10001)),
    {
      statusCode: 400
    }
  );
});

test('speak rechaza una respuesta de audio vacía', async () => {
  const service = createService({
    textToSpeechProvider: {
      async synthesize() {
        return {
          audio: Buffer.alloc(0)
        };
      }
    }
  });

  await assert.rejects(
    service.speak('Hola LIRA'),
    {
      statusCode: 502
    }
  );
});

test('streamSpeech transmite PCM mono a 24 kHz', async () => {
  const receivedChunks = [];
  let receivedText = null;
  let receivedConfig = null;

  const service = createService({
    streamingTextToSpeechProvider: {
      async streamSpeech(args) {
        receivedText = args.text;
        receivedConfig = args.config;

        await args.onAudioChunk(Buffer.from([1, 2, 3, 4]));
        await args.onAudioChunk(Buffer.from([5, 6, 7, 8]));

        return {
          sampleRate: 24000,
          channels: 1,
          outputFormat: 'pcm_24000',
          bytesSent: 8
        };
      }
    }
  });

  const result = await service.streamSpeech({
    text: '  Hola, soy LIRA.  ',
    onAudioChunk: async chunk => {
      receivedChunks.push(Buffer.from(chunk));
    }
  });

  assert.equal(receivedText, 'Hola, soy LIRA.');
  assert.equal(receivedConfig.provider, 'elevenlabs');
  assert.equal(receivedChunks.length, 2);

  assert.deepEqual(
    Buffer.concat(receivedChunks),
    Buffer.from([1, 2, 3, 4, 5, 6, 7, 8])
  );

  assert.deepEqual(result, {
    contentType: 'audio/pcm',
    outputFormat: 'pcm_24000',
    sampleRate: 24000,
    channels: 1,
    bytesSent: 8,
    provider: 'elevenlabs'
  });
});

test('streamSpeech utiliza el proveedor progresivo configurado', async () => {
  let streamingProviderCalled = false;
  let fallbackProviderCalled = false;

  const service = createService({
    streamingTextToSpeechProvider: {
      async streamSpeech({ onAudioChunk }) {
        streamingProviderCalled = true;

        await onAudioChunk(Buffer.from([1, 2]));

        return {
          sampleRate: 24000,
          channels: 1,
          outputFormat: 'pcm_24000',
          bytesSent: 2
        };
      }
    },

    textToSpeechProvider: {
      async streamSpeech() {
        fallbackProviderCalled = true;

        return {
          sampleRate: 24000,
          channels: 1,
          outputFormat: 'pcm_24000',
          bytesSent: 2
        };
      },

      async synthesize() {
        return {
          audio: Buffer.from('audio')
        };
      }
    }
  });

  await service.streamSpeech({
    text: 'Hola',
    onAudioChunk() {}
  });

  assert.equal(streamingProviderCalled, true);
  assert.equal(fallbackProviderCalled, false);
});

test('streamSpeech utiliza el proveedor alternativo si no hay uno dedicado', async () => {
  let providerCalled = false;

  const service = createService({
    textToSpeechProvider: {
      async synthesize() {
        return {
          audio: Buffer.from('audio')
        };
      },

      async streamSpeech({ onAudioChunk }) {
        providerCalled = true;

        await onAudioChunk(Buffer.from([1, 2]));

        return {
          sampleRate: 24000,
          channels: 1,
          outputFormat: 'pcm_24000',
          bytesSent: 2
        };
      }
    }
  });

  await service.streamSpeech({
    text: 'Hola',
    onAudioChunk() {}
  });

  assert.equal(providerCalled, true);
});

test('streamSpeech rechaza una función de voz deshabilitada', async () => {
  const service = createService({
    config: createTestConfig({
      textToSpeech: {
        enabled: false
      }
    }),
    streamingTextToSpeechProvider: createStreamingProvider()
  });

  await assert.rejects(
    service.streamSpeech({
      text: 'Hola',
      onAudioChunk() {}
    }),
    {
      statusCode: 503
    }
  );
});

test('streamSpeech rechaza texto vacío', async () => {
  const service = createService({
    streamingTextToSpeechProvider: createStreamingProvider()
  });

  await assert.rejects(
    service.streamSpeech({
      text: '   ',
      onAudioChunk() {}
    }),
    {
      statusCode: 400
    }
  );
});

test('streamSpeech rechaza texto demasiado largo', async () => {
  const service = createService({
    streamingTextToSpeechProvider: createStreamingProvider()
  });

  await assert.rejects(
    service.streamSpeech({
      text: 'A'.repeat(10001),
      onAudioChunk() {}
    }),
    {
      statusCode: 400
    }
  );
});

test('streamSpeech exige un receptor de audio', async () => {
  const service = createService({
    streamingTextToSpeechProvider: createStreamingProvider()
  });

  await assert.rejects(
    service.streamSpeech({
      text: 'Hola'
    }),
    {
      statusCode: 400
    }
  );
});

test('streamSpeech rechaza una solicitud cancelada', async () => {
  const controller = new AbortController();
  controller.abort();

  const service = createService({
    streamingTextToSpeechProvider: createStreamingProvider()
  });

  await assert.rejects(
    service.streamSpeech({
      text: 'Hola',
      signal: controller.signal,
      onAudioChunk() {}
    }),
    {
      name: 'AbortError'
    }
  );
});

test('streamSpeech rechaza metadatos PCM incorrectos', async () => {
  const service = createService({
    streamingTextToSpeechProvider: createStreamingProvider({
      result: {
        sampleRate: 16000,
        channels: 2,
        outputFormat: 'mp3',
        bytesSent: 100
      }
    })
  });

  await assert.rejects(
    service.streamSpeech({
      text: 'Hola',
      onAudioChunk() {}
    }),
    {
      statusCode: 502
    }
  );
});

test('streamSpeech rechaza un flujo sin bytes', async () => {
  const service = createService({
    streamingTextToSpeechProvider: createStreamingProvider({
      result: {
        sampleRate: 24000,
        channels: 1,
        outputFormat: 'pcm_24000',
        bytesSent: 0
      }
    })
  });

  await assert.rejects(
    service.streamSpeech({
      text: 'Hola',
      onAudioChunk() {}
    }),
    {
      statusCode: 502
    }
  );
});

test('completeCustomLlm conecta con el cerebro de Informática', async () => {
  let receivedMessage = null;
  let receivedHistory = null;
  let receivedUser = null;

  const service = createService({
    processInformaticaMessage: async (message, history, user) => {
      receivedMessage = message;
      receivedHistory = history;
      receivedUser = user;

      return {
        reply: 'Respuesta desde Informática.'
      };
    }
  });

  const user = {
    uid: 'usuario-123'
  };

  const result = await service.completeCustomLlm({
    user,
    area: 'informatica',
    messages: [
      {
        role: 'user',
        content: 'Hola'
      }
    ]
  });

  assert.equal(receivedMessage, 'Hola');
  assert.deepEqual(receivedHistory, []);
  assert.equal(receivedUser, user);

  assert.equal(
    result.choices[0].message.content,
    'Respuesta desde Informática.'
  );
});

test('completeCustomLlm conecta con el cerebro de Grupos', async () => {
  let receivedArguments = null;

  const service = createService({
    processGroupMessage: async args => {
      receivedArguments = args;

      return {
        enabled: true,
        reply: 'Respuesta desde Grupos.'
      };
    }
  });

  const result = await service.completeCustomLlm({
    user: {
      uid: 'usuario-grupo'
    },
    area: 'groups',
    groupId: 'grupo-456',
    messages: [
      {
        role: 'user',
        content: 'Hola LIRA'
      }
    ]
  });

  assert.deepEqual(receivedArguments, {
    groupId: 'grupo-456',
    actorId: 'usuario-grupo',
    message: 'Hola LIRA',
    adminOnly: false
  });

  assert.equal(
    result.choices[0].message.content,
    'Respuesta desde Grupos.'
  );
});

test('completeCustomLlm conserva la respuesta de grupo deshabilitado', async () => {
  const service = createService({
    processGroupMessage: async () => ({
      enabled: false,
      reply: 'LIRA está desactivada en este grupo.'
    })
  });

  const result = await service.completeCustomLlm({
    user: {
      uid: 'usuario-grupo'
    },
    area: 'groups',
    groupId: 'grupo-456',
    messages: [
      {
        role: 'user',
        content: 'Hola'
      }
    ]
  });

  assert.equal(
    result.choices[0].message.content,
    'LIRA está desactivada en este grupo.'
  );
});

test('respondLive consulta el cerebro y transmite su respuesta', async () => {
  let brainCalls = 0;
  let spokenText = null;
  const receivedChunks = [];

  const service = createService({
    processInformaticaMessage: async message => {
      brainCalls++;

      assert.equal(message, '¿Estás ahí?');

      return {
        reply: 'Sí, estoy aquí. Te escucho.'
      };
    },

    streamingTextToSpeechProvider: {
      async streamSpeech({ text, onAudioChunk }) {
        spokenText = text;

        await onAudioChunk(Buffer.from([10, 20]));
        await onAudioChunk(Buffer.from([30, 40]));

        return {
          sampleRate: 24000,
          channels: 1,
          outputFormat: 'pcm_24000',
          bytesSent: 4
        };
      }
    }
  });

  const result = await service.respondLive({
    user: {
      uid: 'usuario-live'
    },
    area: 'informatica',
    messages: [
      {
        role: 'user',
        content: '¿Estás ahí?'
      }
    ],
    onAudioChunk: async chunk => {
      receivedChunks.push(Buffer.from(chunk));
    }
  });

  assert.equal(brainCalls, 1);
  assert.equal(spokenText, 'Sí, estoy aquí. Te escucho.');
  assert.equal(result.text, spokenText);
  assert.equal(result.model, 'lira');
  assert.equal(result.audio.sampleRate, 24000);
  assert.equal(receivedChunks.length, 2);
});

test('respondLive transmite respuestas del cerebro de Grupos', async () => {
  let receivedGroupId = null;
  let spokenText = null;

  const service = createService({
    processGroupMessage: async args => {
      receivedGroupId = args.groupId;

      return {
        enabled: true,
        reply: 'LIRA está escuchando al grupo.'
      };
    },

    streamingTextToSpeechProvider: {
      async streamSpeech({ text, onAudioChunk }) {
        spokenText = text;

        await onAudioChunk(Buffer.from([1, 2]));

        return {
          sampleRate: 24000,
          channels: 1,
          outputFormat: 'pcm_24000',
          bytesSent: 2
        };
      }
    }
  });

  const result = await service.respondLive({
    user: {
      uid: 'miembro-123'
    },
    area: 'groups',
    groupId: 'grupo-live-789',
    messages: [
      {
        role: 'user',
        content: 'LIRA, ¿estás escuchando?'
      }
    ],
    onAudioChunk() {}
  });

  assert.equal(receivedGroupId, 'grupo-live-789');
  assert.equal(spokenText, 'LIRA está escuchando al grupo.');
  assert.equal(result.text, spokenText);
});

test('respondLive rechaza una conversación cancelada antes de comenzar', async () => {
  const controller = new AbortController();
  controller.abort();

  const service = createService();

  await assert.rejects(
    service.respondLive({
      user: {
        uid: 'usuario-live'
      },
      messages: [
        {
          role: 'user',
          content: 'Hola'
        }
      ],
      signal: controller.signal,
      onAudioChunk() {}
    }),
    {
      name: 'AbortError'
    }
  );
});

test('respondLive exige un receptor de audio', async () => {
  const service = createService();

  await assert.rejects(
    service.respondLive({
      user: {
        uid: 'usuario-live'
      },
      messages: [
        {
          role: 'user',
          content: 'Hola'
        }
      ]
    }),
    {
      statusCode: 400
    }
  );
});

test('respondLive no inicia el audio si la conversación se cancela tras el cerebro', async () => {
  const controller = new AbortController();
  let streamingCalls = 0;

  const service = createService({
    processInformaticaMessage: async () => {
      controller.abort();

      return {
        reply: 'Respuesta que no debe pronunciarse.'
      };
    },

    streamingTextToSpeechProvider: {
      async streamSpeech() {
        streamingCalls++;

        return {
          sampleRate: 24000,
          channels: 1,
          outputFormat: 'pcm_24000',
          bytesSent: 2
        };
      }
    }
  });

  await assert.rejects(
    service.respondLive({
      user: {
        uid: 'usuario-live'
      },
      messages: [
        {
          role: 'user',
          content: 'Hola'
        }
      ],
      signal: controller.signal,
      onAudioChunk() {}
    }),
    {
      name: 'AbortError'
    }
  );

  assert.equal(streamingCalls, 0);
});

test('el estado informa los proveedores configurados', () => {
  const service = createService();

  assert.deepEqual(service.getStatus(), {
    enabled: true,
    speechToText: {
      provider: 'groq',
      enabled: true
    },
    textToSpeech: {
      provider: 'elevenlabs',
      enabled: true
    },
    live: {
      textStreaming: true,
      localAndroidTts: true,
      groupStreaming: false
    }
  });
});
