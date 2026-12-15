'use strict';

const fs = require('node:fs/promises');
const fsNative = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');

const ENGINE_NAME = 'LIRA_STICKER_MODERATION';
const ENGINE_VERSION = '1.1.0';
const HASH_PATTERN = /^[a-f0-9]{64}$/i;
const MAX_VISUAL_FILES_PER_STREAM = 1200;
const MAX_AUDIO_FILES_PER_STREAM = 30;
const MAX_CATEGORIES = 50;
const MAX_CATEGORY_LENGTH = 100;

class ModerationError extends Error {
  constructor(code, message) {
    super(message);
    this.name = 'ModerationError';
    this.code = code;
  }
}

function isObject(value) {
  return Boolean(value) &&
    typeof value === 'object' &&
    !Array.isArray(value);
}

function isHash(value) {
  return typeof value === 'string' &&
    HASH_PATTERN.test(value);
}

function isInside(parent, candidate) {
  const relative = path.relative(parent, candidate);

  return relative !== '' &&
    !relative.startsWith(`..${path.sep}`) &&
    relative !== '..' &&
    !path.isAbsolute(relative);
}

function normalizeAnalyzerResult(result, label) {
  if (
    !isObject(result) ||
    !['passed', 'failed', 'review'].includes(result.status)
  ) {
    throw new ModerationError(
      'ANALYZER_RESULT_INVALID',
      `El analizador ${label} devolvió un resultado inválido.`
    );
  }

  const categories = Array.isArray(result.categories)
    ? result.categories
        .slice(0, MAX_CATEGORIES)
        .map(value =>
          String(value).slice(0, MAX_CATEGORY_LENGTH)
        )
    : [];

  return Object.freeze({
    status: result.status,
    categories
  });
}

function combineResults(results) {
  if (!results.length) return 'review';

  if (results.some(result => result.status === 'failed')) {
    return 'failed';
  }

  if (results.some(result => result.status === 'review')) {
    return 'review';
  }

  return 'passed';
}

function getAnalyzerFunction(analyzer) {
  if (typeof analyzer === 'function') {
    return analyzer;
  }

  if (
    isObject(analyzer) &&
    typeof analyzer.analyze === 'function'
  ) {
    return analyzer.analyze.bind(analyzer);
  }

  return null;
}

async function sha256File(filePath) {
  const hash = crypto.createHash('sha256');

  const stream = fsNative.createReadStream(filePath, {
    flags: 'r'
  });

  for await (const chunk of stream) {
    hash.update(chunk);
  }

  return hash.digest('hex');
}

async function verifyArtifact(
  file,
  expectedDirectory,
  expectedPrefix,
  expectedExtension
) {
  if (
    !isObject(file) ||
    typeof file.name !== 'string' ||
    typeof file.path !== 'string' ||
    !path.isAbsolute(file.path) ||
    !Number.isSafeInteger(file.sizeBytes) ||
    file.sizeBytes <= 0 ||
    !isHash(file.sha256)
  ) {
    throw new ModerationError(
      'ARTIFACT_REPORT_INVALID',
      'Un artefacto no tiene metadatos válidos.'
    );
  }

  if (
    path.basename(file.name) !== file.name ||
    !file.name.startsWith(expectedPrefix) ||
    !file.name.endsWith(expectedExtension) ||
    path.resolve(file.path) !==
      path.resolve(expectedDirectory, file.name)
  ) {
    throw new ModerationError(
      'ARTIFACT_PATH_INVALID',
      'La ruta de un artefacto no coincide con su grupo.'
    );
  }

  const stat = await fs.lstat(file.path);

  if (
    !stat.isFile() ||
    stat.isSymbolicLink() ||
    stat.size !== file.sizeBytes
  ) {
    throw new ModerationError(
      'ARTIFACT_FILE_INVALID',
      'Un artefacto no es un archivo regular íntegro.'
    );
  }

  const actualHash = await sha256File(file.path);

  if (actualHash !== file.sha256) {
    throw new ModerationError(
      'ARTIFACT_HASH_MISMATCH',
      'El hash de un artefacto no coincide con el informe.'
    );
  }

  return Object.freeze({
    path: file.path,
    sha256: actualHash,
    sizeBytes: stat.size
  });
}

