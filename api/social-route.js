'use strict';

const express = require('express');
const { getFirestore, FieldValue } = require('firebase-admin/firestore');
const { getFirebaseApp, requireAuth } = require('./auth');

const router = express.Router();
router.use(requireAuth);

function getDatabase() {
  return getFirestore(getFirebaseApp());
}

function normalizeLiraId(value) {
  if (typeof value !== 'string') return null;
  const normalized = value.trim().replace(/^@/, '').toLowerCase();
  return /^[a-z0-9_]{3,20}$/.test(normalized)
    ? normalized
    : null;
}

async function findUserId(db, value) {
  const normalized = normalizeLiraId(value);
  if (!normalized) return null;

  const snapshot = await db.collection('liraIds').doc(normalized).get();
  if (!snapshot.exists) return null;

  const data = snapshot.data() || {};
  return typeof data.uid === 'string' && data.uid
    ? data.uid
    : null;
}

async function getCount(collection) {
  const snapshot = await collection.count().get();
  return snapshot.data().count;
}

async function getStats(db, targetUid, currentUid) {
  const target = db.collection('users').doc(targetUid);
  const [posts, followers, following, relation] = await Promise.all([
    getCount(target.collection('posts')),
    getCount(target.collection('followers')),
    getCount(target.collection('following')),
    currentUid === targetUid
      ? Promise.resolve(null)
      : target.collection('followers').doc(currentUid).get()
  ]);

  return {
    posts,
    followers,
    following,
    isFollowing: relation ? relation.exists : false
  };
}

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

    const stats = await getStats(db, targetUid, req.user.uid);
    return res.json({ success: true, result: stats });
  } catch (error) {
    console.error('[SOCIAL_PROFILE_STATS_ERROR]', {
      code: error.code || 'SOCIAL_PROFILE_STATS_ERROR',
      message: error.message
    });
    return res.status(500).json({
      success: false,
      error: 'No se pudieron consultar las estadísticas del perfil.'
    });
  }
});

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
    const followingRef = currentRef.collection('following').doc(targetUid);
    const followerRef = targetRef.collection('followers').doc(req.user.uid);

    await db.runTransaction(async transaction => {
      const [followingSnapshot, followerSnapshot] = await Promise.all([
        transaction.get(followingRef),
        transaction.get(followerRef)
      ]);

      if (!followingSnapshot.exists || !followerSnapshot.exists) {
        const relationship = {
          uid: req.user.uid,
          createdAt: FieldValue.serverTimestamp()
        };
        transaction.set(followingRef, {
          uid: targetUid,
          createdAt: FieldValue.serverTimestamp()
        }, { merge: true });
        transaction.set(followerRef, relationship, { merge: true });
      }
    });

    const stats = await getStats(db, targetUid, req.user.uid);
    return res.json({
      success: true,
      result: { following: true, ...stats }
    });
  } catch (error) {
    console.error('[SOCIAL_FOLLOW_ERROR]', {
      code: error.code || 'SOCIAL_FOLLOW_ERROR',
      message: error.message
    });
    return res.status(500).json({
      success: false,
      error: 'No se pudo seguir esta cuenta.'
    });
  }
});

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
    const followingRef = currentRef.collection('following').doc(targetUid);
    const followerRef = targetRef.collection('followers').doc(req.user.uid);

    await db.runTransaction(async transaction => {
      transaction.delete(followingRef);
      transaction.delete(followerRef);
    });

    const stats = await getStats(db, targetUid, req.user.uid);
    return res.json({
      success: true,
      result: { following: false, ...stats }
    });
  } catch (error) {
    console.error('[SOCIAL_UNFOLLOW_ERROR]', {
      code: error.code || 'SOCIAL_UNFOLLOW_ERROR',
      message: error.message
    });
    return res.status(500).json({
      success: false,
      error: 'No se pudo dejar de seguir esta cuenta.'
    });
  }
});

module.exports = router;
