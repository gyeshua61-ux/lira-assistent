'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const path = require('node:path');
const os = require('node:os');
const { inspectMediaFile } = require('../inspector.js');

const validMetadata = {
  format: {
    format_name: 'mov,mp4,m4a,3gp,3g2,mj2',
    duration: '4.5'
  },
  streams: [
    {
      index: 0,
      codec_type: 'video',
      codec_name: 'h264',
      width: 512,
      height: 512,
      avg_frame_rate: '30/1',
      r_frame_rate: '30/1',
      duration: '4.5'
    },
    {
      index: 1,
      codec_type: 'audio',
      codec_name: 'aac',
      sample_rate: '48000',
      channels: 2,
      duration: '4.5'
    }
  ]
};

async function createHarness(
  t,
  metadata = validMetadata,
  ffmpegExitCode = 0
) {
  const root = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-inspector-')
  );

  const input = path.join(root, 'sample.mp4');
  const ffprobe = path.join(root, 'ffprobe-mock');
  const ffmpeg = path.join(root, 'ffmpeg-mock');

  const header = Buffer.alloc(24);
  header.writeUInt32BE(16, 0);
  header.write('ftyp', 4, 'ascii');
  header.write('isom', 8, 'ascii');

  await fs.writeFile(input, header);

  const probeSource =
    `#!/usr/bin/env node\n` +
    `process.stdout.write(${JSON.stringify(
      JSON.stringify(metadata)
    )});\n`;

  const ffmpegSource =
    `#!/usr/bin/env node\n` +
    `process.exit(${Number(ffmpegExitCode)});\n`;

  await fs.writeFile(ffprobe, probeSource, { mode: 0o755 });
  await fs.writeFile(ffmpeg, ffmpegSource, { mode: 0o755 });

  await fs.chmod(ffprobe, 0o755);
  await fs.chmod(ffmpeg, 0o755);

  t.after(async () => {
    await fs.rm(root, { recursive: true, force: true });
  });

  return {
    root,
    input,
    options: {
      inputRoot: root,
      ffprobePath: ffprobe,
      ffmpegPath: ffmpeg,
      jobId: 'test-job-001'
    }
  };
}

test(
  'acepta un archivo cuando firma, metadatos y decodificación pasan',
  async t => {
    const h = await createHarness(t);
    const report = await inspectMediaFile(h.input, h.options);

    assert.equal(report.state, 'valid');
    assert.equal(report.validation.signatureVerified, true);
    assert.equal(report.validation.metadataVerified, true);
    assert.equal(report.validation.decodingVerified, true);
    assert.equal(report.validation.integrityVerified, true);
    assert.match(report.sha256, /^[a-f0-9]{64}$/);
    assert.equal(report.metadata.videoStreams.length, 1);
    assert.equal(report.metadata.audioStreams.length, 1);
  }
);

test(
  'rechaza archivos fuera del directorio privado',
  async t => {
    const h = await createHarness(t);
    const outside = path.join(
      os.tmpdir(),
      `outside-${Date.now()}.mp4`
    );

    await fs.copyFile(h.input, outside);

    t.after(async () => {
      await fs.rm(outside, { force: true });
    });

    const report = await inspectMediaFile(outside, h.options);

    assert.equal(report.state, 'invalid');
    assert.equal(report.error.code, 'PATH_OUTSIDE_ROOT');
  }
);

test(
  'rechaza contenido sin pista de vídeo',
  async t => {
    const metadata = {
      format: validMetadata.format,
      streams: [
        {
          index: 0,
          codec_type: 'audio',
          codec_name: 'aac',
          duration: '4.5'
        }
      ]
    };

    const h = await createHarness(t, metadata);
    const report = await inspectMediaFile(h.input, h.options);

    assert.equal(report.state, 'invalid');
    assert.equal(report.error.code, 'VIDEO_TRACK_MISSING');
  }
);

test(
  'no marca como válido un archivo cuya decodificación falla',
  async t => {
    const h = await createHarness(t, validMetadata, 1);
    const report = await inspectMediaFile(h.input, h.options);

    assert.equal(report.state, 'corrupted');
    assert.equal(report.validation.decodingVerified, false);
  }
);

test(
  'rechaza una firma de contenedor desconocida',
  async t => {
    const h = await createHarness(t);

    await fs.writeFile(
      h.input,
      Buffer.from('not-a-video-file')
    );

    const report = await inspectMediaFile(h.input, h.options);

    assert.equal(report.state, 'unsupported');
    assert.equal(report.error.code, 'UNKNOWN_CONTAINER');
  }
);
