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

const {
  createOnnxVisualClassifier
} = require('../local-visual-classifier');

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

function makeVisualClassifier(probabilities) {
  const capture = {};
  const pixels = Buffer.alloc(224 * 224 * 3);

  pixels[0] = 10;
  pixels[1] = 20;
  pixels[2] = 30;

  const sharpFactory = (imagePath, sharpOptions) => {
    capture.imagePath = imagePath;
    capture.sharpOptions = sharpOptions;

    const pipeline = {
      rotate() {
        capture.rotated = true;
        return this;
      },

      resize(width, height, options) {
        capture.resize = { width, height, options };
        return this;
      },

      toColourspace(value) {
        capture.colourspace = value;
        return this;
      },

      removeAlpha() {
        capture.removedAlpha = true;
        return this;
      },

      raw() {
        capture.raw = true;
        return this;
      },

      async toBuffer() {
        return {
          data: pixels,
          info: {
            width: 224,
            height: 224,
            channels: 3
          }
        };
      }
    };

    return pipeline;
  };

  class FakeTensor {
    constructor(type, data, dims) {
      this.type = type;
      this.data = data;
      this.dims = dims;
    }
  }

  const session = {
    inputNames: ['image'],
    outputNames: ['probabilities'],

    async run(input) {
      capture.tensor = input.image;

      return {
        probabilities: {
          dims: [1, 3],
          data: Float32Array.from(probabilities)
        }
      };
    }
  };

  const classifier = createOnnxVisualClassifier({
    loadSession: async name => {
      assert.equal(name, 'visual');
      return session;
    },
    sharpFactory,
    runtime: {
      Tensor: FakeTensor
    }
  });

  return {
    classifier,
    capture
  };
}

test(
  'el clasificador prepara RGB en formato CHW y pasa SFW con confianza alta',
  async () => {
    const { classifier, capture } =
      makeVisualClassifier([0.01, 0.02, 0.97]);

    const result = await classifier.analyzeImage(
      '/tmp/lira-frame.jpg'
    );

    assert.equal(result.status, 'passed');
    assert.equal(result.label, 'SFW');

    assert.equal(capture.resize.width, 224);
    assert.equal(capture.resize.height, 224);
    assert.equal(capture.resize.options.kernel, 'linear');
    assert.equal(capture.colourspace, 'srgb');

    assert.equal(capture.tensor.type, 'float32');
    assert.deepEqual(
      capture.tensor.dims,
      [1, 3, 224, 224]
    );

    assert.equal(capture.tensor.data[0], 10);
    assert.equal(capture.tensor.data[224 * 224], 20);
    assert.equal(capture.tensor.data[2 * 224 * 224], 30);
  }
);

test(
  'el clasificador rechaza NSFW y NSFL con confianza alta',
  async () => {
    const cases = [
      {
        probabilities: [0.02, 0.95, 0.03],
        category: 'VISUAL_NSFW_DETECTED'
      },
      {
        probabilities: [0.94, 0.03, 0.03],
        category: 'VISUAL_NSFL_DETECTED'
      }
    ];

    for (const item of cases) {
      const { classifier } =
        makeVisualClassifier(item.probabilities);

      const result = await classifier.analyzeImage(
        '/tmp/lira-frame.jpg'
      );

      assert.equal(result.status, 'failed');
      assert.ok(result.categories.includes(item.category));
    }
  }
);

test(
  'el clasificador deja en revisión las probabilidades ambiguas',
  async () => {
    const { classifier } =
      makeVisualClassifier([0.42, 0.37, 0.21]);

    const result = await classifier.analyzeImage(
      '/tmp/lira-frame.jpg'
    );

    assert.equal(result.status, 'review');

    assert.ok(
      result.categories.includes(
        'VISUAL_CLASSIFICATION_UNCERTAIN'
      )
    );
  }
);

test(
  'el motor local no aprueba si el fotograma no se puede interpretar',
  async t => {
    const report = await createReport(t);
    const engine = createLocalModerationEngine();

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

test(
  'el audio queda en revisión si el modelo acústico no está disponible',
  async t => {
    const report = await createReport(t, {
      withAudio: true
    });

    const engine = createLocalModerationEngine({
      audioClassifier: {
        async analyzeAudioSegment() {
          throw new Error('YAMNet model unavailable');
        }
      }
    });

    const result = await engine.moderate(report);

    assert.equal(result.decision, 'review_required');
    assert.equal(result.checks.audio, 'review');

    assert.ok(
      result.categories.includes(
        'LOCAL_AUDIO_CLASSIFIER_FAILED'
      )
    );
  }
);

test(
  'utiliza clasificadores locales, Whisper y análisis de texto configurados',
  async t => {
    const report = await createReport(t, {
      withAudio: true
    });

    const calls = {
      visual: 0,
      audio: 0,
      whisper: 0,
      text: 0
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
      },

      whisperTranscriber: {
        async transcribeAudioSegment(audioPath) {
          calls.whisper += 1;

          assert.equal(typeof audioPath, 'string');

          return {
            status: 'passed',
            text: 'Audio normal.',
            categories: []
          };
        }
      },

      textAnalyzer: {
        async analyzeText(text) {
          calls.text += 1;

          assert.equal(text, 'Audio normal.');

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
    assert.equal(calls.whisper, 1);
    assert.equal(calls.text, 1);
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