async function verifyInspectionReport(report) {
  if (
    !isObject(report) ||
    report.inspector !== 'LIRA_MEDIA_INSPECTOR' ||
    report.version !== 2 ||
    report.state !== 'valid' ||
    !isHash(report.sha256) ||
    !isObject(report.metadata) ||
    !isObject(report.artifacts) ||
    !isObject(report.validation)
  ) {
    throw new ModerationError(
      'INSPECTION_REPORT_INVALID',
      'El informe del inspector no es válido.'
    );
  }

  const requiredFlags = [
    'signatureVerified',
    'metadataVerified',
    'decodingVerified',
    'integrityVerified',
    'framesExtracted',
    'audioExtracted'
  ];
  if (!requiredFlags.every(key =>
    report.validation[key] === true
  )) {
    throw new ModerationError(
      'INSPECTION_INCOMPLETE',
      'La inspección multimedia no está completa.'
    );
  }
    const { videoStreams, audioStreams } = report.metadata;

  const {
    directory,
    frames,
    audioSegments
  } = report.artifacts;

  if (
    !Array.isArray(videoStreams) ||
    videoStreams.length === 0 ||
    !Array.isArray(audioStreams) ||
    !Array.isArray(frames) ||
    !Array.isArray(audioSegments) ||
    frames.length !== videoStreams.length ||
    audioSegments.length !== audioStreams.length ||
    typeof directory !== 'string' ||
    !path.isAbsolute(directory)
  ) {
    throw new ModerationError(
      'INSPECTION_GROUPS_INVALID',
      'Los grupos extraídos no coinciden con las pistas.'
    );
  }

  const realDirectory = await fs.realpath(directory);
  const directoryStat = await fs.lstat(realDirectory);

  if (
    !directoryStat.isDirectory() ||
    directoryStat.isSymbolicLink() ||
    realDirectory !== directory
  ) {
    throw new ModerationError(
      'ARTIFACT_DIRECTORY_UNSAFE',
      'El directorio de artefactos no es seguro.'
    );
  }

  const allArtifacts = [];
  const seenVideo = new Set();

  for (const group of frames) {
    if (
      !isObject(group) ||
      !Number.isSafeInteger(group.streamIndex) ||
      !Array.isArray(group.files) ||
      group.files.length === 0 ||
      group.files.length > MAX_VISUAL_FILES_PER_STREAM ||
      seenVideo.has(group.streamIndex)
    ) {
      throw new ModerationError(
        'VIDEO_GROUP_INVALID',
        'Un grupo de fotogramas no es válido.'
      );
    }

    seenVideo.add(group.streamIndex);

    const expected = path.join(
      realDirectory,
      `video-stream-${group.streamIndex}`
    );

    const groupReal = await fs.realpath(expected);

    if (
      groupReal !== expected ||
      !isInside(realDirectory, groupReal)
    ) {
      throw new ModerationError(
        'VIDEO_DIRECTORY_INVALID',
        'La carpeta de fotogramas no es segura.'
      );
    }

    for (const file of group.files) {
      allArtifacts.push({
        kind: 'visual',
        streamIndex: group.streamIndex,
        file: await verifyArtifact(
          file,
          expected,
          'frame-',
          '.jpg'
        )
      });
    }
  }

  const seenAudio = new Set();

  for (const group of audioSegments) {
    if (
      !isObject(group) ||
      !Number.isSafeInteger(group.streamIndex) ||
      !Array.isArray(group.files) ||
      group.files.length === 0 ||
      group.files.length > MAX_AUDIO_FILES_PER_STREAM ||
      seenAudio.has(group.streamIndex)
    ) {
      throw new ModerationError(
        'AUDIO_GROUP_INVALID',
        'Un grupo de audio no es válido.'
      );
    }

    seenAudio.add(group.streamIndex);

    const expected = path.join(
      realDirectory,
      `audio-stream-${group.streamIndex}`
    );

    const groupReal = await fs.realpath(expected);

    if (
      groupReal !== expected ||
      !isInside(realDirectory, groupReal)
    ) {
      throw new ModerationError(
        'AUDIO_DIRECTORY_INVALID',
        'La carpeta de audio no es segura.'
      );
    }

    for (const file of group.files) {
      allArtifacts.push({
        kind: 'audio',
        streamIndex: group.streamIndex,
        file: await verifyArtifact(
          file,
          expected,
          'audio-',
          '.wav'
        )
      });
    }
  }

  const videoIndexes = new Set(
    videoStreams.map(stream => stream.index)
  );

  const audioIndexes = new Set(
    audioStreams.map(stream => stream.index)
  );

  if (
    seenVideo.size !== videoIndexes.size ||
    [...seenVideo].some(index => !videoIndexes.has(index)) ||
    seenAudio.size !== audioIndexes.size ||
    [...seenAudio].some(index => !audioIndexes.has(index))
  ) {
    throw new ModerationError(
      'STREAM_INDEX_MISMATCH',
      'Los artefactos no corresponden a todas las pistas detectadas.'
    );
  }

  return {
    allArtifacts,
    realDirectory
  };
}

