'use strict';

const { getSecurityEvents } = require('./audit-log');

const SEVERITY_ORDER = {
  critical: 4,
  high: 3,
  medium: 2,
  low: 1
};

async function getAdminAlerts(limit = 50) {
  const events = await getSecurityEvents(limit);

  return events
    .sort((a, b) => {
      const severityDifference =
        (SEVERITY_ORDER[b.severity] || 0) -
        (SEVERITY_ORDER[a.severity] || 0);

      if (severityDifference !== 0) {
        return severityDifference;
      }

      return new Date(b.timestamp) - new Date(a.timestamp);
    });
}

async function getCriticalAlerts() {
  const events = await getSecurityEvents(200);

  return events.filter(event =>
    event.severity === 'critical'
  );
}

async function getAlertSummary() {
  const events = await getSecurityEvents(200);

  return {
    total: events.length,
    critical: events.filter(e => e.severity === 'critical').length,
    high: events.filter(e => e.severity === 'high').length,
    medium: events.filter(e => e.severity === 'medium').length,
    low: events.filter(e => e.severity === 'low').length
  };
}

module.exports = {
  getAdminAlerts,
  getCriticalAlerts,
  getAlertSummary
};
