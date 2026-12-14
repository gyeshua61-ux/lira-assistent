'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const path = require('node:path');

const {
  createStickerModerationPipeline
} = require('../pipeline');

const { STATES } = require('../../quarantine/quarantine');

const HASH = 'a'.repeat(64);
const OUTPUT_ROOT = path.resolve('/tmp/lira-inspector-output');
const JOB_ID = '123e4567-e89b-42d3-a456-426614174000';

function createHarness(options = {}) {
  const calls = [];
  let storedResult = null;
  let moderationCalls = 0;

  const quarantine = {
    async runInspection(jobId, runOptions) {
      calls.push('inspection');

      if (options.captureReport !== false) {
        await runOptions.inspect('/tmp/input.media', {
          jobId,
          inputRoot: '/tmp/input',
          outputRoot: OUTPUT_ROOT
        });
      }

      return {
        id: jobId,
        sha256: HASH,
        state: options.inspectionState || STATES.INSPECTED
      };
    },

    async beginModeration(jobId) {
      calls.push('beginModeration');

      return {
        id: jobId,
        sha256: HASH,
        state: STATES.MODERATING
      };
    },

    async recordModeration(jobId, result) {
      calls.push('recordModeration');
      storedResult = result;

      if (
        result.complete !== true ||
        result.sha256 !== HASH ||
        !['approved', 'rejected'].includes(result.decision)
      ) {
        return { id: jobId, state: STATES.FAILED };
      }

      return {
        id: jobId,
        state: result.decision === 'approved'
          ? STATES.APPROVED
          : STATES.REJECTED
      };
    }
  };

  const inspectionReport = {
    inspector: 'LIRA_MEDIA_INSPECTOR',
    version: 2,
    state: 'valid',
    sha256: HASH
  };

  const moderationEngine = {
    async moderate() {
      moderationCalls++;

      if (options.moderationThrows) {
        throw new Error('Simulated analyzer failure');
      }

      return options.moderationResult || {
        sha256: HASH,
        complete: true,
        decision: 'approved',
        engine: 'TEST_ENGINE',
        engineVersion: '1.0.0',
        checks: {
          visual: 'passed',
          audio: 'not_applicable',
          context: 'passed'
        },
        categories: []
      };
    }
  };

  const pipeline = createStickerModerationPipeline({
    quarantine,
    moderationEngine,
    inspectorOutputRoot: OUTPUT_ROOT,

    inspector: async (_filePath, runtimeOptions) => ({
      ...inspectionReport,
      jobId: options.wrongReportJobId
        ? '123e4567-e89b-42d3-a456-426614174001'
        : runtimeOptions.jobId
    })
  });

  return {
    pipeline,
    calls,
    getStoredResult: () => storedResult,
    getModerationCalls: () => moderationCalls
  };
}

test('rechaza dependencias incompletas', () => {
  assert.throws(
    () => createStickerModerationPipeline({
      quarantine: {},
      moderationEngine: {},
      inspectorOutputRoot: OUTPUT_ROOT
    }),
    { code: 'QUARANTINE_METHOD_MISSING' }
  );
});

test('procesa inspección y moderación hasta aprobación', async () => {
  const harness = createHarness();

  const result = await harness.pipeline.process(JOB_ID);

  assert.equal(result.state, STATES.APPROVED);

  assert.deepEqual(harness.calls, [
    'inspection',
    'beginModeration',
    'recordModeration'
  ]);

  assert.equal(harness.getStoredResult().decision, 'approved');
  assert.equal(harness.getModerationCalls(), 1);
});

test('detiene el flujo cuando la inspección falla', async () => {
  const harness = createHarness({
    inspectionState: STATES.FAILED
  });

  const result = await harness.pipeline.process(JOB_ID);

  assert.equal(result.state, STATES.FAILED);
  assert.equal(result.stage, 'inspection');
  assert.deepEqual(harness.calls, ['inspection']);
  assert.equal(harness.getStoredResult(), null);
  assert.equal(harness.getModerationCalls(), 0);
});

test('no aprueba si no se captura el informe', async () => {
  const harness = createHarness({
    captureReport: false
  });

  const result = await harness.pipeline.process(JOB_ID);

  assert.equal(result.state, STATES.FAILED);
  assert.equal(harness.getStoredResult().complete, false);
  assert.notEqual(harness.getStoredResult().decision, 'approved');
  assert.equal(harness.getModerationCalls(), 0);
});

test('no usa informes pertenecientes a otro trabajo', async () => {
  const harness = createHarness({
    wrongReportJobId: true
  });

  const result = await harness.pipeline.process(JOB_ID);

  assert.equal(result.state, STATES.FAILED);
  assert.equal(harness.getStoredResult().complete, false);
  assert.equal(harness.getModerationCalls(), 0);
});

test('un error del motor nunca produce aprobación', async () => {
  const harness = createHarness({
    moderationThrows: true
  });

  const result = await harness.pipeline.process(JOB_ID);

  assert.equal(result.state, STATES.FAILED);
  assert.equal(harness.getStoredResult().complete, false);
  assert.notEqual(harness.getStoredResult().decision, 'approved');
  assert.equal(harness.getModerationCalls(), 1);
});

test('rechaza identificadores que no son UUID', async () => {
  const harness = createHarness();

  await assert.rejects(
    () => harness.pipeline.process('../invalid'),
    { code: 'INVALID_JOB_ID' }
  );

  assert.deepEqual(harness.calls, []);
});
