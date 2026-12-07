'use strict';

const MAX_EVENTS = 1000;

function createAppMonitor({
  eventStore,
  anomalyDetector
} = {}) {
  if (
    !eventStore ||
    typeof eventStore.save !== 'function'
  ) {
    throw new Error(
      'eventStore must implement save().'
    );
  }

  if (
    !anomalyDetector ||
    typeof anomalyDetector.detect !== 'function'
  ) {
    throw new Error(
      'anomalyDetector must implement detect().'
    );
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

      const saved = await eventStore.save({
        ...event,
        anomaly: analysis.anomaly,
        severity: analysis.severity || 'unknown',
        analysis: analysis.details || null
      });

      if (!saved) {
        throw new Error('Event could not be saved.');
      }

      return {
        success: true,
        eventId: saved.id || null,
        anomalyDetected: analysis.anomaly,
        severity: analysis.severity || 'unknown'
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