function createModerationEngine(options = {}) {
  const visualAnalyzer = getAnalyzerFunction(
    options.visualAnalyzer
  );

  const secondaryVisualAnalyzer = getAnalyzerFunction(
    options.secondaryVisualAnalyzer
  );

  const audioAnalyzer = getAnalyzerFunction(
    options.audioAnalyzer
  );

  const contextAnalyzer = getAnalyzerFunction(
    options.contextAnalyzer
  );

  const engine =
    typeof options.engine === 'string' &&
    options.engine.trim()
      ? options.engine.trim().slice(0, 120)
      : ENGINE_NAME;

  const engineVersion =
    typeof options.engineVersion === 'string' &&
    options.engineVersion.trim()
      ? options.engineVersion.trim().slice(0, 80)
          : ENGINE_VERSION;
  async function runVisual(files, report) {
    const visualFiles = files.filter(
      entry => entry.kind === 'visual'
    );

    if (!visualFiles.length) {
      return {
        status: 'review',
        primaryStatus: 'review',
        secondaryStatus: 'not_applicable',
        categories: ['VISUAL_ARTIFACTS_MISSING']
      };
    }

    if (!visualAnalyzer) {
      return {
        status: 'review',
        primaryStatus: 'review',
        secondaryStatus: 'not_applicable',
        categories: ['VISUAL_ANALYZER_NOT_CONFIGURED']
      };
    }

    const primaryResults = [];
    const secondaryResults = [];

    for (const item of visualFiles) {
      const context = {
        sha256: report.sha256,
        streamIndex: item.streamIndex,
        metadata: report.metadata
      };

      const primaryRaw = await visualAnalyzer(
        item.file.path,
        context
      );

      primaryResults.push(
        normalizeAnalyzerResult(
          primaryRaw,
          'visual primario'
        )
      );

      if (secondaryVisualAnalyzer) {
        const secondaryRaw = await secondaryVisualAnalyzer(
          item.file.path,
          context
        );

        secondaryResults.push(
          normalizeAnalyzerResult(
            secondaryRaw,
            'visual secundario'
          )
        );
      }
    }

    const primaryStatus = combineResults(primaryResults);
    const secondaryStatus = secondaryVisualAnalyzer
      ? combineResults(secondaryResults)
      : 'not_applicable';

    const combinedStatuses = [
      { status: primaryStatus },
      ...(secondaryVisualAnalyzer
        ? [{ status: secondaryStatus }]
        : [])
    ];

    return {
      status: combineResults(combinedStatuses),
      primaryStatus,
      secondaryStatus,
      categories: [
        ...primaryResults.flatMap(item => item.categories),
        ...secondaryResults.flatMap(item => item.categories)
      ].slice(0, MAX_CATEGORIES)
    };
  }

  async function runAudio(files, report) {
    if (report.metadata.audioStreams.length === 0) {
      return {
        status: 'not_applicable',
        categories: []
      };
    }

    if (!audioAnalyzer) {
      return {
        status: 'review',
        categories: ['AUDIO_ANALYZER_NOT_CONFIGURED']
      };
    }

    const results = [];

    for (const item of files.filter(
      entry => entry.kind === 'audio'
    )) {
      const result = await audioAnalyzer(
        item.file.path,
        {
          sha256: report.sha256,
          streamIndex: item.streamIndex,
          metadata: report.metadata
        }
      );

      results.push(
        normalizeAnalyzerResult(result, 'audio')
      );
    }

    return {
      status: combineResults(results),
      categories: results.flatMap(item => item.categories)
    };
  }

  async function moderate(report) {
    let verified;

    try {
      verified = await verifyInspectionReport(report);
    } catch (error) {
      return makeIncompleteResult(
        report,
        error,
        engine,
        engineVersion
      );
    }

    try {
      const visual = await runVisual(
        verified.allArtifacts,
        report
      );

      const audio = await runAudio(
        verified.allArtifacts,
        report
      );

      let context;

      if (!contextAnalyzer) {
        context = {
          status: 'review',
          categories: ['CONTEXT_ANALYZER_NOT_CONFIGURED']
        };
      } else {
        context = normalizeAnalyzerResult(
          await contextAnalyzer({
            metadata: report.metadata,
            visual: {
              status: visual.status,
              categories: visual.categories
            },
            secondaryVisual: {
              status: visual.secondaryStatus || 'review',
              categories: visual.categories
            },
            audio: {
              status: audio.status,
              categories: audio.categories
            }
          }),
          'context'
        );
      }

      const checks = {
        visual: visual.status,
        secondaryVisual: visual.secondaryStatus || 'review',
        audio: audio.status,
        context: context.status
      };

      const categories = [
        ...visual.categories,
        ...audio.categories,
        ...context.categories
      ].slice(0, MAX_CATEGORIES);

      const statuses = [
        checks.visual,
        ...(checks.secondaryVisual === 'not_applicable'
          ? []
          : [checks.secondaryVisual]),
        checks.context,
        ...(checks.audio === 'not_applicable'
          ? []
          : [checks.audio])
      ];
            const decision = statuses.includes('failed')
        ? 'rejected'
        : statuses.every(status => status === 'passed')
          ? 'approved'
          : 'review_required';

      const integrityAfter =
        await verifyInspectionReport(report);

      if (
        integrityAfter.allArtifacts.length !==
          verified.allArtifacts.length ||
        integrityAfter.realDirectory !== verified.realDirectory
      ) {
        throw new ModerationError(
          'ARTIFACT_SET_CHANGED',
          'Los artefactos cambiaron durante la moderación.'
        );
      }

      return Object.freeze({
        sha256: report.sha256,
        complete: true,
        decision,
        engine,
        engineVersion,
        checks: Object.freeze(checks),
        categories: Object.freeze(categories),
        completedAt: new Date().toISOString()
      });
    } catch (error) {
      return makeIncompleteResult(
        report,
        error,
        engine,
        engineVersion
      );
    }
  }

  return Object.freeze({ moderate });
}

