"use strict";

const fs = require("node:fs");
const path = require("node:path");

const DEFAULT_MODEL_DIR = "/data/sticker-models";

const MODEL_FILES = Object.freeze({
  visual: "image-safety-classifier-s.onnx",
  audio: "yamnet.onnx"
});

let runtimePromise = null;
const sessions = new Map();

function getModelDirectory() {
  return path.resolve(
    process.env.LIRA_STICKER_MODEL_DIR || DEFAULT_MODEL_DIR
  );
}

function getModelPath(modelName) {
  const filename = MODEL_FILES[modelName];

  if (!filename) {
    throw new Error(`Modelo desconocido: ${modelName}`);
  }

  return path.join(getModelDirectory(), filename);
}

function getRuntime() {
  if (!runtimePromise) {
    runtimePromise = Promise.resolve().then(() => {
      return require("onnxruntime-node");
    });
  }

  return runtimePromise;
}

function assertModelExists(modelName) {
  const modelPath = getModelPath(modelName);

  if (!fs.existsSync(modelPath)) {
    const error = new Error(
      `Falta el modelo local: ${modelPath}`
    );

    error.code = "LIRA_MODEL_NOT_FOUND";
    throw error;
  }

  const stat = fs.statSync(modelPath);

  if (!stat.isFile() || stat.size <= 0) {
    const error = new Error(
      `El archivo del modelo no es válido: ${modelPath}`
    );

    error.code = "LIRA_MODEL_INVALID_FILE";
    throw error;
  }

  return modelPath;
}

function getThreadCount() {
  const configured = Number(
    process.env.LIRA_ONNX_THREADS || 1
  );

  if (!Number.isInteger(configured) || configured < 1) {
    return 1;
  }

  return Math.min(configured, 2);
}

async function loadModelSession(modelName) {
  if (sessions.has(modelName)) {
    return sessions.get(modelName);
  }

  const modelPath = assertModelExists(modelName);
  const ort = await getRuntime();

  const options = {
    executionProviders: ["cpu"],
    intraOpNumThreads: getThreadCount(),
    interOpNumThreads: 1,
    graphOptimizationLevel:
      ort.GraphOptimizationLevel.ORT_ENABLE_ALL
  };

  const session = await ort.InferenceSession.create(
    modelPath,
    options
  );

  sessions.set(modelName, session);

  return session;
}

async function loadConfiguredModels() {
  const result = {
    complete: false,
    engine: "LIRA_ONNX_MODEL_LOADER",
    models: {
      visual: {
        ready: false,
        file: MODEL_FILES.visual
      },
      audio: {
        ready: false,
        file: MODEL_FILES.audio
      }
    },
    errors: []
  };

  for (const modelName of Object.keys(MODEL_FILES)) {
    try {
      await loadModelSession(modelName);

      result.models[modelName].ready = true;
    } catch (error) {
      result.errors.push({
        model: modelName,
        code: error.code || "MODEL_LOAD_FAILED",
        message: error.message
      });
    }
  }

  result.complete =
    result.models.visual.ready &&
    result.models.audio.ready &&
    result.errors.length === 0;

  return result;
}

async function closeModelSessions() {
  const closing = [];

  for (const session of sessions.values()) {
    if (session && typeof session.release === "function") {
      closing.push(session.release());
    }
  }

  sessions.clear();

  await Promise.allSettled(closing);
}

module.exports = {
  MODEL_FILES,
  getModelDirectory,
  getModelPath,
  loadModelSession,
  loadConfiguredModels,
  closeModelSessions
};
