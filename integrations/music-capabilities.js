'use strict';

const SUPPORTED_PROVIDERS = new Set([
  'spotify',
  'soundcloud'
]);

const SPOTIFY_SCOPES = Object.freeze({
  privatePlaylists: 'playlist-read-private',
  collaborativePlaylists: 'playlist-read-collaborative',
  savedLibrary: 'user-library-read',
  playbackRead: 'user-read-playback-state',
  playbackControl: 'user-modify-playback-state'
});

function normalizeScopes(value) {
  const values = Array.isArray(value)
    ? value
    : typeof value === 'string'
      ? value.split(/\s+/)
      : [];

  return new Set(
    values
      .filter(scope => typeof scope === 'string')
      .map(scope => scope.trim())
      .filter(Boolean)
  );
}

function normalizeSpotifyTier(value) {
  if (typeof value !== 'string') {
    return 'unknown';
  }

  const tier = value.trim().toLowerCase();

  if (tier === 'premium') {
    return 'premium';
  }

  if (tier === 'free' || tier === 'open') {
    return 'free';
  }

  return 'unknown';
}

function resolveMusicCapabilities(provider, connection = {}) {
  if (!SUPPORTED_PROVIDERS.has(provider)) {
    throw new TypeError('Proveedor musical no admitido.');
  }

  const connected = connection.connected === true;

  const scopes = normalizeScopes(
    connection.scopes || connection.scope
  );

  if (provider === 'spotify') {
    const accountTier = normalizeSpotifyTier(
      connection.accountTier
    );

    const tierDetected = accountTier !== 'unknown';

    const capabilities = {
      openInProvider: true,
      embedPlayer: true,
      previewFallback: true,

      readPrivatePlaylists:
        connected &&
        scopes.has(SPOTIFY_SCOPES.privatePlaylists),

      readCollaborativePlaylists:
        connected &&
        scopes.has(SPOTIFY_SCOPES.collaborativePlaylists),

      readSavedLibrary:
        connected &&
        scopes.has(SPOTIFY_SCOPES.savedLibrary),

      readPlaybackState:
        connected &&
        scopes.has(SPOTIFY_SCOPES.playbackRead),

      remotePlaybackControl:
        connected &&
        accountTier === 'premium' &&
        scopes.has(SPOTIFY_SCOPES.playbackControl),

      // Se activa cuando exista una integración de
      // reproducción completa autorizada e implementada.
      inAppFullStreaming: false
    };

    return Object.freeze({
      provider,
      connected,
      accountTier,

      tierDetection: tierDetected
        ? 'detected'
        : 'unavailable',

      tierSource: tierDetected
        ? connection.accountTierSource || 'provider_profile'
        : null,

      capabilities: Object.freeze(capabilities)
    });
  }

  return Object.freeze({
    provider,
    connected,
    accountTier: 'unknown',
    tierDetection: 'not_exposed',
    tierSource: null,

    capabilities: Object.freeze({
      openInProvider: true,
      publicWidgetPlayback: true,
      widgetPlaybackControl: true,
      readAccountLibrary: connected,
      customStreamPlayback: false
    })
  });
}

module.exports = {
  normalizeScopes,
  normalizeSpotifyTier,
  resolveMusicCapabilities
};
