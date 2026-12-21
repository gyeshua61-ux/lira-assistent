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
      maxTextCharacters: 100,
      ...overrides.textToSpeech
    }
  };
}

test('transcribe devuelve el texto reconocido', async () => {
  const service = createVoiceService({
    config: createTestConfig(),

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
  });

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
  const service = createVoiceService({
    config: createTestConfig(),
    speechToTextProvider: {
      async transcribe() {
        throw new Error('No debería ejecutarse.');
      }
    },
    textToSpeechProvider: {
      async synthesize() {
        return {
          audio: Buffer.from('audio')
        };
      }
    }
  });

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
  const service = createVoiceService({
    config: createTestConfig(),
    speechToTextProvider: {
      async transcribe() {
        throw new Error('No debería ejecutarse.');
      }
    },
    textToSpeechProvider: {
      async synthesize() {
        return {
          audio: Buffer.from('audio')
        };
      }
    }
  });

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
  const service = createVoiceService({
    config: createTestConfig(),
    speechToTextProvider: {
      async transcribe() {
        throw new Error('No debería ejecutarse.');
      }
    },
    textToSpeechProvider: {
      async synthesize() {
        return {
          audio: Buffer.from('audio')
        };
      }
    }
  });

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

  const service = createVoiceService({
    config: createTestConfig(),

    speechToTextProvider: {
      async transcribe() {
        return {
          text: 'Hola'
        };
      }
    },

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
  const service = createVoiceService({
    config: createTestConfig(),
    speechToTextProvider: {
      async transcribe() {
        return {
          text: 'Hola'
        };
      }
    },
    textToSpeechProvider: {
      async synthesize() {
        throw new Error('No debería ejecutarse.');
      }
    }
  });

  await assert.rejects(
    service.speak('A'.repeat(101)),
    {
      statusCode: 400
    }
  );
});

test('speak rechaza una respuesta de audio vacía', async () => {
  const service = createVoiceService({
    config: createTestConfig(),
    speechToTextProvider: {
      async transcribe() {
        return {
          text: 'Hola'
        };
      }
    },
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

test('el estado informa los proveedores configurados', () => {
  const service = createVoiceService({
    config: createTestConfig(),
    speechToTextProvider: {
      async transcribe() {
        return {
          text: 'Hola'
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
  });

  assert.deepEqual(service.getStatus(), {
    enabled: true,
    speechToText: {
      provider: 'groq',
      enabled: true
    },
    textToSpeech: {
      provider: 'elevenlabs',
      enabled: true
    }
  });
});
