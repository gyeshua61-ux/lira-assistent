function toQuarantineResult(result) {
  const fallbackChecks = {
    visual: 'review',
    secondaryVisual: 'review',
    audio: 'review',
    context: 'review'
  };

  const validStatuses = [
    'passed',
    'failed',
    'review',
    'not_applicable'
  ];

  if (
    !isObject(result) ||
    !isHash(result.sha256) ||
    typeof result.complete !== 'boolean' ||
    !isObject(result.checks)
  ) {
    return {
      sha256: isHash(result?.sha256)
        ? result.sha256
        : null,
      complete: false,
      decision: 'review_required',
      engine: typeof result?.engine === 'string'
        ? result.engine
        : ENGINE_NAME,
      engineVersion: typeof result?.engineVersion === 'string'
        ? result.engineVersion
        : ENGINE_VERSION,
      checks: fallbackChecks,
      categories: ['MODERATION_REVIEW_REQUIRED']
    };
  }

  const checks = {
    visual: validStatuses.includes(result.checks.visual)
      ? result.checks.visual
      : 'review',
    secondaryVisual: validStatuses.includes(result.checks.secondaryVisual)
      ? result.checks.secondaryVisual
      : 'review',
    audio: validStatuses.includes(result.checks.audio)
      ? result.checks.audio
      : 'review',
    context: validStatuses.includes(result.checks.context)
      ? result.checks.context
      : 'review'
  };

  const categories = Array.isArray(result.categories)
    ? result.categories
        .slice(0, MAX_CATEGORIES)
        .map(value => String(value).slice(0, MAX_CATEGORY_LENGTH))
    : [];

  const base = {
    sha256: result.sha256,
    complete: result.complete,
    engine: typeof result.engine === 'string'
      ? result.engine.slice(0, 120)
      : ENGINE_NAME,
    engineVersion: typeof result.engineVersion === 'string'
      ? result.engineVersion.slice(0, 80)
      : ENGINE_VERSION,
    checks,
    categories
  };

  if (result.decision === 'review_required') {
    return {
      ...base,
      decision: 'review_required'
    };
  }

  if (
    result.complete !== true ||
    !['approved', 'rejected'].includes(result.decision)
  ) {
    return {
      ...base,
      decision: 'review_required'
    };
  }

  const allRequiredChecksPassed =
    checks.visual === 'passed' &&
    checks.secondaryVisual === 'passed' &&
    checks.context === 'passed' &&
    (
      checks.audio === 'passed' ||
      checks.audio === 'not_applicable'
    );

  if (result.decision === 'approved' && allRequiredChecksPassed) {
    return {
      ...base,
      decision: 'approved'
    };
  }

  if (result.decision === 'rejected') {
    return {
      ...base,
      decision: 'rejected'
    };
  }

  return {
    ...base,
    decision: 'review_required'
  };
}
