'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');

const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');

const {
  createOpenAIModerationAnalyzer,
  MODEL
} = require('../openai-moderation');

async function createFrame(t) {
  const directory = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-openai-test-')
  );

  t.after(async () => {
    await fs.rm(directory, {
      recursive: true,
      force: true
    });
  });

  const imagePath = path.join(directory, 'frame.jpg');

  await fs.writeFile(
    imagePath,
    Buffer.from([0xff, 0xd8, 0xff, 0xd9])
  );

  return imagePath;
}

function mockResponse(payload, status = 200) {
  return {
    ok: status >= 200 && status < 300,
    status,
    json: async () => payload
  };
}

test(
  'no aprueba imágenes cuando falta OPENAI_API_KEY',
  async t => {
    const imagePath = await createFrame(t);
    let fetchCalls = 0;

    const analyzer = createOpenAIModerationAnalyzer({
      env: {},
      fetch: async () => {
        fetchCalls += 1;
        return mockResponse({});
      }
    });

    const result = await analyzer.analyze(imagePath);

    assert.equal(result.status, 'review');

    assert.deepEqual(
      result.categories,
      ['OPENAI_API_KEY_MISSING']
    );

    assert.equal(fetchCalls, 0);
  }
);

test(
  'envía el fotograma al endpoint oficial y acepta una respuesta limpia',
  async t => {
    const imagePath = await createFrame(t);

    let requestUrl = null;
    let requestOptions = null;

    const analyzer = createOpenAIModerationAnalyzer({
      apiKey: 'test-key',

      fetch: async (url, options) => {
        requestUrl = String(url);
        requestOptions = options;

        return mockResponse({
          results: [
            {
              flagged: false,
              categories: {
                sexual: false,
                violence: false,
                'sexual/minors': false
              }
            }
          ]
        });
      }
    });

    const result = await analyzer.analyze(imagePath);

    assert.equal(result.status, 'passed');
    assert.deepEqual(result.categories, []);

    assert.equal(
      requestUrl,
      'https://api.openai.com/v1/moderations'
    );

    assert.equal(requestOptions.method, 'POST');

    assert.equal(
      requestOptions.headers.Authorization,
      'Bearer test-key'
    );

    const body = JSON.parse(requestOptions.body);

    assert.equal(body.model, MODEL);
    assert.equal(body.input.length, 1);
    assert.equal(body.input[0].type, 'image_url');

    assert.match(
      body.input[0].image_url.url,
      /^data:image\/jpeg;base64,/
    );
  }
);

test(
  'rechaza una imagen marcada por el proveedor',
  async t => {
    const imagePath = await createFrame(t);

    const analyzer = createOpenAIModerationAnalyzer({
      apiKey: 'test-key',

      fetch: async () => mockResponse({
        results: [
          {
            flagged: true,
            categories: {
              sexual: false,
              violence: true,
              'sexual/minors': false
            }
          }
        ]
      })
    });

    const result = await analyzer.analyze(imagePath);

    assert.equal(result.status, 'failed');

    assert.deepEqual(
      result.categories,
      ['OPENAI_VIOLENCE']
    );
  }
);

test(
  'mantiene el contenido en revisión cuando la API limita solicitudes',
  async t => {
    const imagePath = await createFrame(t);

    const analyzer = createOpenAIModerationAnalyzer({
      apiKey: 'test-key',
      fetch: async () => mockResponse({}, 429)
    });

    const result = await analyzer.analyze(imagePath);

    assert.equal(result.status, 'review');

    assert.deepEqual(
      result.categories,
      ['OPENAI_RATE_LIMIT']
    );
  }
);

test(
  'no aprueba una respuesta incompleta del proveedor',
  async t => {
    const imagePath = await createFrame(t);

    const analyzer = createOpenAIModerationAnalyzer({
      apiKey: 'test-key',
      fetch: async () => mockResponse({
        results: []
      })
    });

    const result = await analyzer.analyze(imagePath);

    assert.equal(result.status, 'review');

    assert.deepEqual(
      result.categories,
      ['OPENAI_RESPONSE_INVALID']
    );
  }
);

test(
  'mantiene la revisión cuando falla la conexión',
  async t => {
    const imagePath = await createFrame(t);

    const analyzer = createOpenAIModerationAnalyzer({
      apiKey: 'test-key',

      fetch: async () => {
        throw new Error('network unavailable');
      }
    });

    const result = await analyzer.analyze(imagePath);

    assert.equal(result.status, 'review');

    assert.deepEqual(
      result.categories,
      ['OPENAI_REQUEST_FAILED']
    );
  }
);
