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
  'Google Vision analiza 17 fotogramas en lotes de 16 y 1',
  async () => {
    const root = await fs.mkdtemp(
      path.join(os.tmpdir(), 'lira-google-pipeline-')
    );

    try {
      const videoDirectory = path.join(
        root,
        'video-stream-0'
      );

      await fs.mkdir(videoDirectory);

      const frames = [];

      for (let index = 0; index < 17; index += 1) {
        const frameName =
          `frame-${String(index + 1).padStart(3, '0')}.jpg`;

        const framePath = path.join(
          videoDirectory,
          frameName
        );

        const frameContent = Buffer.from(
          `lira-google-vision-frame-${index + 1}`
        );

        await fs.writeFile(framePath, frameContent);

        const frameHash = crypto
          .createHash('sha256')
          .update(frameContent)
          .digest('hex');

        frames.push({
          name: frameName,
          path: framePath,
          sizeBytes: frameContent.length,
          sha256: frameHash
        });
      }

      const batchSizes = [];

      const engine = createDefaultModerationEngine({
        googleVisionOptions: {
          client: {
            batchAnnotateImages: async request => {
              const requests = request.requests;

              batchSizes.push(requests.length);

              assert.ok(requests.length <= 16);

              for (const item of requests) {
                assert.ok(
                  Buffer.isBuffer(item.image.content)
                );

                assert.equal(
                  item.features[0].type,
                  'SAFE_SEARCH_DETECTION'
                );
              }

              return [{
                responses: requests.map(() => ({
                  safeSearchAnnotation: safeSearchAnnotation()
                }))
              }];
            },

            safeSearchDetection: async () => {
              assert.fail(
                'El motor debía utilizar batchAnnotateImages().'
              );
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
            files: frames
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

      const result = await engine.moderate(report);

      assert.deepEqual(batchSizes, [16, 1]);
      assert.equal(result.complete, true);
      assert.equal(result.decision, 'approved');
      assert.equal(result.checks.visual, 'passed');
      assert.equal(result.checks.audio, 'not_applicable');
      assert.equal(
        result.checks.secondaryVisual,
        'not_applicable'
      );
      assert.equal(result.checks.context, 'passed');
    } finally {
      await fs.rm(root, {
        recursive: true,
        force: true
      });
    }
  }
);
