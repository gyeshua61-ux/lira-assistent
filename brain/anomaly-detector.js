'use strict';

const MAX_TEXT_LENGTH = 10000;

const SUSPICIOUS_TYPES = new Set([
  'unauthorized_access',
  'permission_denied',
  'authentication_failure',
  'token_validation_failure',
  'suspicious_request',
  'path_traversal',
  'rate_limit_exceeded',
  'unexpected_admin_action'
]);

const SECRET_PATTERNS = [
  /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----/i,
  /\bgh[pousr]_[A-Za-z0-9_]{20,}\b/,
  /\bgithub_pat_[A-Za-z0-9_]{20,}\b/,
  /\bAKIA[0-9A-Z]{16}\b/,
  /\bBearer\s+[A-Za-z0-9._~+/=-]{12,}/i,
  /\b(?:api[_-]?key|password|secret|access[_-]?token)\s*[:=]\s*["']?[^"' \n]{8,}/i
];

const PATH_TRAVERSAL_PATTERN =
  /(?:\.\.[/\\]){2,}|%2e%2e(?:%2f|%5c)/i;

function validateText(value, name, maxLength = MAX_TEXT_LENGTH) {
  if (
    typeof value !== 'string' ||
    value.length > maxLength
  ) {
    throw new Error(`Invalid ${name}.`);
  }
}

function createAnomalyDetector() {
  async function detect({
    userId,
    type,
    description,
    metadata = {}
  } = {}) {
    if (
      typeof userId !== 'string' ||
      !userId.trim() ||
      userId.length > 128
    ) {
      throw new Error('A valid userId is required.');
    }

    validateText(type, 'event type', 100);
    validateText(description, 'event description');

    if (
      !metadata ||
      typeof metadata !== 'object' ||
      Array.isArray(metadata)
    ) {
      throw new Error('Invalid event metadata.');
    }

    const combinedText = [
      type,
      description,
      JSON.stringify(metadata)
    ].join(' ');

    const reasons = [];

    if (SUSPICIOUS_TYPES.has(type.trim().toLowerCase())) {
      reasons.push('suspicious_event_type');
    }

    if (SECRET_PATTERNS.some(pattern => pattern.test(combinedText))) {
      reasons.push('possible_exposed_secret');
    }

    if (PATH_TRAVERSAL_PATTERN.test(combinedText)) {
      reasons.push('possible_path_traversal');
    }

    const anomaly = reasons.length > 0;

    let severity = 'low';

    if (reasons.includes('possible_exposed_secret')) {
      severity = 'high';
    } else if (
      reasons.includes('possible_path_traversal') ||
      reasons.includes('suspicious_event_type')
    ) {
      severity = 'medium';
    }

    return {
      anomaly,
      severity: anomaly ? severity : 'normal',
      reasons,
      analysis: anomaly
        ? 'The event contains patterns that require security review.'
        : 'No configured anomaly pattern was detected.',
      detectedAt: new Date().toISOString()
    };
  }

  return {
    detect
  };
}

module.exports = {
  createAnomalyDetector
};
