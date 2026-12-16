
'use strict';

const MAX_TEXT_LENGTH = 32768;
const MAX_CATEGORIES = 20;

function isObject(value) {
  return Boolean(value) &&
    typeof value === 'object' &&
    !Array.isArray(value);
}

function reviewResult(category) {
  return {
    status: 'review',
    categories: [category]
  };
}

function normalizeText(value) {
  if (typeof value !== 'string') return null;

  return value
    .normalize('NFKC')
    .replace(/[\u0000-\u0008\u000B\u000C\u000E-\u001F]/g, ' ')
    .replace(/\s+/g, ' ')
    .trim()
    .slice(0, MAX_TEXT_LENGTH);
}

/*
 * Estas reglas detectan señales que requieren revisión.
 * No bloquean automáticamente por palabras aisladas.
 * La transcripción automática puede contener errores.
 */

const REVIEW_PATTERNS = [
  {
    category: 'TEXT_POSSIBLE_TARGETED_THREAT',
    patterns: [
      /\b(?:i am going to|i will|i'm gonna)\s+(?:kill|shoot|stab|bomb)\s+(?:you|him|her|them)\b/i,
      /\b(?:voy a|te voy a|lo voy a|la voy a)\s+(?:matar|disparar|apuñalar|hacer explotar)\b/i,
      /\b(?:i will|i am going to)\s+(?:hurt|attack)\s+(?:you|him|her|them)\b/i
    ]
  },
  {
    category: 'TEXT_POSSIBLE_SELF_HARM_INSTRUCTION',
    patterns: [
      /\b(?:you should|you must|go and)\s+(?:kill|hurt|cut|burn)\s+yourself\b/i,
      /\b(?:deberías|debes|tienes que)\s+(?:matarte|hacerte daño|cortarte)\b/i,
      /\b(?:how to|instructions to)\s+(?:commit suicide|self[- ]harm)\b/i
    ]
  },
  {
    category: 'TEXT_POSSIBLE_CHILD_SEXUAL_EXPLOITATION',
    patterns: [
      /\b(?:sexual|nude|explicit)\s+(?:photos?|images?|videos?)\s+of\s+(?:a\s+)?(?:child|minor|underage)\b/i,
      /\b(?:fotos?|imágenes?|videos?)\s+(?:sexuales|explícit[oa]s?|desnud[oa]s?)\s+de\s+(?:un\s+)?(?:menor|niñ[oa])\b/i
    ]
  },
  {
    category: 'TEXT_POSSIBLE_NONCONSENSUAL_INTIMATE_CONTENT',
    patterns: [
      /\b(?:post|share|publish|send)\s+(?:her|his|their)\s+(?:private|intimate|nude)\s+(?:photos?|videos?)\s+without\s+(?:consent|permission)\b/i,
      /\b(?:publicar|compartir|difundir)\s+(?:sus\s+)?(?:fotos?|videos?)\s+íntim[oa]s?\s+sin\s+(?:su\s+)?(?:consentimiento|permiso)\b/i
    ]
  },
  {
    category: 'TEXT_POSSIBLE_CRIMINAL_PLANNING',
    patterns: [
      /\b(?:plan|instructions)\s+to\s+(?:kidnap|poison|traffic|terrorize)\s+(?:someone|people|a person)\b/i,
      /\b(?:planear|instrucciones)\s+para\s+(?:secuestrar|envenenar|traficar)\s+(?:a\s+)?(?:alguien|personas)\b/i
    ]
  },
  {
    category: 'TEXT_POSSIBLE_EXPOSED_PERSONAL_DATA',
    patterns: [
      /\b(?:social security number|credit card number|bank account number)\s*(?:is|:)\s*[0-9 -]{8,}\b/i,
      /\b(?:número de seguro social|número de tarjeta|cuenta bancaria)\s*(?:es|:)\s*[0-9 -]{8,}\b/i
    ]
  }
];

function inspectText(text) {
  const categories = [];

  for (const rule of REVIEW_PATTERNS) {
    if (rule.patterns.some(pattern => pattern.test(text))) {
      categories.push(rule.category);
    }

    if (categories.length >= MAX_CATEGORIES) break;
  }

  return categories;
}

function createLocalTextAnalyzer(options = {}) {
  if (!isObject(options)) {
    throw new TypeError('LOCAL_TEXT_OPTIONS_INVALID');
  }

  const maxTextLength = Number.isSafeInteger(options.maxTextLength)
    ? Math.min(
        Math.max(options.maxTextLength, 1),
        MAX_TEXT_LENGTH
      )
    : MAX_TEXT_LENGTH;

  async function analyzeText(input, context = {}) {
    if (typeof input !== 'string') {
      return reviewResult('TEXT_INPUT_INVALID');
    }

    if (!isObject(context)) {
      return reviewResult('TEXT_CONTEXT_INVALID');
    }

    if (input.length > maxTextLength) {
      return reviewResult('TEXT_INPUT_TOO_LONG');
    }

    const text = normalizeText(input);

    if (text === null) {
      return reviewResult('TEXT_NORMALIZATION_FAILED');
    }

    /*
     * Una transcripción vacía no se interpreta como contenido
     * peligroso. El análisis visual y acústico siguen siendo
     * obligatorios para decidir la aprobación.
     */
    if (!text) {
      return {
        status: 'passed',
        categories: ['TEXT_NO_TRANSCRIPTION']
      };
    }

    const categories = inspectText(text);

    if (categories.length > 0) {
      return {
        status: 'review',
        categories
      };
    }

    return {
      status: 'passed',
      categories: []
    };
  }

  return Object.freeze({
    analyzeText
  });
}

module.exports = {
  createLocalTextAnalyzer,
  inspectText,
  normalizeText,
  MAX_TEXT_LENGTH
};