function makeIncompleteResult(
  report,
  error,
  engine,
  engineVersion
) {
  return Object.freeze({
    sha256: isHash(report?.sha256)
      ? report.sha256
      : null,
    complete: false,
    decision: 'review_required',
    engine,
    engineVersion,
    checks: Object.freeze({
      visual: 'review',
      secondaryVisual: 'review',
      audio: 'review',
      context: 'review'
    }),
    categories: Object.freeze([
      String(
        error?.code || 'MODERATION_INCOMPLETE'
      ).slice(0, MAX_CATEGORY_LENGTH)
    ]),
    error: String(
      error?.message || 'La moderación no pudo completarse.'
    ).slice(0, 500)
  });
}

function toQuarantineResult(result) {
  const fallbackChecks = {
    visual: 'review',
    secondaryVisual: 'review',
    audio: 'review',
    context: 'review'
  };

  if (
    !isObject(result) ||
    !isHash(result.sha256) ||
    !isObject(result.checks)
  ) {
    return {
      sha256: isHash(result?.sha256) ? result.sha256 : null,
      complete: false,
      decision: 'review_required',
      engine: typeof result?.engine === 'string'
        ? result.engine
        : ENGINE_NAME,
      engineVersion: typeof result?.engineVersion === 'string'
        ? result.engineVersion
        : ENGINE_VERSION,
      checks: fallbackChecks,
      categories: ['MODERATION_INCOMPLETE']
    };
  }

  const allowed = new Set([
    'passed',
    'failed',
    'review',
    'not_applicable'
  ]);

  const checks = {
    visual: result.checks.visual,
    secondaryVisual: result.checks.secondaryVisual === undefined
      ? 'not_applicable'
      : result.checks.secondaryVisual,
    audio: result.checks.audio,
    context: result.checks.context
  };

  const checksValid = Object.entries(checks).every(
    ([key, value]) =>
      allowed.has(value) &&
      (key === 'audio' || key === 'secondaryVisual' || value !== 'not_applicable')
  );

  if (
    !checksValid ||
    typeof result.complete !== 'boolean' ||
    !['approved', 'rejected', 'review_required'].includes(
      result.decision
    )
  ) {
    return {
      sha256: result.sha256,
      complete: false,
      decision: 'review_required',
      engine: typeof result.engine === 'string'
        ? result.engine
        : ENGINE_NAME,
      engineVersion: typeof result.engineVersion === 'string'
        ? result.engineVersion
        : ENGINE_VERSION,
      checks: fallbackChecks,
      categories: ['MODERATION_RESULT_INVALID']
    };
  }

  const failed = Object.values(checks).includes('failed');

  const requiredPassed =
    checks.visual === 'passed' &&
    (
      checks.secondaryVisual === 'passed' ||
      checks.secondaryVisual === 'not_applicable'
    ) &&
    checks.context === 'passed' &&
    (
      checks.audio === 'passed' ||
      checks.audio === 'not_applicable'
    );

  let decision = result.decision;
  let complete = result.complete;

  if (failed || decision === 'rejected') {
    decision = 'rejected';
    complete = true;
  } else if (
    decision !== 'approved' ||
    !complete ||
    !requiredPassed
  ) {
    decision = 'review_required';
    complete = false;
  } else {
    decision = 'approved';
    complete = true;
  }

  return {
    sha256: result.sha256,
    complete,
    decision,
    engine: typeof result.engine === 'string'
      ? result.engine
      : ENGINE_NAME,
    engineVersion: typeof result.engineVersion === 'string'
      ? result.engineVersion
      : ENGINE_VERSION,
    checks,
    categories: Array.isArray(result.categories)
      ? result.categories.slice(0, MAX_CATEGORIES)
      : []
  };
}

module.exports = {
  createModerationEngine,
  verifyInspectionReport,
  toQuarantineResult,
  ModerationError,
  ENGINE_NAME,
  ENGINE_VERSION
};
