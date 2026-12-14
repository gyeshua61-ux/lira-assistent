
'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');

const {
  createGoogleCloudVisionAnalyzer,
  mapSafeSearchResponse,
  normalizeLikelihood,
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

test('identifica correctamente el adaptador y su versión', () => {
  const analyzer = createGoogleCloudVisionAnalyzer({
    client: fakeClient([
      { safeSearchAnnotation: safeAnnotation() }
    ])
  });

  assert.equal(analyzer.name, ANALYZER_NAME);
  assert.equal(analyzer.version, '1.0.1');
  assert.equal(ANALYZER_VERSION, '1.0.1');
  assert.equal(typeof analyzer.analyze, 'function');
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
  assert.ok(
    result.categories.includes('EXPLICIT_ADULT_CONTENT')
  );
});

test('envía adult LIKELY a revisión, no a rechazo', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      adult: 'LIKELY'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('ADULT_CONTENT_UNCERTAIN')
  );
});

test('envía adult POSSIBLE a revisión', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      adult: 'POSSIBLE'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('ADULT_CONTENT_UNCERTAIN')
  );
});

test('envía contenido sugerente a revisión', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      racy: 'POSSIBLE'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('SUGGESTIVE_CONTENT_REVIEW')
  );
});

test('envía violencia a revisión sin rechazo automático', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      violence: 'VERY_LIKELY'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('VIOLENCE_REQUIRES_REVIEW')
  );
});

test('una clasificación desconocida obliga a revisión', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation({
      adult: 'UNKNOWN'
    })
  });

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes(
      'GOOGLE_VISION_PARTIAL_CLASSIFICATION'
    )
  );
});

test('una respuesta nula obliga a revisión', () => {
  const result = mapSafeSearchResponse(null);

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('GOOGLE_VISION_RESPONSE_INVALID')
  );
});

test('una respuesta con error de API obliga a revisión', () => {
  const result = mapSafeSearchResponse({
    error: {
      message: 'API unavailable'
    }
  });

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('GOOGLE_VISION_API_ERROR')
  );
});

test('una anotación ausente obliga a revisión', () => {
  const result = mapSafeSearchResponse({});

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes(
      'GOOGLE_VISION_ANNOTATION_MISSING'
    )
  );
});

test('aprueba una respuesta segura y completa', () => {
  const result = mapSafeSearchResponse({
    safeSearchAnnotation: safeAnnotation()
  });

  assert.equal(result.status, 'passed');
  assert.deepEqual(result.categories, []);
});

test('analiza una imagen usando un cliente simulado', async () => {
  const expected = {
    safeSearchAnnotation: safeAnnotation()
  };

  const analyzer = createGoogleCloudVisionAnalyzer({
    client: fakeClient([expected])
  });

  const result = await analyzer.analyze(
    path.resolve('/tmp/lira-frame.jpg')
  );

  assert.equal(result.status, 'passed');
  assert.deepEqual(result.categories, []);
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
    result.categories.includes(
      'GOOGLE_VISION_IMAGE_PATH_INVALID'
    )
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
    result.categories.includes(
      'GOOGLE_VISION_CLIENT_METHOD_INVALID'
    )
  );
});

test('una solicitud que no devuelve una promesa obliga a revisión', async () => {
  const analyzer = createGoogleCloudVisionAnalyzer({
    client: {
      safeSearchDetection: () => null
    }
  });

  const result = await analyzer.analyze(
    path.resolve('/tmp/lira-frame.jpg')
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes(
      'GOOGLE_VISION_REQUEST_INVALID'
    )
  );
});

test('un error de solicitud obliga a revisión', async () => {
  const analyzer = createGoogleCloudVisionAnalyzer({
    client: {
      safeSearchDetection: async () => {
        throw new Error('Simulated API failure');
      }
    }
  });

  const result = await analyzer.analyze(
    path.resolve('/tmp/lira-frame.jpg')
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes(
      'GOOGLE_VISION_REQUEST_FAILED'
    )
  );
});

test('una respuesta vacía del cliente obliga a revisión', async () => {
  const analyzer = createGoogleCloudVisionAnalyzer({
    client: fakeClient([])
  });

  const result = await analyzer.analyze(
    path.resolve('/tmp/lira-frame.jpg')
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes(
      'GOOGLE_VISION_RESPONSE_INVALID'
    )
  );
});

test('una solicitud que supera el tiempo máximo obliga a revisión', async () => {
  const analyzer = createGoogleCloudVisionAnalyzer({
    timeoutMs: 1000,
    client: {
      safeSearchDetection: () => new Promise(() => {})
    }
  });

  const result = await analyzer.analyze(
    path.resolve('/tmp/lira-frame.jpg')
  );

  assert.equal(result.status, 'review');
  assert.ok(
    result.categories.includes('GOOGLE_VISION_TIMEOUT')
  );
});
