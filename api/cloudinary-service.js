'use strict';

const crypto = require('crypto');

function getCloudinaryConfig() {
  const cloudName = process.env.CLOUDINARY_CLOUD_NAME;
  const apiKey = process.env.CLOUDINARY_API_KEY;
  const apiSecret = process.env.CLOUDINARY_API_SECRET;

  if (!cloudName || !apiKey || !apiSecret) {
    const error = new Error(
      'Cloudinary no está configurado correctamente.'
    );

    error.statusCode = 503;
    throw error;
  }

  return {
    cloudName,
    apiKey,
    apiSecret
  };
}

function createSignature(parameters, apiSecret) {
  const serialized = Object.keys(parameters)
    .sort()
    .map(key => `${key}=${parameters[key]}`)
    .join('&');

  return crypto
    .createHash('sha1')
    .update(serialized + apiSecret)
    .digest('hex');
}

async function uploadProfileImage({
  buffer,
  contentType,
  uid
}) {
  if (!Buffer.isBuffer(buffer) || buffer.length === 0) {
    throw new Error('La imagen está vacía o no es válida.');
  }

  if (buffer.length > 5 * 1024 * 1024) {
    const error = new Error(
      'La imagen no puede superar los 5 MB.'
    );

    error.statusCode = 413;
    throw error;
  }

  const allowedTypes = [
    'image/jpeg',
    'image/png',
    'image/webp'
  ];

  if (!allowedTypes.includes(contentType)) {
    const error = new Error(
      'Formato de imagen no permitido.'
    );

    error.statusCode = 415;
    throw error;
  }

  if (
    typeof uid !== 'string' ||
    !/^[a-zA-Z0-9_-]{1,128}$/.test(uid)
  ) {
    throw new Error('La cuenta no es válida.');
  }

  const {
    cloudName,
    apiKey,
    apiSecret
  } = getCloudinaryConfig();

  const timestamp = Math.floor(Date.now() / 1000);

  const parameters = {
    folder: 'lira/profiles',
    overwrite: 'true',
    public_id: `profile_${uid}`,
    timestamp: String(timestamp)
  };

  const signature = createSignature(
    parameters,
    apiSecret
  );

  const formData = new FormData();

  formData.append(
    'file',
    new Blob([buffer], { type: contentType }),
    'profile-image'
  );

  formData.append('api_key', apiKey);
  formData.append('timestamp', String(timestamp));
  formData.append('folder', parameters.folder);
  formData.append('public_id', parameters.public_id);
  formData.append('overwrite', parameters.overwrite);
  formData.append('signature', signature);

  const response = await fetch(
    `https://api.cloudinary.com/v1_1/${cloudName}/image/upload`,
    {
      method: 'POST',
      body: formData
    }
  );

  let result;

  try {
    result = await response.json();
  } catch {
    throw new Error(
      'Cloudinary devolvió una respuesta no válida.'
    );
  }

  if (!response.ok || !result.secure_url) {
    console.error('[CLOUDINARY_UPLOAD_ERROR]', {
      status: response.status,
      message: result.error?.message || 'Upload failed'
    });

    throw new Error(
      'No se pudo subir la imagen de perfil.'
    );
  }

  return {
    photoUrl: result.secure_url,
    publicId: result.public_id
  };
}

module.exports = {
  uploadProfileImage
};
