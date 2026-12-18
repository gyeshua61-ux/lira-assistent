'use strict';

const express = require('express');
const {
  getFirestore,
  FieldValue
} = require('firebase-admin/firestore');
const {
  getFirebaseApp,
  requireAuth
} = require('./auth');

const router = express.Router();

router.use(requireAuth);

function getDatabase() {
  return getFirestore(getFirebaseApp());
}

function normalizeLiraId(value) {
  if (typeof value !== 'string') return null;

  const normalized = value.trim()
    .replace(/^@/, '')
    .toLowerCase();

  return /^[a-z0-9_]{3,20}$/.test(normalized)
    ? normalized
    : null;
}

async function findUserId(db, value) {
  const normalized = normalizeLiraId(value);
  if (!normalized) return null;

  const snapshot = await db
    .collection('liraIds')
    .doc(normalized)
    .get();

  if (!snapshot.exists) return null;

  const uid = snapshot.data()?.uid;

  return typeof uid === 'string' && uid
    ? uid
    : null;
}

async function getCount(collection) {
  const snapshot = await collection.count().get();
  return snapshot.data().count;
}

async function getStats(db, targetUid, currentUid) {
  const target = db.collection('users').doc(targetUid);

  const [
    profileSnapshot,
    posts,
    followers,
    following,
    relation,
    request
  ] = await Promise.all([
    target.get(),
    getCount(target.collection('posts')),
    getCount(target.collection('followers')),
    getCount(target.collection('following')),
    currentUid === targetUid
      ? Promise.resolve(null)
      : target.collection('followers').doc(currentUid).get(),
    currentUid === targetUid
      ? Promise.resolve(null)
      : target.collection('followRequests').doc(currentUid).get()
  ]);

  const profile = profileSnapshot.exists
    ? profileSnapshot.data() || {}
    : {};

  return {
    posts,
    followers,
    following,
    isFollowing: relation ? relation.exists : false,
    isPrivate: profile.isPrivate === true,
    requestPending: request ? request.exists : false
  };
}

function sendServerError(res, error, tag, message) {
  console.error(`[${tag}]`, {
    code: error.code || tag,
    message: error.message
  });

  return res.status(500).json({
    success: false,
    error: message
  });
}

// Estadísticas y estado de seguimiento de un perfil.
router.get('/social/profile-stats/:liraId', async (req, res) => {
  try {
    const db = getDatabase();
    const targetUid = await findUserId(db, req.params.liraId);

    if (!targetUid) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    const stats = await getStats(
      db,
      targetUid,
      req.user.uid
    );

    return res.json({
      success: true,
      result: stats
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'SOCIAL_PROFILE_STATS_ERROR',
      'No se pudieron consultar las estadísticas del perfil.'
    );
  }
});

// Seguir una cuenta pública o solicitar acceso a una privada.
router.post('/social/follow/:liraId', async (req, res) => {
  try {
    const db = getDatabase();
    const targetUid = await findUserId(db, req.params.liraId);

    if (!targetUid) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    if (targetUid === req.user.uid) {
      return res.status(400).json({
        success: false,
        error: 'No puedes seguir tu propia cuenta.'
      });
    }

    const currentRef = db.collection('users').doc(req.user.uid);
    const targetRef = db.collection('users').doc(targetUid);

    const followingRef = currentRef
      .collection('following')
      .doc(targetUid);

    const followerRef = targetRef
      .collection('followers')
      .doc(req.user.uid);

    const requestRef = targetRef
      .collection('followRequests')
      .doc(req.user.uid);

    const requesterSnapshot = await currentRef.get();

    if (!requesterSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró tu perfil.'
      });
    }

    const requester = requesterSnapshot.data() || {};

    const result = await db.runTransaction(async transaction => {
      const [
        targetSnapshot,
        followingSnapshot,
        followerSnapshot,
        requestSnapshot
      ] = await Promise.all([
        transaction.get(targetRef),
        transaction.get(followingRef),
        transaction.get(followerRef),
        transaction.get(requestRef)
      ]);

      if (!targetSnapshot.exists) {
        return { notFound: true };
      }

      if (followingSnapshot.exists && followerSnapshot.exists) {
        return {
          following: true,
          requestPending: false
        };
      }

      const target = targetSnapshot.data() || {};

      if (target.isPrivate === true) {
        if (!requestSnapshot.exists) {
          transaction.set(requestRef, {
            uid: req.user.uid,
            liraId: requester.liraId || '',
            displayName: requester.displayName || '',
            photoUrl: requester.photoUrl || null,
            createdAt: FieldValue.serverTimestamp()
          });
        }

        return {
          following: false,
          requestPending: true
        };
      }

      transaction.set(followingRef, {
        uid: targetUid,
        createdAt: FieldValue.serverTimestamp()
      }, { merge: true });

      transaction.set(followerRef, {
        uid: req.user.uid,
        createdAt: FieldValue.serverTimestamp()
      }, { merge: true });

      if (requestSnapshot.exists) {
        transaction.delete(requestRef);
      }

      return {
        following: true,
        requestPending: false
      };
    });

    if (result.notFound) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    const stats = await getStats(
      db,
      targetUid,
      req.user.uid
    );

    return res.json({
      success: true,
      result: {
        ...result,
        ...stats
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'SOCIAL_FOLLOW_ERROR',
      'No se pudo completar la solicitud de seguimiento.'
    );
  }
});

// Dejar de seguir o cancelar una solicitud pendiente.
router.delete('/social/follow/:liraId', async (req, res) => {
  try {
    const db = getDatabase();
    const targetUid = await findUserId(db, req.params.liraId);

    if (!targetUid) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró este perfil.'
      });
    }

    if (targetUid === req.user.uid) {
      return res.status(400).json({
        success: false,
        error: 'No puedes dejar de seguir tu propia cuenta.'
      });
    }

    const currentRef = db.collection('users').doc(req.user.uid);
    const targetRef = db.collection('users').doc(targetUid);

    const followingRef = currentRef
      .collection('following')
      .doc(targetUid);

    const followerRef = targetRef
      .collection('followers')
      .doc(req.user.uid);

    const requestRef = targetRef
      .collection('followRequests')
      .doc(req.user.uid);

    await db.runTransaction(async transaction => {
      const [
        followingSnapshot,
        followerSnapshot,
        requestSnapshot
      ] = await Promise.all([
        transaction.get(followingRef),
        transaction.get(followerRef),
        transaction.get(requestRef)
      ]);

      if (followingSnapshot.exists) {
        transaction.delete(followingRef);
      }

      if (followerSnapshot.exists) {
        transaction.delete(followerRef);
      }

      if (requestSnapshot.exists) {
        transaction.delete(requestRef);
      }
    });

    const stats = await getStats(
      db,
      targetUid,
      req.user.uid
    );

    return res.json({
      success: true,
      result: {
        following: false,
        requestPending: false,
        ...stats
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'SOCIAL_UNFOLLOW_ERROR',
      'No se pudo dejar de seguir esta cuenta.'
    );
  }
});

