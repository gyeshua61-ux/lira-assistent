'use strict';

const express = require('express');
const crypto = require('crypto');

const {
  getFirestore,
  FieldValue
} = require('firebase-admin/firestore');

const { getMessaging } = require('firebase-admin/messaging');
const { AccessToken } = require('livekit-server-sdk');

const {
  getFirebaseApp,
  requireAuth
} = require('./auth');

const router = express.Router();

router.use(requireAuth);

let database = null;

function getDatabase() {
  if (!database) {
    database = getFirestore(getFirebaseApp());
  }

  return database;
}

function getLiveKitConfig() {
  const config = {
    url: process.env.LIVEKIT_URL,
    apiKey: process.env.LIVEKIT_API_KEY,
    apiSecret: process.env.LIVEKIT_API_SECRET
  };

  if (!config.url || !config.apiKey || !config.apiSecret) {
    const error = new Error('LiveKit no está configurado.');
    error.statusCode = 503;
    throw error;
  }

  return config;
}

function validateCallId(value) {
  return typeof value === 'string' &&
    /^[a-f0-9-]{36}$/i.test(value);
}

function isParticipant(call, uid) {
  return call &&
    (call.callerUid === uid || call.calleeUid === uid);
}

function normalizeCallerProfile(profile) {
  const source = profile || {};

  const displayName = typeof source.displayName === 'string'
    ? source.displayName.trim().slice(0, 80)
    : '';

  const liraId = typeof source.liraId === 'string'
    ? source.liraId.trim().slice(0, 40)
    : '';

  const photoUrl = typeof source.photoUrl === 'string'
    ? source.photoUrl.trim().slice(0, 512)
    : '';

  return {
    displayName: displayName || 'Usuario LIRA',
    liraId,
    photoUrl
  };
}

async function createParticipantToken(roomName, uid) {
  const config = getLiveKitConfig();

  const token = new AccessToken(
    config.apiKey,
    config.apiSecret,
    {
      identity: uid,
      ttl: '1h'
    }
  );

  token.addGrant({
    roomJoin: true,
    room: roomName,
    canPublish: true,
    canSubscribe: true,
    canPublishData: true
  });

  return {
    serverUrl: config.url,
    participantToken: await token.toJwt()
  };
}

/**
 * Envía la invitación FCM a todos los dispositivos registrados
 * del destinatario.
 *
 * Los valores del campo data de FCM deben ser cadenas.
 * Se devuelve el resultado real para que la aplicación pueda
 * distinguir entre una entrega posible y un dispositivo sin registrar.
 */
async function sendCallNotification(
  uid,
  callId,
  callType,
  callerProfile
) {
  const db = getDatabase();

  const snapshot = await db
    .collection('users')
    .doc(uid)
    .collection('privateCallDevices')
    .get();

  const tokens = snapshot.docs
    .map(document => ({
      ref: document.ref,
      token: document.data().token
    }))
    .filter(item =>
      typeof item.token === 'string' &&
      item.token.trim().length > 0
    );

  if (!tokens.length) {
    return {
      sent: false,
      status: 'no_device',
      registeredDevices: 0,
      successCount: 0,
      failureCount: 0
    };
  }

  const profile = normalizeCallerProfile(callerProfile);

  const messaging = getMessaging(getFirebaseApp());

  const response = await messaging.sendEachForMulticast({
    tokens: tokens.map(item => item.token),
    data: {
      type: 'private_call',
      callId: String(callId),
      callType: String(callType),
      callerName: profile.displayName,
      callerLiraId: profile.liraId,
      callerPhotoUrl: profile.photoUrl
    },
    android: {
      priority: 'high',
      ttl: 60000
    }
  });

  const removals = [];

  response.responses.forEach((result, index) => {
    if (
      !result.success &&
      [
        'messaging/invalid-registration-token',
        'messaging/registration-token-not-registered'
      ].includes(result.error?.code)
    ) {
      removals.push(tokens[index].ref.delete());
    }
  });

  if (removals.length) {
    await Promise.all(removals);
  }

  const successCount = Number(response.successCount || 0);
  const failureCount = Number(response.failureCount || 0);

  let status = 'failed';

  if (successCount > 0 && failureCount === 0) {
    status = 'sent';
  } else if (successCount > 0) {
    status = 'partial';
  }

  return {
    sent: successCount > 0,
    status,
    registeredDevices: tokens.length,
    successCount,
    failureCount
  };
}

