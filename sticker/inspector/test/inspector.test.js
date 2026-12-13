'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');
const { execFile } = require('node:child_process');
const { promisify } = require('node:util');
const { inspectMediaFile } = require('../inspector.js');

const execFileAsync = promisify(execFile);

async function runFfmpeg(args) {
  await execFileAsync(process.env.FFMPEG_PATH || 'ffmpeg', [
    '-nostdin', '-hide_banner', '-loglevel', 'error', '-y', ...args
  ], { timeout: 30000, maxBuffer: 1024 * 1024 });
}

async function createHarness(t) {
  const root = await fs.mkdtemp(path.join(os.tmpdir(), 'lira-inspector-test-'));
  const inputRoot = path.join(root, 'input');
  const outputRoot = path.join(root, 'output');
  await fs.mkdir(inputRoot, { recursive: true, mode: 0o700 });
  await fs.mkdir(outputRoot, { recursive: true, mode: 0o700 });

  t.after(async () => fs.rm(root, { recursive: true, force: true }));

  return {
    root,
    inputRoot,
    outputRoot,
    options: {
      inputRoot,
      outputRoot,
      ffmpegPath: process.env.FFMPEG_PATH || 'ffmpeg',
      ffprobePath: process.env.FFPROBE_PATH || 'ffprobe',
      jobId: 'inspector-test-job'
    }
  };
}

async function createAudioVideo(h, filename = 'sample.mp4', duration = 1) {
  const file = path.join(h.inputRoot, filename);
  await runFfmpeg([
    '-f', 'lavfi', '-i', `color=c=blue:s=128x128:r=10:d=${duration}`,
    '-f', 'lavfi', '-i', `sine=frequency=440:sample_rate=44100:duration=${duration}`,
    '-shortest', '-c:v', 'mpeg4', '-pix_fmt', 'yuv420p', '-c:a', 'aac',
    '-movflags', '+faststart', file
  ]);
  return file;
}

async function createSilentVideo(h, filename = 'silent.mp4', duration = 1) {
  const file = path.join(h.inputRoot, filename);
  await runFfmpeg([
    '-f', 'lavfi', '-i', `color=c=green:s=128x128:r=10:d=${duration}`,
    '-an', '-c:v', 'mpeg4', '-pix_fmt', 'yuv420p', file
  ]);
  return file;
}

async function createAudioOnly(h, filename = 'audio-only.mp4', duration = 1) {
  const file = path.join(h.inputRoot, filename);
  await runFfmpeg([
    '-f', 'lavfi', '-i', `sine=frequency=440:sample_rate=44100:duration=${duration}`,
    '-vn', '-c:a', 'aac', file
  ]);
  return file;
}

test('1. valida MP4 real y extrae fotogramas y segmentos de audio', async t => {
  const h = await createHarness(t);
  const input = await createAudioVideo(h);
  const report = await inspectMediaFile(input, h.options);

  assert.equal(report.state, 'valid', JSON.stringify(report.error));
  assert.match(report.sha256, /^[a-f0-9]{64}$/);
  assert.equal(report.validation.signatureVerified, true);
  assert.equal(report.validation.metadataVerified, true);
  assert.equal(report.validation.decodingVerified, true);
  assert.equal(report.validation.integrityVerified, true);
  assert.equal(report.validation.framesExtracted, true);
  assert.equal(report.validation.audioExtracted, true);
  assert.equal(report.artifacts.frames.length, 1);
  assert.ok(report.artifacts.frames[0].files.length > 0);
  assert.equal(report.artifacts.audioSegments.length, 1);
  assert.ok(report.artifacts.audioSegments[0].files.length > 0);

  for (const item of report.artifacts.frames[0].files) {
    assert.match(item.sha256, /^[a-f0-9]{64}$/);
    assert.ok((await fs.stat(item.path)).isFile());
  }

  for (const item of report.artifacts.audioSegments[0].files) {
    assert.match(item.sha256, /^[a-f0-9]{64}$/);
    assert.ok((await fs.stat(item.path)).isFile());
  }
});

test('2. rechaza archivos ubicados fuera del directorio privado', async t => {
  const h = await createHarness(t);
  const input = await createAudioVideo(h);
  const outside = path.join(h.root, 'outside.mp4');
  await fs.copyFile(input, outside);

  const report = await inspectMediaFile(outside, h.options);

  assert.equal(report.state, 'invalid');
  assert.equal(report.error.code, 'PATH_OUTSIDE_ROOT');
});