// Consultar solicitudes recibidas por la cuenta autenticada.
router.get('/social/follow-requests', async (req, res) => {
  try {
    const db = getDatabase();

    const snapshot = await db
      .collection('users')
      .doc(req.user.uid)
      .collection('followRequests')
      .orderBy('createdAt', 'desc')
      .limit(100)
      .get();

    return res.json({
      success: true,
      result: {
        requests: snapshot.docs.map(document => ({
          uid: document.id,
          ...document.data()
        }))
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      'SOCIAL_REQUESTS_GET_ERROR',
      'No se pudieron consultar las solicitudes.'
    );
  }
});

// Aceptar o rechazar una solicitud recibida.
async function resolveFollowRequest(req, res, shouldAccept) {
  try {
    const db = getDatabase();
    const requesterUid = await findUserId(
      db,
      req.params.liraId
    );

    if (!requesterUid) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró la cuenta solicitante.'
      });
    }

    if (requesterUid === req.user.uid) {
      return res.status(400).json({
        success: false,
        error: 'Esta solicitud no es válida.'
      });
    }

    const targetRef = db.collection('users')
      .doc(req.user.uid);

    const requesterRef = db.collection('users')
      .doc(requesterUid);

    const requestRef = targetRef
      .collection('followRequests')
      .doc(requesterUid);

    const followingRef = requesterRef
      .collection('following')
      .doc(req.user.uid);

    const followerRef = targetRef
      .collection('followers')
      .doc(requesterUid);

    const result = await db.runTransaction(async transaction => {
      const [
        requestSnapshot,
        targetSnapshot,
        requesterSnapshot,
        followingSnapshot,
        followerSnapshot
      ] = await Promise.all([
        transaction.get(requestRef),
        transaction.get(targetRef),
        transaction.get(requesterRef),
        transaction.get(followingRef),
        transaction.get(followerRef)
      ]);

      if (!requestSnapshot.exists) {
        return { notFound: true };
      }

      if (!targetSnapshot.exists || !requesterSnapshot.exists) {
        return { notFound: true };
      }

      if (shouldAccept) {
        transaction.set(followingRef, {
          uid: req.user.uid,
          createdAt: FieldValue.serverTimestamp()
        }, { merge: true });

        transaction.set(followerRef, {
          uid: requesterUid,
          createdAt: FieldValue.serverTimestamp()
        }, { merge: true });
      }

      transaction.delete(requestRef);

      return {
        accepted: shouldAccept,
        following: shouldAccept
      };
    });

    if (result.notFound) {
      return res.status(404).json({
        success: false,
        error: 'La solicitud ya no existe.'
      });
    }

    const stats = await getStats(
      db,
      req.user.uid,
      req.user.uid
    );

    return res.json({
      success: true,
      result: {
        ...result,
        ...stats
      }
    });
  } catch (error) {
    return sendServerError(
      res,
      error,
      shouldAccept
        ? 'SOCIAL_REQUEST_ACCEPT_ERROR'
        : 'SOCIAL_REQUEST_REJECT_ERROR',
      shouldAccept
        ? 'No se pudo aceptar la solicitud.'
        : 'No se pudo rechazar la solicitud.'
    );
  }
}

router.post(
  '/social/follow-requests/:liraId/accept',
  (req, res) => resolveFollowRequest(req, res, true)
);

router.post(
  '/social/follow-requests/:liraId/reject',
  (req, res) => resolveFollowRequest(req, res, false)
);

module.exports = router;

