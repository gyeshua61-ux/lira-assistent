'use strict';

const MUSIC_PROVIDERS = Object.freeze({
  spotify: {
    name: 'Spotify',
    searchUrl: query =>
      `https://open.spotify.com/search/${encodeURIComponent(query)}`
  },

  soundcloud: {
    name: 'SoundCloud',
    searchUrl: query =>
      `https://soundcloud.com/search/sounds?q=${encodeURIComponent(query)}`
  }
});

export function createMusicConnections({
  showToast,
  setStatus
}) {
  if (typeof showToast !== 'function') {
    throw new Error('Falta el sistema de notificaciones.');
  }

  const buttons = new Map();
  let destroyed = false;

  function getButton(provider) {
    return document.querySelector(
      `[data-provider="${provider}"]`
    );
  }

  function getStateElement(provider) {
    const ids = {
      spotify: 'spotifyState',
      soundcloud: 'soundcloudState'
    };

    const id = ids[provider];

    return id
      ? document.getElementById(id)
      : null;
  }

  function reportStatus(message, isError = false) {
    if (typeof setStatus === 'function') {
      setStatus(message, isError);
    }
  }

  function updateProvider(provider) {
    const config = MUSIC_PROVIDERS[provider];

    if (!config) return;

    const button = getButton(provider);
    const stateElement = getStateElement(provider);

    if (button) {
      button.dataset.connected = 'false';
      button.disabled = false;
      button.textContent = 'Explorar música ↗';

      button.setAttribute(
        'aria-label',
        `Explorar música en ${config.name}`
      );

      button.setAttribute('aria-busy', 'false');
    }

    if (stateElement) {
      stateElement.textContent = 'Catálogo público';
      stateElement.title =
        `Exploración pública de ${config.name}`;
    }
  }

  function validateSearchQuery(query) {
    if (typeof query !== 'string') {
      return '';
    }

    return query
      .trim()
      .replace(/\s+/g, ' ')
      .slice(0, 180);
  }

  function openOfficialSearch(provider, query) {
    const config = MUSIC_PROVIDERS[provider];

    if (!config) {
      throw new Error('Proveedor musical no compatible.');
    }

    const normalizedQuery = validateSearchQuery(query);

    if (!normalizedQuery) {
      showToast('Escribe el nombre de una canción o artista.');
      return false;
    }

    const destination = config.searchUrl(normalizedQuery);

    const parsedUrl = new URL(destination);

    const allowedHosts = {
      spotify: ['open.spotify.com'],
      soundcloud: ['soundcloud.com']
    };

    if (
      parsedUrl.protocol !== 'https:' ||
      !allowedHosts[provider].includes(parsedUrl.hostname) ||
      parsedUrl.username ||
      parsedUrl.password
    ) {
      throw new Error(
        'No se pudo validar la dirección oficial del servicio.'
      );
    }

    window.open(
      parsedUrl.toString(),
      '_blank',
      'noopener,noreferrer'
    );

    reportStatus(
      `Abriendo el catálogo público de ${config.name}.`
    );

    return true;
  }

  function requestSearch(provider) {
    const config = MUSIC_PROVIDERS[provider];

    if (!config || destroyed) return;

    const query = window.prompt(
      `¿Qué música quieres buscar en ${config.name}?`,
      ''
    );

    if (query === null) {
      return;
    }

    try {
      openOfficialSearch(provider, query);
    } catch (error) {
      const message = error.message ||
        `No se pudo abrir ${config.name}.`;

      reportStatus(message, true);
      showToast(message);
    }
  }

  function showLarkInstructions() {
    const instructions = [
      'IMPORTAR MÚSICA DESDE LARK PLAYER',
      '',
      '1. Abre Lark Player en tu teléfono.',
      '',
      '2. Selecciona la canción o el archivo de audio.',
      '',
      '3. Pulsa la opción Compartir.',
      '',
      '4. Selecciona LIRA en la lista de aplicaciones.',
      '',
      '5. LIRA recibirá el archivo para que puedas incorporarlo a tu biblioteca.',
      '',
      'La importación depende de que Lark Player permita compartir ese contenido.',
      '',
      'LIRA no necesita tu contraseña de Lark Player.'
    ].join('\n');

    window.alert(instructions);

    reportStatus(
      'Lark Player utiliza la importación mediante Compartir en Android.'
    );
  }

  function handleProviderClick(provider) {
    if (Object.hasOwn(MUSIC_PROVIDERS, provider)) {
      requestSearch(provider);
      return true;
    }

    if (provider === 'lark') {
      showLarkInstructions();
      return true;
    }

    return false;
  }

  function bindProvider(provider) {
    const button = getButton(provider);

    if (!button || buttons.has(provider)) {
      return;
    }

    const handler = event => {
      event.preventDefault();
      event.stopImmediatePropagation();

      handleProviderClick(provider);
    };

    button.addEventListener('click', handler);

    buttons.set(provider, {
      button,
      handler
    });
  }

  function bind() {
    for (const provider of Object.keys(MUSIC_PROVIDERS)) {
      bindProvider(provider);
      updateProvider(provider);
    }

    bindProvider('lark');
  }

  async function load() {
    if (destroyed) {
      return {};
    }

    const connections = {};

    for (const provider of Object.keys(MUSIC_PROVIDERS)) {
      updateProvider(provider);

      connections[provider] = {
        provider,
        connected: false,
        mode: 'public_catalog'
      };
    }

    reportStatus(
      'Catálogos públicos disponibles. No hay cuentas personales vinculadas.'
    );

    return connections;
  }

  function connect(provider) {
    if (!Object.hasOwn(MUSIC_PROVIDERS, provider)) {
      return false;
    }

    requestSearch(provider);
    return true;
  }

  function disconnect(provider) {
    if (!Object.hasOwn(MUSIC_PROVIDERS, provider)) {
      return false;
    }

    reportStatus(
      `${MUSIC_PROVIDERS[provider].name} funciona mediante catálogo público, sin cuenta vinculada.`
    );

    return true;
  }

  function handleCallback() {
    const url = new URL(window.location.href);

    const provider = url.searchParams.get('provider');
    const result = url.searchParams.get('result');

    if (
      !Object.hasOwn(MUSIC_PROVIDERS, provider) ||
      !['success', 'denied', 'error'].includes(result)
    ) {
      return false;
    }

    url.searchParams.delete('provider');
    url.searchParams.delete('result');

    window.history.replaceState(
      {},
      document.title,
      url.pathname + url.search + url.hash
    );

    if (result === 'success') {
      showToast(
        'La autorización anterior no representa una cuenta vinculada en el nuevo sistema.'
      );
    } else if (result === 'denied') {
      showToast(
        'La autorización anterior fue cancelada.'
      );
    } else {
      showToast(
        'El flujo de autorización anterior ya no está activo.'
      );
    }

    void load();

    return true;
  }

  function destroy() {
    if (destroyed) return;

    for (const { button, handler } of buttons.values()) {
      button.removeEventListener('click', handler);
    }

    buttons.clear();
    destroyed = true;
  }

  bind();

  return Object.freeze({
    load,
    connect,
    disconnect,
    handleCallback,
    destroy
  });
}
