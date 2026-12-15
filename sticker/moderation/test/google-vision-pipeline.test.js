'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');

const {
  createDefaultModerationEngine
} = require('../pipeline');

function safeSearchAnnotation() {
  return {
    adult: 'VERY_UNLIKELY',
    racy: 'VERY_UNLIKELY',
    violence: 'VERY_UNLIKELY'
  };
}

test(
  'el motor predeterminado conecta Google Cloud Vision',
  async () => {
    const root = await fs.mkdtemp(
      path.join(os.tmpdir(), 'lira-google-pipeline-')
    );

    const videoDirectory = path.join(
      root,
      'video-stream-0'
    );

    await fs.mkdir(videoDirectory);

    const frameName = 'frame-001.jpg';
    const framePath = path.join(videoDirectory, frameName);
    const frameContent = Buffer.from('lira-google-vision-test');

    await fs.writeFile(framePath, frameContent);

    const frameHash = crypto
      .createHash('sha256')
      .update(frameContent)
      .digest('hex');

    let googleCalls = 0;

    const engine = createDefaultModerationEngine({
      googleVisionOptions: {
        client: {
          safeSearchDetection: async imagePath => {
            googleCalls += 1;

            assert.equal(imagePath, framePath);

            return [{
              safeSearchAnnotation: safeSearchAnnotation()
            }];
          }
        }
      }
    });

    const report = {
      inspector: 'LIRA_MEDIA_INSPECTOR',
      version: 2,
      jobId: '123e4567-e89b-42d3-a456-426614174000',
      state: 'valid',
      sha256: 'a'.repeat(64),

      metadata: {
        videoStreams: [{ index: 0 }],
        audioStreams: []
      },

      artifacts: {
        directory: root,

        frames: [{
          streamIndex: 0,
          files: [{
            name: frameName,
            path: framePath,
            sizeBytes: frameContent.length,
            sha256: frameHash
          }]
        }],

        audioSegments: []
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

    try {
      const result = await engine.moderate(report);

      assert.equal(googleCalls, 1);
      assert.equal(result.complete, true);
      assert.equal(result.decision, 'approved');
      assert.equal(result.checks.visual, 'passed');
      assert.equal(result.checks.audio, 'not_applicable');
      assert.equal(result.checks.secondaryVisual, 'not_applicable');
      assert.equal(result.checks.context, 'passed');
    } finally {
      await fs.rm(root, {
        recursive: true,
        force: true
      });
    }
  }
);
