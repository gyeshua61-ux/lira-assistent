'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

const {
  createLocalModerationEngine
} = require('../local-moderation');

async function createReport(t, options = {}) {
  const root = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-local-moderation-')
  );

  t.after(async () => {
    await fs.rm(root, {
      recursive: true,
      force: true
    });
  });

  const videoDirectory = path.join(
    root,
    'video-stream-0'
  );

  await fs.mkdir(videoDirectory);

  const frameName = 'frame-001.jpg';
  const framePath = path.join(
    videoDirectory,
    frameName
  );

  const frameContent = Buffer.from('local-test-frame');

  await fs.writeFile(framePath, frameContent);

  const frames = [{
    name: frameName,
    path: framePath,
    sizeBytes: frameContent.length,
    sha256: crypto.createHash('sha256')
      .update(frameContent)
      .digest('hex')
  }];

  const audioStreams = [];
  const audioSegments = [];

  if (options.withAudio) {
    const audioDirectory = path.join(
      root,
      'audio-stream-1'
    );

    await fs.mkdir(audioDirectory);

    const audioName = 'audio-001.wav';
    const audioPath = path.join(
      audioDirectory,
      audioName
    );

    const audioContent = Buffer.from('local-test-audio');

    await fs.writeFile(audioPath, audioContent);

    audioStreams.push({ index: 1 });

    audioSegments.push({
      streamIndex: 1,
      files: [{
        name: audioName,
        path: audioPath,
        sizeBytes: audioContent.length,
        sha256: crypto.createHash('sha256')
          .update(audioContent)
          .digest('hex')
      }]
    });
  }

  const originalHash = crypto.createHash('sha256')
    .update('original-upload')
    .digest('hex');

  return {
    inspector: 'LIRA_MEDIA_INSPECTOR',
    version: 2,
    jobId: '123e4567-e89b-42d3-a456-426614174000',
    state: 'valid',
    sha256: originalHash,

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
}

test(
  'el motor local no aprueba si falta el modelo visual',
  async t => {
    const report = await createReport(t);
    const engine = createLocalModerationEngine();

    const result = await engine.moderate(report);

    assert.equal(result.decision, 'review_required');
    assert.equal(result.checks.visual, 'review');

    assert.ok(
      result.categories.includes(
        'LOCAL_VISUAL_MODEL_NOT_CONFIGURED'
      )
    );
  }
);

test(
  'el audio queda en revisión si falta el modelo acústico',
  async t => {
    const report = await createReport(t, {
      withAudio: true
    });

    const engine = createLocalModerationEngine();

    const result = await engine.moderate(report);

    assert.equal(result.decision, 'review_required');
    assert.equal(result.checks.audio, 'review');

    assert.ok(
      result.categories.includes(
        'LOCAL_AUDIO_MODEL_NOT_CONFIGURED'
      )
    );
  }
);

test(
  'utiliza clasificadores locales configurados',
  async t => {
    const report = await createReport(t, {
      withAudio: true
    });

    const calls = {
      visual: 0,
      audio: 0
    };

    const engine = createLocalModerationEngine({
      visualClassifier: {
        async analyzeImage() {
          calls.visual += 1;

          return {
            status: 'passed',
            categories: []
          };
        }
      },

      audioClassifier: {
        async analyzeAudioSegment() {
          calls.audio += 1;

          return {
            status: 'passed',
            categories: []
          };
        }
      }
    });

    const result = await engine.moderate(report);

    assert.equal(result.decision, 'approved');
    assert.equal(result.checks.visual, 'passed');
    assert.equal(result.checks.audio, 'passed');
    assert.equal(result.checks.context, 'passed');

    assert.equal(calls.visual, 1);
    assert.equal(calls.audio, 1);
  }
);

test(
  'un error del clasificador local no produce aprobación',
  async t => {
    const report = await createReport(t);

    const engine = createLocalModerationEngine({
      visualClassifier: {
        async analyzeImage() {
          throw new Error('Local model unavailable');
        }
      }
    });

    const result = await engine.moderate(report);

    assert.equal(result.decision, 'review_required');
    assert.equal(result.checks.visual, 'review');

    assert.ok(
      result.categories.includes(
        'LOCAL_VISUAL_CLASSIFIER_FAILED'
      )
    );
  }
);
