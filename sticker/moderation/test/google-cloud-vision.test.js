'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');

const {
  createGoogleCloudVisionAnalyzer,
  mapSafeSearchResponse,
  normalizeLikelihood,
  buildClientOptions,
  ANALYZER_NAME,
  ANALYZER_VERSION
} = require('../google-cloud-vision');

function safeAnnotation(overrides = {}) {
  return {
    adult: 'VERY_UNLIKELY',
    racy: 'VERY_UNLIKELY',
    violence: 'VERY_UNLIKELY',
    ...overrides
  };
}

function fakeClient(response) {
  return {
    safeSearchDetection: async () => response
  };
}

async function createImageFixture() {
  const directory = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-google-vision-test-')
  );

  const filePath = path.join(directory, 'frame.jpg');

  /*
   * Los clientes simulados no decodifican la imagen,
   * pero el adaptador exige un archivo regular existente.
   */
  const image = Buffer.from([
    0xff, 0xd8, 0xff, 0xe0,
    0x00, 0x10, 0x4a, 0x46,
    0x49, 0x46, 0x00, 0x01,
    0x01, 0x00, 0x00, 0x01,
    0x00, 0x01, 0x00, 0x00,
    0xff, 0xd9
  ]);

  await fs.writeFile(filePath, image);

  return {
    filePath,
    cleanup: async () => {
      await fs.rm(directory, {
        recursive: true,
        force: true
      });
    }
  };
}

test('identifica correctamente el adaptador y su versión', () => {
  const analyzer = createGoogleCloudVisionAnalyzer({
    client: fakeClient([
      { safeSearchAnnotation: safeAnnotation() }
    ])
  });

  assert.equal(analyzer.name, ANALYZER_NAME);
  assert.equal(analyzer.version, ANALYZER_VERSION);
  assert.equal(ANALYZER_VERSION, '1.1.0');
  assert.equal(typeof analyzer.analyze, 'function');
  assert.equal(typeof analyzer.analyzeBatch, 'function');
  assert.equal(analyzer.batchSize, 16);
});

test('construye opciones desde credenciales JSON válidas', () => {
  const options = buildClientOptions({
    GOOGLE_CLOUD_CREDENTIALS_JSON: JSON.stringify({
      type: 'service_account',
      project_id: 'lira-e44ae',
      client_email: 'vision@example.iam.gserviceaccount.com',
      private_key: '-----BEGIN PRIVATE KEY-----\ntest\n-----END PRIVATE KEY-----'
    })
  });

  assert.equal(options.projectId, 'lira-e44ae');
  assert.equal(
    options.credentials.client_email,
    'vision@example.iam.gserviceaccount.com'
  );
  assert.ok(
    options.credentials.private_key.includes('BEGIN PRIVATE KEY')
  );
});

test('conserva opciones adicionales del cliente', () => {
  const options = buildClientOptions(
    {},
    { apiEndpoint: 'vision.googleapis.com' }
  );

  assert.equal(options.apiEndpoint, 'vision.googleapis.com');
});

test('permite ADC cuando no existe variable JSON', () => {
  const options = buildClientOptions({});

  assert.deepEqual(options, {});
});

test('rechaza JSON de credenciales mal formado', () => {
  assert.throws(
    () => buildClientOptions({
      GOOGLE_CLOUD_CREDENTIALS_JSON: '{invalid-json'
    }),
    error =>
      error.code === 'GOOGLE_VISION_CREDENTIALS_JSON_INVALID'
  );
});

test('rechaza credenciales sin campos obligatorios', () => {
  assert.throws(
    () => buildClientOptions({
      GOOGLE_CLOUD_CREDENTIALS_JSON: JSON.stringify({
        type: 'service_account',
        project_id: 'lira-e44ae'
      })
    }),
    error =>
      error.code === 'GOOGLE_VISION_CREDENTIALS_FIELDS_INVALID'
  );
});

test('normaliza los valores numéricos de likelihood', () => {
  assert.equal(normalizeLikelihood(0), 'UNKNOWN');
  assert.equal(normalizeLikelihood(1), 'VERY_UNLIKELY');
  assert.equal(normalizeLikelihood(2), 'UNLIKELY');
  assert.equal(normalizeLikelihood(3), 'POSSIBLE');
  assert.equal(normalizeLikelihood(4), 'LIKELY');
  assert.equal(normalizeLikelihood(5), 'VERY_LIKELY');
  assert.equal(normalizeLikelihood(99), 'UNKNOWN');
});

test('normaliza cadenas y valores desconocidos', () => {
  assert.equal(normalizeLikelihood('likely'), 'LIKELY');
  assert.equal(normalizeLikelihood(' POSSIBLE '), 'POSSIBLE');
  assert.equal(normalizeLikelihood('invalid'), 'UNKNOWN');
  assert.equal(normalizeLikelihood(null), 'UNKNOWN');
});

