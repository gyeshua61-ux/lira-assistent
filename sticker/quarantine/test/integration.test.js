'use strict';

const test = require('node:test');
const assert = require('node:assert/strict');
const fs = require('node:fs/promises');
const os = require('node:os');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');
const { createReadStream } = require('node:fs');

const {
  createQuarantine,
  STATES
} = require('../quarantine');

function runCommand(binary, args, options = {}) {
  return new Promise((resolve, reject) => {
    const child = spawn(binary, args, {
      shell: false,
      stdio: ['ignore', 'pipe', 'pipe'],
      ...options
    });

    let stdout = '';
    let stderr = '';

    child.stdout.on('data', chunk => {
      stdout += chunk.toString();
    });

    child.stderr.on('data', chunk => {
      stderr += chunk.toString();
    });

    child.once('error', reject);

    child.once('close', code => {
      if (code !== 0) {
        reject(new Error(
          `${binary} terminó con código ${code}: ${stderr.slice(0, 3000)}`
        ));
        return;
      }

      resolve({ stdout, stderr });
    });
  });
}

async function sha256File(filePath) {
  const content = await fs.readFile(filePath);

  return crypto
    .createHash('sha256')
    .update(content)
    .digest('hex');
}

async function createHarness(t) {
  const base = await fs.mkdtemp(
    path.join(os.tmpdir(), 'lira-sticker-integration-')
  );

  await fs.chmod(base, 0o700);

  const rootDir = path.join(base, 'quarantine');
  const outputRoot = path.join(base, 'inspection-output');
  const fixtureRoot = path.join(base, 'fixtures');

  await fs.mkdir(outputRoot, { mode: 0o700 });
  await fs.mkdir(fixtureRoot, { mode: 0o700 });

  const quarantine = createQuarantine({ rootDir });

  await quarantine.init();

  t.after(async () => {
    await fs.rm(base, {
      recursive: true,
      force: true
    });
  });

  return {
    base,
    rootDir,
    outputRoot,
    fixtureRoot,
    quarantine
  };
}

async function createMp4Fixture(directory) {
  const output = path.join(directory, 'integration-video.mp4');

  await runCommand('ffmpeg', [
    '-nostdin',
    '-hide_banner',
    '-loglevel', 'error',
    '-f', 'lavfi',
    '-i', 'testsrc2=duration=2:size=320x240:rate=10',
    '-f', 'lavfi',
    '-i', 'sine=frequency=1000:duration=2',
    '-map', '0:v:0',
    '-map', '1:a:0',
    '-c:v', 'mpeg4',
    '-q:v', '5',
    '-pix_fmt', 'yuv420p',
    '-c:a', 'aac',
    '-b:a', '64k',
    '-shortest',
    '-movflags', '+faststart',
    output
  ]);

  const stat = await fs.stat(output);

  assert.equal(stat.isFile(), true);
  assert.ok(stat.size > 0);

  return output;
}

test(
  'integración real: inspector y cuarentena procesan MP4 con vídeo y audio',
  { timeout: 180_000 },
  async t => {
    const h = await createHarness(t);

    const fixture = await createMp4Fixture(h.fixtureRoot);
    const originalHash = await sha256File(fixture);
    const originalSize = (await fs.stat(fixture)).size;

    const job = await h.quarantine.receiveFile({
      ownerId: 'integration-test-user',
      source: createReadStream(fixture)
    });

    assert.equal(job.state, STATES.QUARANTINED);
    assert.equal(job.sha256, originalHash);
    assert.equal(job.sizeBytes, originalSize);

    const inspected = await h.quarantine.runInspection(job.id, {
      inspectorOutputRoot: h.outputRoot
    });

    assert.equal(
      inspected.state,
      STATES.INSPECTED,
      `La inspección falló: ${JSON.stringify(inspected.error)}`
    );

    const stored = await h.quarantine.getJob(
      job.id,
      'integration-test-user'
    );

    assert.equal(stored.state, STATES.INSPECTED);
    assert.equal(stored.sha256, originalHash);

    assert.equal(
      stored.inspection.inspector,
      'LIRA_MEDIA_INSPECTOR'
    );

    assert.equal(stored.inspection.version, 2);

    assert.ok(stored.inspection.metadata);
    assert.ok(
      stored.inspection.metadata.videoStreams.length > 0,
      'El inspector debe detectar al menos una pista de vídeo.'
    );

    assert.ok(
      stored.inspection.metadata.audioStreams.length > 0,
      'El inspector debe detectar al menos una pista de audio.'
    );

    assert.equal(
      stored.inspection.validation.signatureVerified,
      true
    );

    assert.equal(
      stored.inspection.validation.metadataVerified,
      true
    );

    assert.equal(
      stored.inspection.validation.decodingVerified,
      true
    );

    assert.equal(
      stored.inspection.validation.integrityVerified,
      true
    );

    assert.equal(
      stored.inspection.validation.framesExtracted,
      true
    );

    assert.equal(
      stored.inspection.validation.audioExtracted,
      true
    );

    const recordPath = path.join(
      h.rootDir,
      'records',
      `${job.id}.json`
    );

    const record = JSON.parse(
      await fs.readFile(recordPath, 'utf8')
    );

    const inspection = record.inspection;

    assert.ok(
      path.isAbsolute(inspection.artifactsDirectory),
      'La ruta de artefactos debe ser absoluta.'
    );

    assert.ok(
      Array.isArray(inspection.artifactManifest),
      'Debe existir el manifiesto de artefactos.'
    );

    assert.ok(
      inspection.artifactManifest.length >= 3,
      'El manifiesto debe incluir original, fotogramas y audio.'
    );

    const artifactDirectory = inspection.artifactsDirectory;

    const snapshot = path.join(
      artifactDirectory,
      'source.media'
    );

    assert.equal(
      await sha256File(snapshot),
      originalHash,
      'La copia privada debe conservar el SHA-256 original.'
    );

    const manifestNames = inspection.artifactManifest.map(
      item => item.relativePath
    );

    assert.ok(manifestNames.includes('source.media'));

    assert.ok(
      manifestNames.some(name =>
        name.startsWith('video-stream-') &&
        name.endsWith('.jpg')
      ),
      'El manifiesto debe contener fotogramas extraídos.'
    );

    assert.ok(
      manifestNames.some(name =>
        name.startsWith('audio-stream-') &&
        name.endsWith('.wav')
      ),
      'El manifiesto debe contener segmentos de audio.'
    );

    for (const item of inspection.artifactManifest) {
      const artifactPath = path.join(
        artifactDirectory,
        ...item.relativePath.split('/')
      );

      const stat = await fs.stat(artifactPath);

      assert.equal(stat.size, item.sizeBytes);

      assert.equal(
        await sha256File(artifactPath),
        item.sha256,
        `SHA-256 incorrecto en ${item.relativePath}`
      );
    }

    const outputEntries = await fs.readdir(h.outputRoot);

    assert.ok(
      outputEntries.some(name => name.startsWith('lira-inspect-')),
      'Debe existir el directorio generado por el inspector real.'
    );
  }
);
