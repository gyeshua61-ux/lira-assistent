'use strict';

const MAX_CONTENT_LENGTH = 50000;
const MAX_TOPIC_LENGTH = 500;
const MAX_SOURCE_LENGTH = 100;
const MAX_USER_ID_LENGTH = 128;

const VALID_SCOPES = new Set([
  'private',
  'global'
]);

// Detecta algunos datos sensibles frecuentes.
// No sustituye una auditoría completa de privacidad.
const PRIVACY_PATTERNS = [
  {
    name: 'email address',
    pattern: /\b[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}\b/i
  },
  {
    name: 'private key',
    pattern: /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----/i
  },
  {
    name: 'credential assignment',
    pattern: /\b(?:api[_-]?key|secret|password|access[_-]?token)\s*[:=]\s*["']?[^"' \r\n]{8,}/i
  },
  {
    name: 'bearer token',
    pattern: /\bBearer\s+[A-Za-z0-9._~+/-]{12,}/i
  },
  {
    name: 'GitHub token',
    pattern: /\b(?:gh[pousr]_[A-Za-z0-9]{20,}|github_pat_[A-Za-z0-9_]{20,})\b/
  },
  {
    name: 'AWS access key',
    pattern: /\bAKIA[0-9A-Z]{16}\b/
  },
  {
    name: 'US Social Security number',
    pattern: /\b\d{3}-\d{2}-\d{4}\b/
  },
  {
    name: 'phone-like number',
    pattern: /(?:\+?1[\s.-]?)?\(?\d{3}\)?[\s.-]\d{3}[\s.-]\d{4}\b/
  }
];

function validateUserId(userId) {
  if (
    typeof userId !== 'string' ||
    !userId.trim() ||
    userId.length > MAX_USER_ID_LENGTH
  ) {
    throw new Error('A valid userId is required.');
  }
}

function validateObject(value, field) {
  if (
    !value ||
    typeof value !== 'object' ||
    Array.isArray(value)
  ) {
    throw new Error(`${field} must be an object.`);
  }
}

function inspectPrivacy(content, metadata) {
  const searchableText = [
    content,
    JSON.stringify(metadata)
  ].join('\n');

  const findings = [];

  for (const item of PRIVACY_PATTERNS) {
    if (item.pattern.test(searchableText)) {
      findings.push(item.name);
    }
  }

  return {
    privacySafe: findings.length === 0,
    findings
  };
}

function createDefaultEvaluator() {
  return {
    async evaluate({
      content,
      metadata = {},
      scope
    }) {
      const privacy = inspectPrivacy(content, metadata);
      const reasons = [];

      if (content.trim().length < 30) {
        reasons.push('Knowledge content is too short.');
      }

      if (!privacy.privacySafe) {
        reasons.push(
          `Possible sensitive information detected: ${privacy.findings.join(', ')}.`
        );
      }

      const approved = content.trim().length >= 30;

      if (
        scope === 'global' &&
        !privacy.privacySafe
      ) {
        reasons.push(
          'Content cannot enter global knowledge while privacy findings remain.'
        );
      }

      return {
        approved,
        privacySafe: privacy.privacySafe,
        score: approved ? 75 : 20,
        reasons
      };
    }
  };
}

function createKnowledgeEvaluator({
  evaluator = createDefaultEvaluator()
} = {}) {
  if (
    !evaluator ||
    typeof evaluator.evaluate !== 'function'
  ) {
    throw new Error(
      'An evaluator with an evaluate() method is required.'
    );
  }

  async function evaluate({
    userId,
    topic,
    source,
    content,
    metadata = {},
    scope = 'private'
  } = {}) {
    validateUserId(userId);

    if (
      typeof topic !== 'string' ||
      !topic.trim() ||
      topic.length > MAX_TOPIC_LENGTH
    ) {
      throw new Error('Invalid knowledge topic.');
    }

    if (
      typeof source !== 'string' ||
      !source.trim() ||
      source.length > MAX_SOURCE_LENGTH
    ) {
      throw new Error('Invalid knowledge source.');
    }

    if (
      typeof content !== 'string' ||
      !content.trim() ||
      content.length > MAX_CONTENT_LENGTH
    ) {
      throw new Error('Invalid knowledge content.');
    }

    validateObject(metadata, 'Knowledge metadata');

    if (!VALID_SCOPES.has(scope)) {
      throw new Error('Invalid knowledge scope.');
    }

    const result = await evaluator.evaluate({
      topic: topic.trim(),
      source: source.trim(),
      content: content.trim(),
      metadata,
      scope
    });

    if (
      !result ||
      typeof result.approved !== 'boolean'
    ) {
      throw new Error(
        'Knowledge evaluator returned an invalid result.'
      );
    }

    const privacySafe =
      result.privacySafe === true;

    const approved =
      result.approved === true &&
      (
        scope !== 'global' ||
        privacySafe
      );

    const reasons = Array.isArray(result.reasons)
      ? result.reasons
          .filter(reason => typeof reason === 'string')
          .slice(0, 20)
      : [];

    if (
      scope === 'global' &&
      !privacySafe
    ) {
      reasons.push(
        'Global knowledge requires privacy approval.'
      );
    }

    return {
      approved,
      privacySafe,
      scope,
      score: Number.isFinite(result.score)
        ? Math.max(0, Math.min(100, result.score))
        : null,
      reasons,
      evaluatedAt: new Date().toISOString()
    };
  }

  return {
    evaluate
  };
}

module.exports = {
  createKnowledgeEvaluator
};
