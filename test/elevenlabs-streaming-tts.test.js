'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const {
  streamSpeech
} = require('../voice/providers/elevenlabs-streaming-tts');

const CONFIG = {
  enabled: true,
  apiKey: 'elevenlabs-test-api-key',
  voiceId: 'voice_test123',
  model: 'eleven_multilingual_v2',
  endpointBaseUrl: 'https://api.elevenlabs.io/v1'
};

function createAudioResponse(chunks, options = {}) {
  return {
    ok: options.ok !== false,
    status: options.status || 200,

    headers: {
      get(name) {
        const key = String(name).toLowerCase();

        if (key === 'content-type') {
          return options.contentType || 'audio/pcm';
        }

        if (key === 'content-length') {
          return options.contentLength || null;
        }

        return null;
      }
    },

    body: (async function* () {
      for (const chunk of chunks) {
        yield chunk;
      }
    })()
  };
}

test('envía la solicitud de ElevenLabs en formato PCM 24 kHz', async () => {
  const originalFetch = global.fetch;

  let receivedUrl;
  let receivedOptions;

  global.fetch = async (url, options) => {
    receivedUrl = url;
    receivedOptions = options;

    return createAudioResponse([
      Buffer.from([1, 2, 3, 4]),
      Buffer.from([5, 6, 7, 8])
    ]);
  };

  try {
    const chunks = [];

    const result = await streamSpeech({
      text: 'Hola, soy LIRA.',
      config: CONFIG,

      async onAudioChunk(chunk) {
        chunks.push(Buffer.from(chunk));
      }
    });

    const url = new URL(receivedUrl);

    assert.equal(
      url.origin + url.pathname,
      'https://api.elevenlabs.io/v1/text-to-speech/voice_test123/stream'
    );

    assert.equal(
      url.searchParams.get('output_format'),
      'pcm_24000'
    );

    assert.equal(receivedOptions.method, 'POST');

    assert.equal(
      receivedOptions.headers['xi-api-key'],
      CONFIG.apiKey
    );

    assert.equal(
      receivedOptions.headers.Accept,
      'audio/pcm'
    );

    assert.deepEqual(
      JSON.parse(receivedOptions.body),
      {
        text: 'Hola, soy LIRA.',
        model_id: CONFIG.model,
        voice_settings: {
          stability: 0.5,
          similarity_boost: 0.75,
          style: 0.3,
          use_speaker_boost: true
        }
      }
    );

    assert.equal(chunks.length, 2);

    assert.deepEqual(
      Buffer.concat(chunks),
      Buffer.from([1, 2, 3, 4, 5, 6, 7, 8])
    );

    assert.deepEqual(result, {
      contentType: 'audio/pcm',
      outputFormat: 'pcm_24000',
      sampleRate: 24000,
      channels: 1,
      bytesSent: 8
    });
  } finally {
    global.fetch = originalFetch;
  }
});

test('entrega los fragmentos progresivamente y respeta la contrapresión', async () => {
  const originalFetch = global.fetch;

  let delivered = 0;
  let secondChunkDelivered = false;

  global.fetch = async () => {
    return createAudioResponse([
      Buffer.from([1, 2]),
      Buffer.from([3, 4])
    ]);
  };

  try {
    const resultPromise = streamSpeech({
      text: 'Prueba de flujo progresivo.',
      config: CONFIG,

      async onAudioChunk(chunk) {
        delivered += chunk.length;

        if (delivered === 2) {
          await new Promise(resolve => {
            setImmediate(resolve);
          });

          secondChunkDelivered = true;
        }
      }
    });

    const result = await resultPromise;

    assert.equal(secondChunkDelivered, true);
    assert.equal(delivered, 4);
    assert.equal(result.bytesSent, 4);
  } finally {
    global.fetch = originalFetch;
  }
});

test('rechaza una configuración deshabilitada', async () => {
  await assert.rejects(
    streamSpeech({
      text: 'Hola',
      config: {
        ...CONFIG,
        enabled: false
      },
      onAudioChunk() {}
    }),
    {
      statusCode: 503
    }
  );
});

test('rechaza credenciales o voz incompletas', async () => {
  await assert.rejects(
    streamSpeech({
      text: 'Hola',
      config: {
        enabled: true,
        apiKey: CONFIG.apiKey,
        model: CONFIG.model
      },
      onAudioChunk() {}
    }),
    {
      statusCode: 503
    }
  );
});