// Registrar o actualizar un dispositivo para recibir llamadas.
router.post('/private-calls/devices', async (req, res) => {
  const token = String(req.body?.token || '').trim();

  if (!token || token.length > 4096) {
    return res.status(400).json({
      success: false,
      error: 'El token del dispositivo no es válido.'
    });
  }

  try {
    const db = getDatabase();

    const deviceId = crypto
      .createHash('sha256')
      .update(token)
      .digest('hex');

    await db.collection('users')
      .doc(req.user.uid)
      .collection('privateCallDevices')
      .doc(deviceId)
      .set({
        token,
        updatedAt: FieldValue.serverTimestamp()
      }, { merge: true });

    return res.json({
      success: true
    });

  } catch (error) {
    console.error(
      '[PRIVATE_CALL_DEVICE_ERROR]',
      error.message
    );

    return res.status(500).json({
      success: false,
      error: 'No se pudo registrar el dispositivo.'
    });
  }
});

// Eliminar el registro de un dispositivo.
router.delete('/private-calls/devices', async (req, res) => {
  const token = String(req.body?.token || '').trim();

  if (!token) {
    return res.status(400).json({
      success: false,
      error: 'Falta el token del dispositivo.'
    });
  }

  try {
    const deviceId = crypto
      .createHash('sha256')
      .update(token)
      .digest('hex');

    await getDatabase()
      .collection('users')
      .doc(req.user.uid)
      .collection('privateCallDevices')
      .doc(deviceId)
      .delete();

    return res.json({
      success: true
    });

  } catch (error) {
    console.error(
      '[PRIVATE_CALL_DEVICE_DELETE_ERROR]',
      error.message
    );

    return res.status(500).json({
      success: false,
      error: 'No se pudo eliminar el dispositivo.'
    });
  }
});

// Iniciar una llamada privada.
router.post('/private-calls', async (req, res) => {
  const conversationId = String(
    req.body?.conversationId || ''
  );

  const callType = req.body?.callType;

  if (
    !/^[a-f0-9]{64}$/.test(conversationId) ||
    !['audio', 'video'].includes(callType)
  ) {
    return res.status(400).json({
      success: false,
      error: 'Los datos de la llamada no son válidos.'
    });
  }

  try {
    const db = getDatabase();

    const conversationSnapshot = await db
      .collection('privateConversations')
      .doc(conversationId)
      .get();

    if (!conversationSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'La conversación no existe.'
      });
    }

    const conversation = conversationSnapshot.data() || {};

    if (
      !Array.isArray(conversation.participantUids) ||
      !conversation.participantUids.includes(req.user.uid)
    ) {
      return res.status(403).json({
        success: false,
        error: 'No perteneces a esta conversación.'
      });
    }

    const calleeUid = conversation.participantUids.find(
      uid => uid !== req.user.uid
    );

    if (!calleeUid) {
      return res.status(400).json({
        success: false,
        error: 'No se encontró al destinatario.'
      });
    }

    getLiveKitConfig();

    const callId = crypto.randomUUID();
    const roomName = `lira_${callId}`;

    const callRef = db
      .collection('privateCalls')
      .doc(callId);

    await callRef.set({
      callId,
      conversationId,
      callerUid: req.user.uid,
      calleeUid,
      callType,
      roomName,
      status: 'ringing',
      notificationStatus: 'pending',
      notificationSent: false,
      createdAt: FieldValue.serverTimestamp(),
      updatedAt: FieldValue.serverTimestamp()
    });

    let notification = {
      sent: false,
      status: 'failed',
      registeredDevices: 0,
      successCount: 0,
      failureCount: 0
    };

    try {
      const callerSnapshot = await db
        .collection('users')
        .doc(req.user.uid)
        .get();

      const callerProfile = normalizeCallerProfile(
        callerSnapshot.exists
          ? callerSnapshot.data()
          : {}
      );

      notification = await sendCallNotification(
        calleeUid,
        callId,
        callType,
        callerProfile
      );

    } catch (notificationError) {
      console.error(
        '[PRIVATE_CALL_NOTIFICATION_ERROR]',
        notificationError.message
      );

      notification = {
        sent: false,
        status: 'failed',
        registeredDevices: 0,
        successCount: 0,
        failureCount: 0
      };
    }

    await callRef.update({
      notificationStatus: notification.status,
      notificationSent: notification.sent,
      updatedAt: FieldValue.serverTimestamp()
    });

    return res.status(201).json({
      success: true,
      result: {
        callId,
        status: 'ringing',
        callType
      },
      notification
    });

  } catch (error) {
    console.error(
      '[PRIVATE_CALL_CREATE_ERROR]',
      error.message
    );

    return res.status(error.statusCode || 500).json({
      success: false,
      error: error.statusCode === 503
        ? error.message
        : 'No se pudo iniciar la llamada.'
    });
  }
});

