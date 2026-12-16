'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');

const {
  createLocalVisualAnalyzer
} = require('../local-visual-analyzer');

async function createFrame(t) {
  const directory = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-visual-diagnostic-')
  );
  const imagePath = path.join(directory, 'frame-001.jpg');
  await fs.writeFile(imagePath, Buffer.from('test-frame-content'));

  t.after(async () => {
    await fs.rm(directory, { recursive: true, force: true });
  });

  return imagePath;
}

test('conserva clase y confianza de un fotograma SFW aprobado', async t => {
  const imagePath = await createFrame(t);
  const analyzer = createLocalVisualAnalyzer({
    classifier: {
      async analyzeImage() {
        return {
          status: 'passed',
          categories: [],
          label: 'SFW',
          confidence: 0.9732
        };
      }
    }
  });

  const result = await analyzer(imagePath, { streamIndex: 0 });

  assert.equal(result.status, 'passed');
  assert.ok(result.categories.includes('VISUAL_SCORE:frame-001.jpg:SFW:0.9732'));
});

test('conserva el diagnóstico cuando el fotograma queda en revisión', async t => {
  const imagePath = await createFrame(t);
  const analyzer = createLocalVisualAnalyzer({
    classifier: {
      async analyzeImage() {
        return {
          status: 'review',
          categories: ['VISUAL_CLASSIFICATION_UNCERTAIN'],
          label: 'NSFW',
          confidence: 0.4217
        };
      }
    }
  });

  const result = await analyzer(imagePath);

  assert.equal(result.status, 'review');
  assert.ok(result.categories.includes('VISUAL_CLASSIFICATION_UNCERTAIN'));
  assert.ok(result.categories.includes('VISUAL_SCORE:frame-001.jpg:NSFW:0.4217'));
});

test('conserva el diagnóstico de una detección de alta confianza', async t => {
  const imagePath = await createFrame(t);
  const analyzer = createLocalVisualAnalyzer({
    classifier: {
      async analyzeImage() {
        return {
          status: 'failed',
          categories: ['VISUAL_NSFL_DETECTED'],
          label: 'NSFL',
          confidence: 0.9911
        };
      }
    }
  });

  const result = await analyzer(imagePath);

  assert.equal(result.status, 'failed');
  assert.ok(result.categories.includes('VISUAL_NSFL_DETECTED'));
  assert.ok(result.categories.includes('VISUAL_SCORE:frame-001.jpg:NSFL:0.9911'));
});

test('no registra puntuaciones inválidas como diagnóstico', async t => {
  const imagePath = await createFrame(t);
  const analyzer = createLocalVisualAnalyzer({
    classifier: {
      async analyzeImage() {
        return {
          status: 'review',
          categories: ['VISUAL_CLASSIFICATION_UNCERTAIN'],
          label: 'SFW',
          confidence: 1.5
        };
      }
    }
  });

  const result = await analyzer(imagePath);

  assert.equal(result.status, 'review');
  assert.deepEqual(result.categories, ['VISUAL_CLASSIFICATION_UNCERTAIN']);
});

test('un error del clasificador permanece en revisión', async t => {
  const imagePath = await createFrame(t);
  const analyzer = createLocalVisualAnalyzer({
    classifier: {
      async analyzeImage() {
        throw new Error('model unavailable');
      }
    }
  });

  const result = await analyzer(imagePath);

  assert.equal(result.status, 'review');
  assert.deepEqual(result.categories, ['LOCAL_VISUAL_CLASSIFIER_FAILED']);
});