test('rechaza texto vacío', async () => {
  await assert.rejects(
    streamSpeech({
      text: '   ',
      config: CONFIG,
      onAudioChunk() {}
    }),
    {
      statusCode: 400
    }
  );
});

test('rechaza la ausencia del receptor de fragmentos', async () => {
  await assert.rejects(
    streamSpeech({
      text: 'Hola',
      config: CONFIG
    }),
    {
      statusCode: 400
    }
  );
});

test('rechaza una solicitud cancelada antes de conectar', async () => {
  const controller = new AbortController();

  controller.abort();

  await assert.rejects(
    streamSpeech({
      text: 'Hola',
      config: CONFIG,
      signal: controller.signal,
      onAudioChunk() {}
    }),
    {
      name: 'AbortError'
    }
  );
});

test('maneja credenciales rechazadas por ElevenLabs', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => ({
    ok: false,
    status: 401
  });

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Hola',
        config: CONFIG,
        onAudioChunk() {}
      }),
      {
        statusCode: 502
      }
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('maneja una voz inexistente', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => ({
    ok: false,
    status: 404
  });

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Hola',
        config: CONFIG,
        onAudioChunk() {}
      }),
      /No se encontró la voz/
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('maneja el límite de solicitudes de ElevenLabs', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => ({
    ok: false,
    status: 429
  });

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Hola',
        config: CONFIG,
        onAudioChunk() {}
      }),
      {
        statusCode: 503
      }
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('rechaza respuestas que no contienen audio', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => {
    return createAudioResponse([], {
      contentType: 'application/json'
    });
  };

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Hola',
        config: CONFIG,
        onAudioChunk() {}
      }),
      /formato de audio inesperado/
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('rechaza una respuesta sin flujo de audio', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => ({
    ok: true,
    status: 200,

    headers: {
      get(name) {
        if (name === 'content-type') {
          return 'audio/pcm';
        }

        return null;
      }
    },

    body: null
  });

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Hola',
        config: CONFIG,
        onAudioChunk() {}
      }),
      /no devolvió un flujo de audio/
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('rechaza un flujo de audio vacío', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => {
    return createAudioResponse([]);
  };

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Hola',
        config: CONFIG,
        onAudioChunk() {}
      }),
      /audio vacío/
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('rechaza audio que supera el tamaño máximo declarado', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => {
    return createAudioResponse([], {
      contentLength: String(16 * 1024 * 1024)
    });
  };

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Hola',
        config: CONFIG,
        onAudioChunk() {}
      }),
      {
        statusCode: 413
      }
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('propaga la cancelación durante la recepción de audio', async () => {
  const originalFetch = global.fetch;
  const controller = new AbortController();

  global.fetch = async () => {
    return createAudioResponse([
      Buffer.from([1, 2]),
      Buffer.from([3, 4])
    ]);
  };

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Prueba de interrupción.',
        config: CONFIG,
        signal: controller.signal,

        async onAudioChunk() {
          controller.abort();
        }
      }),
      {
        name: 'AbortError'
      }
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('propaga errores del receptor de fragmentos', async () => {
  const originalFetch = global.fetch;

  global.fetch = async () => {
    return createAudioResponse([
      Buffer.from([1, 2])
    ]);
  };

  try {
    await assert.rejects(
      streamSpeech({
        text: 'Hola',
        config: CONFIG,

        async onAudioChunk() {
          const error = new Error('Error del receptor');
          error.statusCode = 500;
          throw error;
        }
      }),
      {
        statusCode: 500
      }
    );
  } finally {
    global.fetch = originalFetch;
  }
});

test('codifica correctamente el identificador de voz en la URL', async () => {
  const originalFetch = global.fetch;

  let receivedUrl;

  global.fetch = async (url) => {
    receivedUrl = url;

    return createAudioResponse([
      Buffer.from([1, 2])
    ]);
  };

  try {
    await streamSpeech({
      text: 'Hola',
      config: {
        ...CONFIG,
        voiceId: 'voice/test 123'
      },
      onAudioChunk() {}
    });

    const url = new URL(receivedUrl);

    assert.equal(
      url.pathname,
      '/v1/text-to-speech/voice%2Ftest%20123/stream'
    );
  } finally {
    global.fetch = originalFetch;
  }
});