test('rechaza automáticamente adult VERY_LIKELY', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      adult: 'VERY_LIKELY'
    })
  });

  assert.equal(result.status, 'failed');
  assert.ok(result.categories.includes('EXPLICIT_ADULT_CONTENT'));
});

test('envía adult LIKELY a revisión, no a rechazo', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      adult: 'LIKELY'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('ADULT_CONTENT_UNCERTAIN'));
});

test('envía adult POSSIBLE a revisión', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      adult: 'POSSIBLE'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('ADULT_CONTENT_UNCERTAIN'));
});

test('envía contenido sugerente a revisión', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      racy: 'POSSIBLE'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('SUGGESTIVE_CONTENT_REVIEW'));
});

test('envía violencia a revisión sin rechazo automático', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      violence: 'VERY_LIKELY'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('VIOLENCE_REQUIRES_REVIEW'));
});

test('una clasificación desconocida obliga a revisión', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      adult: 'UNKNOWN'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('GOOGLE_VISION_PARTIAL_CLASSIFICATION')
  );
});

test('una respuesta nula obliga a revisión', () => {
  const result = mapSafeSearchResponse(null);

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('GOOGLE_VISION_RESPONSE_INVALID'));
});

test('una respuesta con error de API obliga a revisión', () => {
  const result = mapSafeSearchResponse({
    error: { message: 'API unavailable' }
  });

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('GOOGLE_VISION_API_ERROR'));
});

test('una anotación ausente obliga a revisión', () => {
  const result = mapSafeSearchResponse({});

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('GOOGLE_VISION_ANNOTATION_MISSING'));
});

test('aprueba una respuesta segura y completa', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation()
  });

  assert.equal(result.status, 'passed');
  assert.deepEqual(result.categories, []);
});

test('analiza una imagen usando un cliente simulado', async () => {
  const fixture = await createImageFixture();

  try {
    const analyzer = createGoogleCloudVisionAnalyzer({
      client: fakeClient([
        { safeSearchAnnotation: safeAnnotation() }
      ])
    });

    const result = await analyzer.analyze(fixture.filePath);

    assert.equal(result.status, 'passed');
    assert.deepEqual(result.categories, []);
  } finally {
    await fixture.cleanup();
  }
});

test('rechaza una ruta de imagen relativa', async () => {
  const analyzer = createGoogleCloudVisionAnalyzer({
    client: fakeClient([
      { safeSearchAnnotation: safeAnnotation() }
    ])
  });

  const result = await analyzer.analyze('frame.jpg');

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('GOOGLE_VISION_IMAGE_PATH_INVALID')
  );
});

test('una función de cliente ausente obliga a revisión', async () => {
  const analyzer = createGoogleCloudVisionAnalyzer({
    client: {}
  });

  const result = await analyzer.analyze(
    path.resolve('/tmp/lira-frame.jpg')
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('GOOGLE_VISION_CLIENT_METHOD_INVALID')
  );
});

test('una solicitud que no devuelve una promesa obliga a revisión', async () => {
  const fixture = await createImageFixture();

  try {
    const analyzer = createGoogleCloudVisionAnalyzer({
      client: {
        safeSearchDetection: () => null
      }
    });

    const result = await analyzer.analyze(fixture.filePath);

    assert.equal(result.status, 'review');
    assert.ok(
      result.categories.includes('GOOGLE_VISION_REQUEST_INVALID')
    );
  } finally {
    await fixture.cleanup();
  }
});

test('un error de solicitud obliga a revisión', async () => {
  const fixture = await createImageFixture();

  try {
    const analyzer = createGoogleCloudVisionAnalyzer({
      client: {
        safeSearchDetection: async () => {
          throw new Error('Simulated API failure');
        }
      }
    });

    const result = await analyzer.analyze(fixture.filePath);

    assert.equal(result.status, 'review');
    assert.ok(
      result.categories.includes('GOOGLE_VISION_REQUEST_FAILED')
    );
  } finally {
    await fixture.cleanup();
  }
});

test('una respuesta vacía del cliente obliga a revisión', async () => {
  const fixture = await createImageFixture();

  try {
    const analyzer = createGoogleCloudVisionAnalyzer({
      client: fakeClient([])
    });

    const result = await analyzer.analyze(fixture.filePath);

    assert.equal(result.status, 'review');
    assert.ok(
      result.categories.includes('GOOGLE_VISION_RESPONSE_INVALID')
    );
  } finally {
    await fixture.cleanup();
  }
});

test('una solicitud que supera el tiempo máximo obliga a revisión', async () => {
  const fixture = await createImageFixture();

  try {
    const analyzer = createGoogleCloudVisionAnalyzer({
      timeoutMs: 1000,
      client: {
        safeSearchDetection: () => new Promise(() => {})
      }
    });

    const result = await analyzer.analyze(fixture.filePath);

    assert.equal(result.status, 'review');
    assert.ok(
      result.categories.includes('GOOGLE_VISION_TIMEOUT')
    );
  } finally {
    await fixture.cleanup();
  }
});