// Aceptar una llamada entrante.
router.post('/private-calls/:callId/accept', async (req, res) => {
  const callId = String(req.params.callId || '');

  if (!validateCallId(callId)) {
    return res.status(400).json({
      success: false,
      error: 'El identificador de llamada no es válido.'
    });
  }

  try {
    const db = getDatabase();
    const callRef = db.collection('privateCalls').doc(callId);

    await db.runTransaction(async transaction => {
      const snapshot = await transaction.get(callRef);

      if (!snapshot.exists) {
        const error = new Error('La llamada no existe.');
        error.statusCode = 404;
        throw error;
      }

      const call = snapshot.data() || {};

      if (call.calleeUid !== req.user.uid) {
        const error = new Error('No puedes aceptar esta llamada.');
        error.statusCode = 403;
        throw error;
      }

      if (call.status !== 'ringing') {
        const error = new Error('La llamada ya no está disponible.');
        error.statusCode = 409;
        throw error;
      }

      transaction.update(callRef, {
        status: 'accepted',
        acceptedAt: FieldValue.serverTimestamp(),
        updatedAt: FieldValue.serverTimestamp()
      });
    });

    const snapshot = await callRef.get();
    const call = snapshot.data();

    const credentials = await createParticipantToken(
      call.roomName,
      req.user.uid
    );

    return res.json({
      success: true,
      result: {
        callId,
        status: call.status,
        callType: call.callType,
        ...credentials
      }
    });

  } catch (error) {
    console.error(
      '[PRIVATE_CALL_ACCEPT_ERROR]',
      error.message
    );

    return res.status(error.statusCode || 500).json({
      success: false,
      error: error.message || 'No se pudo aceptar la llamada.'
    });
  }
});
// Consultar estado y obtener credenciales al ser aceptada.
router.get('/private-calls/:callId', async (req, res) => {
  const callId = String(req.params.callId || '');

  if (!validateCallId(callId)) {
    return res.status(400).json({
      success: false,
      error: 'El identificador de llamada no es válido.'
    });
  }

  try {
    const snapshot = await getDatabase()
      .collection('privateCalls')
      .doc(callId)
      .get();

    if (!snapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'La llamada no existe.'
      });
    }

    const call = snapshot.data() || {};

    if (!isParticipant(call, req.user.uid)) {
      return res.status(403).json({
        success: false,
        error: 'No tienes acceso a esta llamada.'
      });
    }

    const result = {
      callId,
      status: call.status,
      callType: call.callType
    };

    if (call.status === 'accepted') {
      Object.assign(
        result,
        await createParticipantToken(
          call.roomName,
          req.user.uid
        )
      );
    }

    return res.json({
      success: true,
      result
    });

  } catch (error) {
    console.error(
      '[PRIVATE_CALL_STATUS_ERROR]',
      error.message
    );

    return res.status(error.statusCode || 500).json({
      success: false,
      error: 'No se pudo consultar la llamada.'
    });
  }
});

// Rechazar o finalizar una llamada.
router.post('/private-calls/:callId/end', async (req, res) => {
  const callId = String(req.params.callId || '');
  const action = req.body?.action;

  if (
    !validateCallId(callId) ||
    !['reject', 'cancel', 'end'].includes(action)
  ) {
    return res.status(400).json({
      success: false,
      error: 'La solicitud no es válida.'
    });
  }

  try {
    const db = getDatabase();
    const callRef = db.collection('privateCalls').doc(callId);

    await db.runTransaction(async transaction => {
      const snapshot = await transaction.get(callRef);

      if (!snapshot.exists) {
        const error = new Error('La llamada no existe.');
        error.statusCode = 404;
        throw error;
      }

      const call = snapshot.data() || {};

      if (!isParticipant(call, req.user.uid)) {
        const error = new Error('No tienes acceso a esta llamada.');
        error.statusCode = 403;
        throw error;
      }

      if (
        call.status === 'ended' ||
        call.status === 'rejected'
      ) {
        return;
      }

      if (
        action === 'reject' &&
        (
          call.calleeUid !== req.user.uid ||
          call.status !== 'ringing'
        )
      ) {
        const error = new Error(
          'No puedes rechazar esta llamada.'
        );
        error.statusCode = 409;
        throw error;
      }

      if (
        action === 'cancel' &&
        (
          call.callerUid !== req.user.uid ||
          call.status !== 'ringing'
        )
      ) {
        const error = new Error(
          'No puedes cancelar esta llamada.'
        );
        error.statusCode = 409;
        throw error;
      }

      transaction.update(callRef, {
        status: action === 'reject'
          ? 'rejected'
          : 'ended',
        endedAt: FieldValue.serverTimestamp(),
        endedBy: req.user.uid,
        updatedAt: FieldValue.serverTimestamp()
      });
    });

    return res.json({
      success: true,
      result: {
        callId,
        status: action === 'reject'
          ? 'rejected'
          : 'ended'
      }
    });

  } catch (error) {
    console.error(
      '[PRIVATE_CALL_END_ERROR]',
      error.message
    );

    return res.status(error.statusCode || 500).json({
      success: false,
      error: error.message || 'No se pudo finalizar la llamada.'
    });
  }
});

module.exports = router;
