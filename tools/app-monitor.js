'use strict';

const MAX_EVENTS = 1000;
const MAX_DEPTH = 8;

const SECRET_PATTERNS = [
  /-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----[\s\S]*?-----END (?:RSA |EC |OPENSSH )?PRIVATE KEY-----/gi,
  /\bgh[pousr]_[A-Za-z0-9_]{20,}\b/g,
  /\bgithub_pat_[A-Za-z0-9_]{20,}\b/g,
  /\bAKIA[0-9A-Z]{16}\b/g,
  /\bBearer\s+[A-Za-z0-9._~+/=-]{12,}/gi,
  /\b(password|api[_-]?key|secret|access[_-]?token)\s*[:=]\s*["']?[^"'\s,}]{8,}/gi
];

const SENSITIVE_KEYS =
  /password|secret|token|authorization|api.?key|private.?key|credential/i;

function redactText(value) {
  let result = value;

  for (const pattern of SECRET_PATTERNS) {
    result = result.replace(pattern, '[REDACTED]');
  }

  return result;
}

function sanitizeValue(value, depth = 0) {
  if (depth > MAX_DEPTH) {
    return '[MAX_DEPTH_REACHED]';
  }

  if (typeof value === 'string') {
    return redactText(value);
  }

  if (
    value === null ||
    typeof value === 'number' ||
    typeof value === 'boolean'
  ) {
    return value;
  }

  if (Array.isArray(value)) {
    return value.map(item =>
      sanitizeValue(item, depth + 1)
    );
  }

  if (typeof value === 'object') {
    const clean = {};

    for (const [key, item] of Object.entries(value)) {
      clean[key] = SENSITIVE_KEYS.test(key)
        ? '[REDACTED]'
        : sanitizeValue(item, depth + 1);
    }

    return clean;
  }

  return String(value);
}

function createAppMonitor({
  eventStore,
  anomalyDetector
} = {}) {
  if (
    !eventStore ||
    typeof eventStore.save !== 'function'
  ) {
    throw new Error('eventStore must implement save().');
  }

  if (
    !anomalyDetector ||
    typeof anomalyDetector.detect !== 'function'
  ) {
    throw new Error('anomalyDetector must implement detect().');
  }

  let eventsProcessed = 0;

  async function recordEvent({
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

    if (
      typeof type !== 'string' ||
      !type.trim() ||
      type.length > 100
    ) {
      throw new Error('Invalid event type.');
    }

    if (
      typeof description !== 'string' ||
      !description.trim() ||
      description.length > 5000
    ) {
      throw new Error('Invalid event description.');
    }

    if (
      !metadata ||
      typeof metadata !== 'object' ||
      Array.isArray(metadata)
    ) {
      throw new Error('Event metadata must be an object.');
    }

    if (eventsProcessed >= MAX_EVENTS) {
      throw new Error('Event processing limit reached.');
    }

    eventsProcessed += 1;

    try {
      const event = {
        userId: userId.trim(),
        type: type.trim(),
        description: description.trim(),
        metadata,
        recordedAt: new Date().toISOString()
      };

      const analysis = await anomalyDetector.detect(event);

      if (
        !analysis ||
        typeof analysis.anomaly !== 'boolean'
      ) {
        throw new Error(
          'Anomaly detector returned an invalid result.'
        );
      }

      const safeEvent = {
        ...event,
        description: redactText(event.description),
        metadata: sanitizeValue(event.metadata)
      };

      const saved = await eventStore.save({
        ...safeEvent,
        anomaly: analysis.anomaly,
        severity: analysis.severity || 'unknown',
        analysis: analysis.analysis ||
          analysis.details ||
          null
      });

      if (!saved) {
        throw new Error('Event could not be saved.');
      }

      console.info('[APP_MONITOR_EVENT_SAVED]', {
        eventId: saved.id || null,
        anomalyDetected: analysis.anomaly,
        severity: analysis.severity || 'unknown'
      });

      return {
        success: true,
        eventId: saved.id || null,
        anomalyDetected: analysis.anomaly,
        severity: analysis.severity || 'unknown',
        reasons: Array.isArray(analysis.reasons)
          ? analysis.reasons
          : []
      };
    } finally {
      eventsProcessed -= 1;
    }
  }

  function getStatus() {
    return {
      active: true,
      eventsBeingProcessed: eventsProcessed,
      maximumConcurrentEvents: MAX_EVENTS
    };
  }

  return {
    recordEvent,
    getStatus
  };
}

module.exports = {
  createAppMonitor
};