test('3. rechaza enlaces simbólicos dentro del directorio de entrada', async t => {
  const h = await createHarness(t);
  const outside = path.join(h.root, 'outside.mp4');
  await createAudioVideo(h, 'source.mp4');
  await fs.copyFile(path.join(h.inputRoot, 'source.mp4'), outside);

  const link = path.join(h.inputRoot, 'linked.mp4');
  await fs.symlink(outside, link);

  const report = await inspectMediaFile(link, h.options);

  assert.equal(report.state, 'invalid');
  assert.equal(report.error.code, 'UNSAFE_FILE');
});

test('4. rechaza un contenedor de audio sin pista de vídeo', async t => {
  const h = await createHarness(t);
  const input = await createAudioOnly(h);
  const report = await inspectMediaFile(input, h.options);

  assert.equal(report.state, 'invalid');
  assert.equal(report.error.code, 'VIDEO_TRACK_MISSING');
});

test('5. acepta un vídeo real sin pista de audio', async t => {
  const h = await createHarness(t);
  const input = await createSilentVideo(h);
  const report = await inspectMediaFile(input, h.options);

  assert.equal(report.state, 'valid', JSON.stringify(report.error));
  assert.equal(report.metadata.audioStreams.length, 0);
  assert.equal(report.validation.framesExtracted, true);
  assert.equal(report.validation.audioExtracted, true);
  assert.deepEqual(report.artifacts.audioSegments, []);
});

test('6. rechaza un MP4 truncado o no decodificable', async t => {
  const h = await createHarness(t);
  const input = path.join(h.inputRoot, 'truncated.mp4');

  const header = Buffer.alloc(24);
  header.writeUInt32BE(16, 0);
  header.write('ftyp', 4, 'ascii');
  header.write('isom', 8, 'ascii');
  await fs.writeFile(input, header);

  const report = await inspectMediaFile(input, h.options);

  assert.ok(['corrupted', 'unsupported'].includes(report.state));
  assert.notEqual(report.state, 'valid');
});

test('7. rechaza una firma de contenedor desconocida', async t => {
  const h = await createHarness(t);
  const input = path.join(h.inputRoot, 'unknown.bin');

  await fs.writeFile(input, Buffer.from('not-a-supported-media-container'));

  const report = await inspectMediaFile(input, h.options);

  assert.equal(report.state, 'unsupported');
  assert.equal(report.error.code, 'UNKNOWN_CONTAINER');
});

test('8. rechaza directorios privados de entrada y salida solapados', async t => {
  const h = await createHarness(t);
  const input = await createAudioVideo(h);
  const nestedOutput = path.join(h.inputRoot, 'nested-output');
  await fs.mkdir(nestedOutput);

  const report = await inspectMediaFile(input, {
    ...h.options,
    outputRoot: nestedOutput
  });

  assert.equal(report.state, 'failed');
  assert.equal(report.error.code, 'DIRECTORIES_OVERLAP');
});

test('9. rechaza una duración superior al límite configurado', async t => {
  const h = await createHarness(t);
  const input = await createAudioVideo(h, 'too-long.mp4', 2);

  const report = await inspectMediaFile(input, {
    ...h.options,
    limits: { maxDurationSeconds: 1 }
  });
    assert.equal(report.state, 'invalid');
  assert.equal(report.error.code, 'DURATION_LIMIT');
});

test('10. extrae hasta cuatro fotogramas por segundo en una pista de vídeo', async t => {
  const h = await createHarness(t);
  const input = await createSilentVideo(h, 'four-fps.mp4', 3);
  const report = await inspectMediaFile(input, h.options);

  assert.equal(report.state, 'valid', JSON.stringify(report.error));
  assert.equal(report.artifacts.frames.length, 1);
  assert.equal(report.artifacts.frames[0].files.length, 12);
});

test('11. limita el presupuesto de fotogramas por trabajo', async t => {
  const h = await createHarness(t);
  const input = await createSilentVideo(h, 'budget.mp4', 3);
  const report = await inspectMediaFile(input, {
    ...h.options,
    limits: { maxFrames: 5 }
  });

  assert.equal(report.state, 'valid', JSON.stringify(report.error));
  assert.equal(report.artifacts.frames[0].files.length, 5);
});
