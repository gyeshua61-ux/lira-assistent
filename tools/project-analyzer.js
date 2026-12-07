'use strict';

const MAX_FILES = 200;
const MAX_FILE_CONTENT = 100000;
const MAX_TOTAL_CONTENT = 2000000;

function createProjectAnalyzer({
  projectReader,
  codeAnalyzer
} = {}) {
  if (
    !projectReader ||
    typeof projectReader.readFiles !== 'function'
  ) {
    throw new Error(
      'projectReader must implement readFiles().'
    );
  }

  if (
    !codeAnalyzer ||
    typeof codeAnalyzer.analyze !== 'function'
  ) {
    throw new Error(
      'codeAnalyzer must implement analyze().'
    );
  }

  async function analyzeProject({
    userId,
    projectId,
    paths
  } = {}) {
    if (
      typeof userId !== 'string' ||
      !userId.trim() ||
      userId.length > 128
    ) {
      throw new Error('A valid userId is required.');
    }

    if (
      typeof projectId !== 'string' ||
      !projectId.trim() ||
      projectId.length > 200
    ) {
      throw new Error('A valid projectId is required.');
    }

    if (
      !Array.isArray(paths) ||
      paths.length === 0 ||
      paths.length > MAX_FILES
    ) {
      throw new Error('Invalid project file list.');
    }

    const normalizedPaths = paths.map(filePath => {
      if (
        typeof filePath !== 'string' ||
        !filePath.trim() ||
        filePath.length > 500 ||
        filePath.startsWith('/') ||
        filePath.split('/').includes('..') ||
        filePath.includes('\\')
      ) {
        throw new Error('Invalid project file path.');
      }

      return filePath.trim();
    });

    if (new Set(normalizedPaths).size !== normalizedPaths.length) {
      throw new Error('Duplicate project file paths.');
    }

    const files = await projectReader.readFiles({
      userId: userId.trim(),
      projectId: projectId.trim(),
      paths: normalizedPaths
    });

    if (
      !Array.isArray(files) ||
      files.length === 0 ||
      files.length > MAX_FILES
    ) {
      throw new Error('Project reader returned invalid files.');
    }

    let totalContent = 0;

    const validatedFiles = files.map(file => {
      if (
        !file ||
        typeof file.path !== 'string' ||
        !normalizedPaths.includes(file.path) ||
        typeof file.content !== 'string' ||
        file.content.length > MAX_FILE_CONTENT
      ) {
        throw new Error('Invalid project file content.');
      }

      totalContent += file.content.length;

      if (totalContent > MAX_TOTAL_CONTENT) {
        throw new Error('Project content exceeds the allowed limit.');
      }

      return {
        path: file.path,
        content: file.content
      };
    });

    const analysis = await codeAnalyzer.analyze({
      files: validatedFiles
    });

    if (
      !analysis ||
      typeof analysis.summary !== 'string' ||
      !analysis.summary.trim()
    ) {
      throw new Error('Code analyzer returned an invalid result.');
    }

    return {
      success: true,
      projectId: projectId.trim(),
      filesAnalyzed: validatedFiles.length,
      summary: analysis.summary.trim(),
      findings: Array.isArray(analysis.findings)
        ? analysis.findings
        : [],
      analyzedAt: new Date().toISOString()
    };
  }

  return {
    analyzeProject
  };
}

module.exports = {
  createProjectAnalyzer
};
