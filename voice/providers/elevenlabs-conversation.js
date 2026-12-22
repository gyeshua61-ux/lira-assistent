'use strict';

const ELEVENLABS_API_URL =
  'https://api.elevenlabs.io/v1/convai/conversation/token';

async function createConversationToken({
  apiKey,
  agentId
} = {}) {
  if (
    typeof apiKey !== 'string' ||
    !apiKey.trim()
  ) {
    throw new Error(
      'Falta la clave API de ElevenLabs.'
    );
  }

  if (
    typeof agentId !== 'string' ||
    !agentId.trim() ||
    !agentId.startsWith('agent_')
  ) {
    throw new Error(
      'El identificador del agente de ElevenLabs no es válido.'
    );
  }

  const url = new URL(ELEVENLABS_API_URL);

  url.searchParams.set(
    'agent_id',
    agentId.trim()
  );

  let response;

  try {
    response = await fetch(url, {
      method: 'GET',
      headers: {
        'xi-api-key': apiKey.trim(),
        Accept: 'application/json'
      },
      signal: AbortSignal.timeout(15000)
    });
  } catch (error) {
    throw new Error(
      error.name === 'TimeoutError'
        ? 'ElevenLabs tardó demasiado en preparar la conversación.'
        : 'No se pudo conectar con el servicio conversacional de ElevenLabs.'
    );
  }

  if (!response.ok) {
    if (response.status === 401 || response.status === 403) {
      throw new Error(
        'ElevenLabs rechazó el acceso a Conversational AI. Revisa los permisos de la clave API.'
      );
    }

    if (response.status === 404) {
      throw new Error(
        'No se encontró el agente conversacional configurado.'
      );
    }

    if (response.status === 429) {
      throw new Error(
        'ElevenLabs alcanzó el límite de solicitudes.'
      );
    }

    throw new Error(
      `ElevenLabs no pudo crear la sesión. Código: ${response.status}.`
    );
  }

  let data;

  try {
    data = await response.json();
  } catch {
    throw new Error(
      'ElevenLabs devolvió una respuesta inválida.'
    );
  }

  if (
    !data ||
    typeof data.token !== 'string' ||
    !data.token.trim()
  ) {
    throw new Error(
      'ElevenLabs no devolvió un token de conversación válido.'
    );
  }

  return {
    token: data.token.trim()
  };
}

module.exports = {
  createConversationToken
};
