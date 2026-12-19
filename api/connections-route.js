'use strict';

const express = require('express');
const { getFirestore } = require('firebase-admin/firestore');
const {
  getFirebaseApp,
  requireAuth
} = require('./auth');

const router = express.Router();

router.use(requireAuth);

const MAX_CONNECTIONS = 200;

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

function sendError(res, error) {
  console.error('[SOCIAL_CONNECTIONS_ERROR]', {
    code: error.code || 'SOCIAL_CONNECTIONS_ERROR',
    message: error.message
  });

  return res.status(500).json({
    success: false,
    error: 'No se pudieron consultar tus conexiones.'
  });
}

router.get('/social/connections/:type', async (req, res) => {
  const type = String(req.params.type || '').toLowerCase();

  if (!['friends', 'followers', 'following'].includes(type)) {
    return res.status(400).json({
      success: false,
      error: 'El tipo de conexión solicitado no es válido.'
    });
  }

  try {
    const db = getDatabase();

    const userRef = db
      .collection('users')
      .doc(req.user.uid);

    const userSnapshot = await userRef.get();

    if (!userSnapshot.exists) {
      return res.status(404).json({
        success: false,
        error: 'No se encontró tu perfil.'
      });
    }

    const followersRef = userRef.collection('followers');
    const followingRef = userRef.collection('following');

    let relations = [];

    if (type === 'followers') {
      const snapshot = await followersRef
        .orderBy('createdAt', 'desc')
        .limit(MAX_CONNECTIONS)
        .get();

      relations = snapshot.docs.map(document => ({
        uid: document.id,
        isFollower: true,
        isFollowing: false
      }));
    }

    if (type === 'following') {
      const snapshot = await followingRef
        .orderBy('createdAt', 'desc')
        .limit(MAX_CONNECTIONS)
        .get();

      relations = snapshot.docs.map(document => ({
        uid: document.id,
        isFollower: false,
        isFollowing: true
      }));
    }

    if (type === 'friends') {
      const [followingSnapshot, followersSnapshot] =
        await Promise.all([
          followingRef
            .orderBy('createdAt', 'desc')
            .limit(MAX_CONNECTIONS)
            .get(),

          followersRef
            .limit(MAX_CONNECTIONS)
            .get()
        ]);

      const followerIds = new Set(
        followersSnapshot.docs.map(document => document.id)
      );

      relations = followingSnapshot.docs
        .filter(document => followerIds.has(document.id))
        .map(document => ({
          uid: document.id,
          isFollower: true,
          isFollowing: true
        }));
    }

    const profiles = await Promise.all(
      relations.map(async relation => {
        const profileSnapshot = await db
          .collection('users')
          .doc(relation.uid)
          .get();

        if (!profileSnapshot.exists) {
          return null;
        }

        const profile = profileSnapshot.data() || {};

        const normalizedId = normalizeLiraId(
          profile.liraId ||
          profile.normalizedLiraId ||
          ''
        );

        if (!normalizedId) {
          return null;
        }

        return {
          uid: relation.uid,
          liraId: `@${normalizedId}`,
          displayName:
            typeof profile.displayName === 'string'
              ? profile.displayName
              : '',
          photoUrl:
            typeof profile.photoUrl === 'string'
              ? profile.photoUrl
              : null,
          isFollower: relation.isFollower,
          isFollowing: relation.isFollowing
        };
      })
    );

    return res.json({
      success: true,
      result: {
        type,
        connections: profiles.filter(Boolean),
        limited: relations.length === MAX_CONNECTIONS
      }
    });

  } catch (error) {
    return sendError(res, error);
  }
});

module.exports = router;
