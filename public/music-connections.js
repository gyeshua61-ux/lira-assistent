'use strict';

const SUPPORTED_PROVIDERS = Object.freeze({
  spotify: {
    name: 'Spotify',
    stateId: 'spotifyState',
    authorizationOrigin: 'https://accounts.spotify.com'
  },
  soundcloud: {
    name: 'SoundCloud',
    stateId: 'soundcloudState',
    authorizationOrigin: 'https://secure.soundcloud.com'
  }
});

export function createMusicConnections({
  apiRequest,
  showToast,
  setStatus
}) {
  if (typeof apiRequest !== 'function') {
    throw new Error('Falta el cliente API de LIRA Playlist.');
  }

  if (typeof showToast !== 'function') {
    throw new Error('Falta el sistema de notificaciones.');
  }

  const pending = new Set();
  const buttons = new Map();

  function getButton(provider) {
    return document.querySelector(
      `[data-provider="${provider}"]`
    );
  }

  function getStateElement(provider) {
    const config = SUPPORTED_PROVIDERS[provider];

    return config
      ? document.getElementById(config.stateId)
      : null;
  }

  function reportStatus(message, isError = false) {
    if (typeof setStatus === 'function') {
      setStatus(message, isError);
    }
  }

  function updateProvider(provider, connection) {
    const config = SUPPORTED_PROVIDERS[provider];

    if (!config) return;

    const button = getButton(provider);
    const stateElement = getStateElement(provider);

    if (!button || !stateElement) return;

    const connected = connection?.connected === true;
    const accountName = typeof connection?.accountName === 'string'
      ? connection.accountName.trim()
      : '';

    button.dataset.connected = String(connected);

    button.textContent = connected
      ? 'Desvincular cuenta'
      : 'Vincular cuenta ↗';

    stateElement.textContent = connected
      ? accountName
        ? `Vinculado · ${accountName}`
        : 'Vinculado'
      : 'No vinculado';

    stateElement.title = connected
      ? `Cuenta ${config.name} conectada`
      : `Cuenta ${config.name} no conectada`;

    button.setAttribute(
      'aria-label',
      connected
        ? `Desvincular ${config.name}`
        : `Vincular ${config.name}`
    );
  }

  function setBusy(provider, busy) {
    const button = getButton(provider);

    if (!button) return;

    if (busy) {
      if (button.dataset.busy === 'true') return;

      button.dataset.previousText = button.textContent;
      button.dataset.busy = 'true';

      button.disabled = true;
      button.setAttribute('aria-busy', 'true');
      button.textContent = 'Procesando…';

      return;
    }

    const wasBusy = button.dataset.busy === 'true';

    button.disabled = false;
    button.setAttribute('aria-busy', 'false');

    if (wasBusy && button.textContent === 'Procesando…') {
      button.textContent =
        button.dataset.previousText || 'Vincular cuenta ↗';
    }

    delete button.dataset.previousText;
    delete button.dataset.busy;
  }

  function validateAuthorizationUrl(value, config) {
    if (typeof value !== 'string' || !value.trim()) {
      throw new Error(
        'El proveedor no entregó una autorización válida.'
      );
    }

    let authorizationUrl;

    try {
      authorizationUrl = new URL(value);
    } catch (_) {
      throw new Error(
        'La dirección de autorización no es válida.'
      );
    }

    if (
      authorizationUrl.origin !== config.authorizationOrigin ||
      authorizationUrl.protocol !== 'https:' ||
      authorizationUrl.username ||
      authorizationUrl.password
    ) {
      throw new Error(
        'La dirección de autorización no pertenece al proveedor oficial.'
      );
    }

    return authorizationUrl;
  }

  async function load() {
    const response = await apiRequest(
      '/music/connections'
    );

    if (
      response?.success !== true ||
      !Array.isArray(response.connections)
    ) {
      throw new Error(
        'LIRA no pudo consultar las cuentas musicales.'
      );
    }

    const connections = {};

    for (const item of response.connections) {
      if (
        !item ||
        !Object.hasOwn(SUPPORTED_PROVIDERS, item.provider)
      ) {
        continue;
      }

      connections[item.provider] = item;

      updateProvider(item.provider, item);
    }

    for (const provider of Object.keys(SUPPORTED_PROVIDERS)) {
      if (!connections[provider]) {
        updateProvider(provider, {
          connected: false
        });
      }
    }

    reportStatus('Conexiones musicales actualizadas.');

    return connections;
  }

  async function connect(provider) {
    const config = SUPPORTED_PROVIDERS[provider];

    if (!config || pending.has(provider)) return;

    pending.add(provider);
    setBusy(provider, true);

    try {
      const response = await apiRequest(
        `/music/${provider}/connect/start`,
        {
          method: 'POST'
        }
      );

      if (response?.success !== true) {
        throw new Error(
          response?.error ||
          `No se pudo iniciar la conexión con ${config.name}.`
        );
      }

      const authorizationUrl = validateAuthorizationUrl(
        response.authorizeUrl,
        config
      );

      reportStatus(
        `Abriendo autorización oficial de ${config.name}…`
      );

      window.location.assign(
        authorizationUrl.toString()
      );
    } catch (error) {
      pending.delete(provider);
      setBusy(provider, false);

      const message = error.message ||
        `No se pudo iniciar la conexión con ${config.name}.`;

      reportStatus(message, true);
      showToast(message);
    }
  }

  async function disconnect(provider) {
    const config = SUPPORTED_PROVIDERS[provider];

    if (!config || pending.has(provider)) return;

    const confirmed = window.confirm(
      `¿Quieres desconectar tu cuenta de ${config.name} de LIRA Playlist?`
    );

    if (!confirmed) return;

    pending.add(provider);
    setBusy(provider, true);

    try {
      const response = await apiRequest(
        `/music/${provider}/disconnect`,
        {
          method: 'POST'
        }
      );

      if (response?.success !== true) {
        throw new Error(
          response?.error ||
          `No se pudo desconectar ${config.name}.`
        );
      }

      await load();

      showToast(
        `Cuenta de ${config.name} desconectada.`
      );

      reportStatus(
        `Cuenta de ${config.name} desconectada.`
      );
    } catch (error) {
      const message = error.message ||
        `No se pudo desconectar ${config.name}.`;

      reportStatus(message, true);
      showToast(message);

      try {
        await load();
      } catch (_) {
        reportStatus(
          'No se pudo actualizar el estado de las conexiones.',
          true
        );
      }
    } finally {
      pending.delete(provider);
      setBusy(provider, false);
    }
  }

  function handleProviderClick(provider) {
    if (!Object.hasOwn(SUPPORTED_PROVIDERS, provider)) {
      return false;
    }

    const button = getButton(provider);

    if (!button || pending.has(provider)) {
      return true;
    }

    if (button.dataset.connected === 'true') {
      void disconnect(provider);
    } else {
      void connect(provider);
    }

    return true;
  }

  function bind() {
    for (const provider of Object.keys(SUPPORTED_PROVIDERS)) {
      const button = getButton(provider);

      if (!button || buttons.has(provider)) continue;

      const handler = event => {
        event.preventDefault();
        handleProviderClick(provider);
      };

      button.addEventListener('click', handler);

      buttons.set(provider, {
        button,
        handler
      });
    }

    const larkButton = getButton('lark');

    if (larkButton && !buttons.has('lark')) {
      const larkHandler = event => {
        event.preventDefault();
        event.stopImmediatePropagation();

        const instructions = [
          'Para importar música de Lark Player a LIRA Playlist:',
          '',
          '1. Abre Lark Player en tu teléfono.',
          '2. Selecciona la canción o el archivo de audio.',
          '3. Pulsa Compartir.',
          '4. Elige LIRA para enviar el audio.',
          '',
          'LIRA recibirá el archivo para que puedas incorporarlo a tu biblioteca. La opción depende de que Lark Player permita compartir esa canción.'
        ].join('\n');

        window.alert(instructions);
      };

      larkButton.addEventListener('click', larkHandler);

      buttons.set('lark', {
        button: larkButton,
        handler: larkHandler
      });
    }
  }

  function handleCallback() {
    const url = new URL(window.location.href);

    const provider = url.searchParams.get('provider');
    const result = url.searchParams.get('result');

    if (
      !Object.hasOwn(SUPPORTED_PROVIDERS, provider) ||
      !['success', 'denied', 'error'].includes(result)
    ) {
      return false;
    }

    const name = SUPPORTED_PROVIDERS[provider].name;

    if (result === 'success') {
      showToast(
        `${name} autorizó la conexión. Actualizando estado…`
      );
    } else if (result === 'denied') {
      showToast(
        `La autorización de ${name} fue cancelada.`
      );
    } else {
      showToast(
        `No se pudo completar la conexión con ${name}.`
      );
    }

    url.searchParams.delete('provider');
    url.searchParams.delete('result');

    window.history.replaceState(
      {},
      document.title,
      url.pathname + url.search + url.hash
    );

    if (result === 'success') {
      void load().catch(error => {
        reportStatus(
          error.message ||
          'No se pudo actualizar el estado de la conexión.',
          true
        );

        showToast(
          'La autorización terminó, pero no se pudo actualizar el estado.'
        );
      });
    }

    return true;
  }

  function destroy() {
    for (const { button, handler } of buttons.values()) {
      button.removeEventListener('click', handler);
    }

    buttons.clear();
    pending.clear();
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
