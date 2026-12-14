'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

const {
  createModerationEngine,
  verifyInspectionReport,
  toQuarantineResult
} = require('../moderation');

const {
  createDefaultModerationEngine
} = require('../pipeline');

async function createFixture(options = {}) {
  const root = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-moderation-')
  );

  const videoDirectory = path.join(
    root,
    'video-stream-0'
  );

  await fs.mkdir(videoDirectory);

  const frameCount = options.frameCount || 1;
  const frames = [];

  for (let index = 0; index < frameCount; index++) {
    const name = `frame-${String(index + 1).padStart(3, '0')}.jpg`;
    const filePath = path.join(videoDirectory, name);
    const content = Buffer.from(`frame-${index + 1}`);

    await fs.writeFile(filePath, content);

    frames.push({
      name,
      path: filePath,
      sizeBytes: content.length,
      sha256: crypto.createHash('sha256')
        .update(content)
        .digest('hex')
    });
  }

  const audioStreams = [];
  const audioSegments = [];

  if (options.withAudio) {
    const audioDirectory = path.join(
      root,
      'audio-stream-1'
    );

    await fs.mkdir(audioDirectory);

    const audioFiles = [];

    for (let index = 0; index < 2; index++) {
      const name = `audio-${String(index + 1).padStart(3, '0')}.wav`;
      const filePath = path.join(audioDirectory, name);
      const content = Buffer.from(`audio-${index + 1}`);

      await fs.writeFile(filePath, content);

      audioFiles.push({
        name,
        path: filePath,
        sizeBytes: content.length,
        sha256: crypto.createHash('sha256')
          .update(content)
          .digest('hex')
      });
    }

    audioStreams.push({ index: 1 });

    audioSegments.push({
      streamIndex: 1,
      files: audioFiles
    });
  }

  const report = {
    inspector: 'LIRA_MEDIA_INSPECTOR',
    version: 2,
    jobId: '123e4567-e89b-42d3-a456-426614174000',
    state: 'valid',
    sha256: 'a'.repeat(64),
    metadata: {
      videoStreams: [{ index: 0 }],
      audioStreams
    },
    artifacts: {
      directory: root,
      frames: [{
        streamIndex: 0,
        files: frames
      }],
      audioSegments
    },
    validation: {
      signatureVerified: true,
      metadataVerified: true,
      decodingVerified: true,
      integrityVerified: true,
      framesExtracted: true,
      audioExtracted: true
    }
  };

  return {
    root,
    report,
    frames,
    audioSegments
  };
}

async function removeFixture(fixture) {
  await fs.rm(fixture.root, {
    recursive: true,
    force: true
  });
}

function passingAnalyzers(calls = {}) {
  return {
    visualAnalyzer: async () => {
      calls.visual = (calls.visual || 0) + 1;
      return { status: 'passed', categories: [] };
    },

    secondaryVisualAnalyzer: async () => {
      calls.secondaryVisual = (calls.secondaryVisual || 0) + 1;
      return { status: 'passed', categories: [] };
    },

    audioAnalyzer: async () => {
      calls.audio = (calls.audio || 0) + 1;
      return { status: 'passed', categories: [] };
    },

    contextAnalyzer: async () => {
      calls.context = (calls.context || 0) + 1;
      return { status: 'passed', categories: [] };
    }
  };
}

function safeAnnotation(overrides = {}) {
  return {
    adult: 'VERY_UNLIKELY',
    racy: 'VERY_UNLIKELY',
    violence: 'VERY_UNLIKELY',
    ...overrides
  };
}

test('verifica un informe íntegro del inspector', async () => {
  const fixture = await createFixture();

  try {
    const result = await verifyInspectionReport(
      fixture.report
    );

    assert.equal(result.allArtifacts.length, 1);
    assert.equal(result.allArtifacts[0].kind, 'visual');
  } finally {
    await removeFixture(fixture);
  }
});

test('acepta el límite real de 301 fotogramas', async () => {
  const fixture = await createFixture({
    frameCount: 301
  });

  try {
    const result = await verifyInspectionReport(
      fixture.report
    );

    assert.equal(result.allArtifacts.length, 301);
  } finally {
    await removeFixture(fixture);
  }
});

test('aprueba cuando todas las comprobaciones pasan', async () => {
  const fixture = await createFixture();
  const calls = {};

  try {
    const engine = createModerationEngine(
      passingAnalyzers(calls)
    );

    const result = await engine.moderate(
      fixture.report
    );

    assert.equal(result.complete, true);
    assert.equal(result.decision, 'approved');
    assert.equal(result.checks.visual, 'passed');
    assert.equal(result.checks.audio, 'not_applicable');
    assert.equal(result.checks.context, 'passed');

    assert.equal(calls.visual, 1);
    assert.equal(calls.context, 1);
  } finally {
    await removeFixture(fixture);
  }
});

test('analiza todos los segmentos de audio', async () => {
  const fixture = await createFixture({
    withAudio: true
  });

  const calls = {};

  try {
    const engine = createModerationEngine(
      passingAnalyzers(calls)
    );

    const result = await engine.moderate(
      fixture.report
    );

    assert.equal(result.decision, 'approved');
    assert.equal(result.checks.audio, 'passed');
    assert.equal(calls.audio, 2);
  } finally {
    await removeFixture(fixture);
  }
});

