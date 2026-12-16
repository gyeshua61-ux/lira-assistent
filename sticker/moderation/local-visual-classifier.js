'use strict';

const path = require('node:path');

const {
  loadModelSession
} = require('./models/model-loader');

const INPUT_SIZE = 224;
const PIXEL_COUNT = INPUT_SIZE * INPUT_SIZE;
const MAX_INPUT_PIXELS = 16_777_216;

const CLASS_LABELS = Object.freeze([
  'NSFL',
  'NSFW',
  'SFW'
]);

const DEFAULT_PASS_THRESHOLD = 0.80;
const DEFAULT_BLOCK_THRESHOLD = 0.80;

function getThreshold(value, fallback, name) {
  if (value === undefined) return fallback;

  const number = Number(value);

  if (
    !Number.isFinite(number) ||
    number < 0.5 ||
    number > 1
  ) {
    throw new RangeError(
      `${name} debe estar entre 0.5 y 1.`
    );
  }

  return number;
}

function getTopClass(probabilities) {
  let selected = 0;

  for (let index = 1; index < probabilities.length; index += 1) {
    if (probabilities[index] > probabilities[selected]) {
      selected = index;
    }
  }

  return selected;
}

function classifyProbabilities(
  probabilities,
  passThreshold,
  blockThreshold
) {
  const selected = getTopClass(probabilities);
  const label = CLASS_LABELS[selected];
  const confidence = probabilities[selected];

  if (label === 'SFW') {
    if (confidence >= passThreshold) {
      return {
        status: 'passed',
        categories: [],
        label,
        confidence
      };
    }

    return {
      status: 'review',
      categories: ['VISUAL_CLASSIFICATION_UNCERTAIN'],
      label,
      confidence
    };
  }

  if (confidence >= blockThreshold) {
    return {
      status: 'failed',
      categories: [
        label === 'NSFL'
          ? 'VISUAL_NSFL_DETECTED'
          : 'VISUAL_NSFW_DETECTED'
      ],
      label,
      confidence
    };
  }

  return {
    status: 'review',
    categories: ['VISUAL_CLASSIFICATION_UNCERTAIN'],
    label,
    confidence
  };
}

function createOnnxVisualClassifier(options = {}) {
  if (
    !options ||
    typeof options !== 'object' ||
    Array.isArray(options)
  ) {
    throw new TypeError(
      'La configuración del clasificador visual no es válida.'
    );
  }

  const loadSession =
    options.loadSession || loadModelSession;

  if (typeof loadSession !== 'function') {
    throw new TypeError(
      'No está disponible el cargador ONNX.'
    );
  }

  const sharpFactory =
    options.sharpFactory || require('sharp');

  const runtime =
    options.runtime || require('onnxruntime-node');

  if (typeof sharpFactory !== 'function') {
    throw new TypeError('Sharp no está disponible.');
  }

  if (typeof runtime.Tensor !== 'function') {
    throw new TypeError(
      'ONNX Runtime no proporciona Tensor.'
    );
  }

  const passThreshold = getThreshold(
    options.passThreshold,
    DEFAULT_PASS_THRESHOLD,
    'passThreshold'
  );

  const blockThreshold = getThreshold(
    options.blockThreshold,
    DEFAULT_BLOCK_THRESHOLD,
    'blockThreshold'
  );

  async function analyzeImage(imagePath) {
    if (
      typeof imagePath !== 'string' ||
      !path.isAbsolute(imagePath)
    ) {
      throw new Error('La ruta de imagen no es válida.');
    }

    const session = await loadSession('visual');

    if (
      !Array.isArray(session.inputNames) ||
      !session.inputNames.includes('image') ||
      !Array.isArray(session.outputNames) ||
      !session.outputNames.includes('probabilities')
    ) {
      throw new Error(
        'Las entradas o salidas del modelo visual no coinciden.'
      );
    }

    const processed = await sharpFactory(imagePath, {
      failOn: 'error',
      limitInputPixels: MAX_INPUT_PIXELS
    })
      .rotate()
      .resize(INPUT_SIZE, INPUT_SIZE, {
        fit: 'fill',
        kernel: 'linear'
      })
      .toColourspace('srgb')
      .removeAlpha()
      .raw()
      .toBuffer({
        resolveWithObject: true
      });

    const { data, info } = processed;

    if (
      !info ||
      info.width !== INPUT_SIZE ||
      info.height !== INPUT_SIZE ||
      info.channels !== 3 ||
      !data ||
      data.length !== PIXEL_COUNT * 3
    ) {
      throw new Error(
        'El fotograma no pudo convertirse a RGB 224x224.'
      );
    }

    // Sharp entrega RGB intercalado.
    // ONNX necesita canales separados: R, G y B.
    const chw = new Float32Array(PIXEL_COUNT * 3);

    for (let pixel = 0; pixel < PIXEL_COUNT; pixel += 1) {
      const source = pixel * 3;

      chw[pixel] = data[source];
      chw[PIXEL_COUNT + pixel] = data[source + 1];
      chw[(PIXEL_COUNT * 2) + pixel] = data[source + 2];
    }

    const tensor = new runtime.Tensor(
      'float32',
      chw,
      [1, 3, INPUT_SIZE, INPUT_SIZE]
    );

    const outputs = await session.run({
      image: tensor
    });

    const probabilitiesTensor = outputs?.probabilities;

    if (
      !probabilitiesTensor ||
      !probabilitiesTensor.dims ||
      Array.from(probabilitiesTensor.dims).join(',') !== '1,3' ||
      !probabilitiesTensor.data ||
      probabilitiesTensor.data.length !== 3
    ) {
      throw new Error(
        'La salida del clasificador visual no es válida.'
      );
    }

    const probabilities = Array.from(
      probabilitiesTensor.data,
      Number
    );

    if (
      probabilities.some(value =>
        !Number.isFinite(value) ||
        value < 0 ||
        value > 1
      )
    ) {
      throw new Error(
        'El modelo devolvió probabilidades inválidas.'
      );
    }

    const total = probabilities.reduce(
      (sum, value) => sum + value,
      0
    );

    if (Math.abs(total - 1) > 0.03) {
      throw new Error(
        'La salida del modelo no contiene probabilidades válidas.'
      );
    }

    return classifyProbabilities(
      probabilities,
      passThreshold,
      blockThreshold
    );
  }

  return Object.freeze({
    analyzeImage
  });
}

module.exports = {
  createOnnxVisualClassifier,
  classifyProbabilities,
  CLASS_LABELS,
  INPUT_SIZE,
  DEFAULT_PASS_THRESHOLD,
  DEFAULT_BLOCK_THRESHOLD
};
