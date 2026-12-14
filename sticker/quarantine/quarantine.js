const STATES = Object.freeze({
  RECEIVED: 'RECEIVED',
  QUARANTINED: 'QUARANTINED',
  INSPECTING: 'INSPECTING',
  INSPECTED: 'INSPECTED',
  MODERATING: 'MODERATING',
  APPROVED: 'APPROVED',
  REJECTED: 'REJECTED',
  PENDING_REVIEW: 'PENDING_REVIEW',
  FAILED: 'FAILED',
  EXPIRED: 'EXPIRED',
  DELETING: 'DELETING',
  DELETED: 'DELETED'
});

const TRANSITIONS = Object.freeze({
  RECEIVED: new Set(['QUARANTINED', 'FAILED', 'DELETING', 'EXPIRED']),
  QUARANTINED: new Set(['INSPECTING', 'FAILED', 'DELETING', 'EXPIRED']),
  INSPECTING: new Set(['INSPECTED', 'REJECTED', 'FAILED', 'DELETING', 'EXPIRED']),
  INSPECTED: new Set(['MODERATING', 'FAILED', 'DELETING', 'EXPIRED']),
  MODERATING: new Set([
    'APPROVED',
    'REJECTED',
    'PENDING_REVIEW',
    'FAILED',
    'DELETING',
    'EXPIRED'
  ]),
  APPROVED: new Set(['FAILED', 'DELETING', 'EXPIRED']),
  REJECTED: new Set(['DELETING', 'EXPIRED']),
  PENDING_REVIEW: new Set(['DELETING', 'EXPIRED']),
  FAILED: new Set(['DELETING', 'EXPIRED']),
  EXPIRED: new Set(['DELETING']),
  DELETING: new Set(['DELETED']),
  DELETED: new Set()
});
function validateModerationResult(record, result) {
  if (
    !result ||
    result.sha256 !== record.sha256 ||
    typeof result.complete !== 'boolean' ||
    !['approved', 'rejected', 'review_required'].includes(result.decision) ||
    typeof result.engine !== 'string' ||
    !result.engine.trim() ||
    typeof result.engineVersion !== 'string' ||
    !result.engineVersion.trim() ||
    !result.checks ||
    typeof result.checks !== 'object' ||
    Array.isArray(result.checks)
  ) {
    return false;
  }

  const audioStreams = record.inspection?.metadata?.audioStreams;
  if (!Array.isArray(audioStreams)) return false;

  const allowed = ['passed', 'failed', 'review'];
  const hasAudio = audioStreams.length > 0;

  const visualValid = allowed.includes(result.checks.visual);
  const secondaryVisualValid = allowed.includes(
    result.checks.secondaryVisual
  );
  const contextValid = allowed.includes(result.checks.context);

  const audioValid = hasAudio
    ? allowed.includes(result.checks.audio)
    : result.checks.audio === 'not_applicable';

  if (
    !visualValid ||
    !secondaryVisualValid ||
    !contextValid ||
    !audioValid
  ) {
    return false;
  }

  if (result.decision === 'review_required') {
    return true;
  }

  if (result.complete !== true) {
    return false;
  }

  if (result.decision === 'approved') {
    return (
      result.checks.visual === 'passed' &&
      result.checks.secondaryVisual === 'passed' &&
      result.checks.context === 'passed' &&
      (
        hasAudio
          ? result.checks.audio === 'passed'
          : result.checks.audio === 'not_applicable'
      )
    );
  }

  return true;
}
const moderation = {
  decision: result.decision,
  complete: result.complete,
  sha256: result.sha256,
  engine: result.engine.slice(0, 120),
  engineVersion: result.engineVersion.slice(0, 80),
  checks: {
    visual: result.checks.visual,
    secondaryVisual: result.checks.secondaryVisual,
    audio: result.checks.audio,
    context: result.checks.context
  },
  categories: Array.isArray(result.categories)
    ? result.categories.slice(0, 50).map(value => String(value).slice(0, 100))
    : [],
  completedAt: new Date(now()).toISOString()
};
const nextState = {
  approved: STATES.APPROVED,
  rejected: STATES.REJECTED,
  review_required: STATES.PENDING_REVIEW
}[result.decision];

record = await transitionLocked(
  record,
  nextState,
  {
    moderation,
    error: result.decision === 'rejected'
      ? {
          code: 'CONTENT_REJECTED',
          message: 'El contenido no superó la moderación.'
        }
      : result.decision === 'review_required'
        ? {
            code: 'MODERATION_REVIEW_REQUIRED',
            message: 'El contenido requiere revisión antes de publicarse.'
          }
        : null
  }
);