test('rechaza contenido marcado por el analizador visual', async () => {
  const fixture = await createFixture();

  try {
    const engine = createModerationEngine({
      ...passingAnalyzers(),
      visualAnalyzer: async () => ({
        status: 'failed',
        categories: ['GRAPHIC_VIOLENCE']
      })
    });

    const result = await engine.moderate(
      fixture.report
    );

    assert.equal(result.complete, true);
    assert.equal(result.decision, 'rejected');
    assert.ok(
      result.categories.includes('GRAPHIC_VIOLENCE')
    );
  } finally {
    await removeFixture(fixture);
  }
});

test('un resultado incierto nunca se aprueba', async () => {
  const fixture = await createFixture();

  try {
    const engine = createModerationEngine({
      ...passingAnalyzers(),
      visualAnalyzer: async () => ({
        status: 'review',
        categories: ['VISUAL_UNCERTAIN']
      })
    });

    const result = await engine.moderate(
      fixture.report
    );

    assert.equal(result.complete, true);
    assert.equal(result.decision, 'review_required');
  } finally {
    await removeFixture(fixture);
  }
});

test('la ausencia de un analizador obliga a revisión', async () => {
  const fixture = await createFixture({
    withAudio: true
  });

  try {
    const engine = createModerationEngine({
      visualAnalyzer: async () => ({
        status: 'passed',
        categories: []
      }),

      contextAnalyzer: async () => ({
        status: 'passed',
        categories: []
      })
    });

    const result = await engine.moderate(
      fixture.report
    );

    assert.equal(result.decision, 'review_required');
    assert.equal(result.checks.audio, 'review');
  } finally {
    await removeFixture(fixture);
  }
});

test('un error del analizador nunca produce aprobación', async () => {
  const fixture = await createFixture();

  try {
    const engine = createModerationEngine({
      ...passingAnalyzers(),
      visualAnalyzer: async () => {
        throw new Error('Analyzer unavailable');
      }
    });

    const result = await engine.moderate(
      fixture.report
    );

    assert.equal(result.complete, false);
    assert.equal(result.decision, 'review_required');
  } finally {
    await removeFixture(fixture);
  }
});
test('detecta un artefacto modificado', async () => {
  const fixture = await createFixture();

  try {
    await fs.writeFile(
      fixture.frames[0].path,
      'modified-frame'
    );

    const engine = createModerationEngine(
      passingAnalyzers()
    );

    const result = await engine.moderate(
      fixture.report
    );

    assert.equal(result.complete, false);
    assert.equal(result.decision, 'review_required');
  } finally {
    await removeFixture(fixture);
  }
});

test('la revisión pendiente no se convierte en aprobación', () => {
  const result = toQuarantineResult({
    sha256: 'a'.repeat(64),
    complete: true,
    decision: 'review_required',
    engine: 'TEST_ENGINE',
    engineVersion: '1.0.0',
    checks: {
      visual: 'review',
      audio: 'not_applicable',
      context: 'passed'
    },
    categories: ['VISUAL_UNCERTAIN']
  });

  assert.equal(result.decision, 'rejected');
  assert.equal(result.complete, true);
  assert.equal(result.checks.visual, 'review');
});

test(
  'conecta Google Cloud Vision automáticamente como segundo analizador',
  async () => {
    const fixture = await createFixture();
    const calls = {};
    let googleVisionCalls = 0;
    let analyzedPath = null;

    try {
      const {
        secondaryVisualAnalyzer,
        ...baseAnalyzers
      } = passingAnalyzers(calls);

      const googleClient = {
        safeSearchDetection: async imagePath => {
          googleVisionCalls += 1;
          analyzedPath = imagePath;

          return [{
            safeSearchAnnotation: safeAnnotation()
          }];
        }
      };

      const engine = createDefaultModerationEngine({
        ...baseAnalyzers,
        googleCloudVisionOptions: {
          client: googleClient
        }
      });

      const result = await engine.moderate(
        fixture.report
      );

      assert.equal(result.complete, true);
      assert.equal(result.decision, 'approved');
      assert.equal(result.checks.visual, 'passed');
      assert.equal(result.checks.secondaryVisual, 'passed');

      assert.equal(googleVisionCalls, 1);
      assert.equal(analyzedPath, fixture.frames[0].path);
      assert.equal(calls.visual, 1);
      assert.equal(calls.context, 1);
    } finally {
      await removeFixture(fixture);
    }
  }
);

test(
  'respeta el analizador secundario personalizado y no lo sustituye',
  async () => {
    const fixture = await createFixture();
    const calls = {};
    let customAnalyzerCalls = 0;
    let googleVisionCalls = 0;

    try {
      const googleClient = {
        safeSearchDetection: async () => {
          googleVisionCalls += 1;

          return [{
            safeSearchAnnotation: safeAnnotation()
          }];
        }
      };

      const engine = createDefaultModerationEngine({
        ...passingAnalyzers(calls),

        secondaryVisualAnalyzer: async () => {
          customAnalyzerCalls += 1;

          return {
            status: 'passed',
            categories: []
          };
        },

        googleCloudVisionOptions: {
          client: googleClient
        }
      });

      const result = await engine.moderate(
        fixture.report
      );

      assert.equal(result.complete, true);
      assert.equal(result.decision, 'approved');
      assert.equal(result.checks.secondaryVisual, 'passed');

      assert.equal(customAnalyzerCalls, 1);
      assert.equal(googleVisionCalls, 0);
      assert.equal(calls.visual, 1);
      assert.equal(calls.context, 1);
    } finally {
      await removeFixture(fixture);
    }
  }
);
