'use strict';

const { recordSecurityEvent } = require('./audit-log');

function getAdminUid() {
  return String(process.env.LIRA_ADMIN_UID || '').trim();
}

async function requireAdmin(req, res, next) {
  const adminUid = getAdminUid();
  const user = req.user;

  // Sin administrador configurado, nadie obtiene acceso.
  if (!adminUid) {
    return res.status(503).json({
      error: 'El acceso de administración no está configurado.'
    });
  }

  // Comprobar que existe una sesión autenticada.
  if (!user || !user.uid) {
    return res.status(401).json({
      error: 'Autenticación requerida.'
    });
  }

  // Comprobar que la cuenta pertenece al administrador.
  if (user.uid !== adminUid) {
    try {
      await recordSecurityEvent({
        type: 'admin.access.denied',
        severity: 'high',
        userId: user.uid,
        details: {
          action: 'admin_access',
          reason: 'Cuenta sin permisos de administrador',
          route: req.path
        }
      });
    } catch (error) {
      console.error(
        'No se pudo registrar el intento de acceso administrativo.'
      );
    }

    return res.status(403).json({
      error: 'No tienes permisos de administrador.'
    });
  }

  // La cuenta está autorizada.
  return next();
}

module.exports = {
  requireAdmin
};
