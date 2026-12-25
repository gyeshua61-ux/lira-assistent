import { initializeApp } from "https://www.gstatic.com/firebasejs/11.6.0/firebase-app.js";

import {
  getAuth,
  signInWithEmailAndPassword,
  onAuthStateChanged,
  signOut
} from "https://www.gstatic.com/firebasejs/11.6.0/firebase-auth.js";

const firebaseConfig = {
  apiKey: "AIzaSyBEteY7AzOjhptRukjAgXPe78KAxqSU-_4",
  authDomain: "lira-e44ae.firebaseapp.com",
  projectId: "lira-e44ae",
  storageBucket: "lira-e44ae.firebasestorage.app",
  messagingSenderId: "987404066354",
  appId: "1:987404066354:web:61c59dfa31f200ea01e62b",
  measurementId: "G-W0XPP6MEPW"
};

const app = initializeApp(firebaseConfig);
const auth = getAuth(app);

const $ = id => document.getElementById(id);

const accessScreen = $("accessScreen");
const studio = $("studio");
const loginButton = $("loginButton");
const logoutButton = $("logoutButton");
const accessMessage = $("accessMessage");

const voiceName = $("voiceName");
const voiceLanguage = $("voiceLanguage");
const voiceWav = $("voiceWav");
const voiceFileInfo = $("voiceFileInfo");
const prepareVoiceButton = $("prepareVoiceButton");
const voiceProcessingStatus = $("voiceProcessingStatus");

const voicePackage = $("voicePackage");
const importButton = $("importButton");
const importMessage = $("importMessage");

const voiceLibrary = $("voiceLibrary");
const voiceCount = $("voiceCount");

const MODEL_URL =
  "https://huggingface.co/moonbox-dev/OpenVoiceV2-ONNX/resolve/main/int8/ref_encoder.onnx";

const MODEL_PATH = "/vendor/onnxruntime-web/";

const MAX_AUDIO_SECONDS = 60;
const TARGET_SAMPLE_RATE = 22050;
const FFT_SIZE = 1024;
const HOP_SIZE = 256;
const REFLECT_PADDING = 384;
const EMBEDDING_SIZE = 256;

let checkingAccess = false;
let loadingLibrary = false;
let ortModule = null;
let encoderSession = null;
let encoderPromise = null;

function createLoginFields() {
  const card = document.querySelector(".access-card");

  if (!card || $("voiceEmail")) return;

  const email = document.createElement("input");
  email.id = "voiceEmail";
  email.type = "email";
  email.placeholder = "Correo electrónico";
  email.autocomplete = "username";
  email.required = true;

  const password = document.createElement("input");
  password.id = "voicePassword";
  password.type = "password";
  password.placeholder = "Contraseña";
  password.autocomplete = "current-password";
  password.required = true;

  const styles = `
    display:block;
    width:100%;
    min-height:48px;
    margin:12px 0;
    padding:0 14px;
    color:#f2f3f4;
    background:#22252a;
    border:1px solid #30343a;
    border-radius:12px;
    font-size:15px;
  `;

  email.style.cssText = styles;
  password.style.cssText = styles;

  card.insertBefore(email, loginButton);
  card.insertBefore(password, loginButton);
}

function showAccess(message) {
  accessScreen.classList.remove("hidden");
  studio.classList.add("hidden");

  if (message) accessMessage.textContent = message;
}

function showStudio() {
  accessScreen.classList.add("hidden");
  studio.classList.remove("hidden");
}

async function getAuthorizationHeaders() {
  const user = auth.currentUser;

  if (!user) {
    throw new Error(
      "La sesión ha caducado. Inicia sesión nuevamente."
    );
  }

  const token = await user.getIdToken();

  return {
    Authorization: `Bearer ${token}`
  };
}

async function apiRequest(path, options = {}) {
  const headers = await getAuthorizationHeaders();

  const response = await fetch(path, {
    ...options,
    headers: {
      ...headers,
      ...(options.headers || {})
    },
    cache: "no-store"
  });

  if (response.status === 401 || response.status === 403) {
    throw new Error(
      "La sesión no tiene autorización para esta operación."
    );
  }

  if (!response.ok) {
    let message = "No se pudo completar la operación.";

    try {
      const result = await response.json();
      if (result.error) message = result.error;
    } catch {
      // La respuesta no contiene JSON.
    }

    throw new Error(message);
  }

  return response;
}

async function verifyAdministrator(user) {
  const token = await user.getIdToken(true);

  const response = await fetch("/api/admin/alerts", {
    method: "GET",
    headers: {
      Authorization: `Bearer ${token}`
    },
    cache: "no-store"
  });

  if (!response.ok) {
    if (response.status === 401 || response.status === 403) {
      throw new Error(
        "Tu cuenta no tiene permisos de administrador."
      );
    }

    throw new Error(
      "No se pudo verificar el acceso administrativo."
    );
  }

  return true;
}

function createLibraryButton(label, className, action) {
  const button = document.createElement("button");

  button.type = "button";
  button.className = className;
  button.textContent = label;
  button.addEventListener("click", action);

  return button;
}

function createLibraryHeader() {
  const header = document.createElement("div");

  header.style.cssText = `
    display:flex;
    justify-content:space-between;
    align-items:center;
    gap:12px;
    flex-wrap:wrap;
    margin-bottom:16px;
  `;

  const description = document.createElement("p");
  description.textContent =
    "Perfiles guardados de forma privada.";

  description.style.cssText = `
    margin:0;
    color:#9299a2;
    font-size:13px;
  `;

  const refreshButton = createLibraryButton(
    "Actualizar",
    "secondary",
    () => loadVoiceLibrary()
  );

  header.append(description, refreshButton);

  return header;
}

function renderEmptyLibrary(message) {
  voiceLibrary.replaceChildren();

  const empty = document.createElement("div");
  empty.className = "empty";

  const icon = document.createElement("span");
  icon.textContent = "♫";

  const title = document.createElement("strong");
  title.textContent = "Biblioteca de voces";

  const description = document.createElement("p");
  description.textContent = message;

  empty.append(icon, title, description);
  voiceLibrary.append(empty);

  voiceCount.textContent = "0";
}

function renderVoice(voice) {
  const card = document.createElement("article");

  card.style.cssText = `
    padding:17px;
    margin:12px 0;
    background:#22252a;
    border:1px solid #30343a;
    border-radius:14px;
  `;

  const title = document.createElement("strong");
  title.textContent = voice.name || "Voz sin nombre";

  title.style.cssText = `
    display:block;
    font-size:16px;
    overflow-wrap:anywhere;
  `;

  const details = document.createElement("p");
  details.textContent =
    `Idioma: ${(voice.language || "es").toUpperCase()} · ` +
    "Motor: OpenVoice V2";

  details.style.cssText = `
    margin:8px 0;
    color:#9299a2;
    font-size:12px;
  `;

  const date = document.createElement("p");
  date.textContent = voice.createdAt
    ? `Creada: ${new Date(voice.createdAt).toLocaleString()}`
    : "Fecha no disponible";

  date.style.cssText = `
    margin:7px 0 13px;
    color:#9299a2;
    font-size:11px;
  `;

  const actions = document.createElement("div");
  actions.style.cssText = `
    display:flex;
    flex-wrap:wrap;
    gap:9px;
  `;

  const exportButton = createLibraryButton(
    "Descargar ZIP",
    "primary",
    () => exportVoice(voice.id, exportButton)
  );

  const deleteButton = createLibraryButton(
    "Eliminar",
    "secondary",
    () => deleteVoice(voice, deleteButton)
  );

  actions.append(exportButton, deleteButton);
  card.append(title, details, date, actions);

  return card;
}

async function loadVoiceLibrary() {
  if (loadingLibrary) return;

  loadingLibrary = true;
  renderEmptyLibrary("Cargando biblioteca privada...");

  try {
    const response = await apiRequest(
      "/api/lira-voice/library"
    );

    const result = await response.json();

    if (!result.success || !Array.isArray(result.voices)) {
      throw new Error(
        "La respuesta de la biblioteca no es válida."
      );
    }

    voiceLibrary.replaceChildren();
    voiceLibrary.append(createLibraryHeader());

    voiceCount.textContent = String(result.voices.length);

    if (result.voices.length === 0) {
      const empty = document.createElement("div");
      empty.className = "empty";

      const icon = document.createElement("span");
      icon.textContent = "♫";

      const title = document.createElement("strong");
      title.textContent = "Todavía no hay voces";

      const description = document.createElement("p");
      description.textContent =
        "Las voces creadas aparecerán aquí.";

      empty.append(icon, title, description);
      voiceLibrary.append(empty);
      return;
    }

    for (const voice of result.voices) {
      voiceLibrary.append(renderVoice(voice));
    }
  } catch (error) {
    renderEmptyLibrary(error.message);
  } finally {
    loadingLibrary = false;
  }
}

async function exportVoice(id, button) {
  const originalText = button.textContent;

  button.disabled = true;
  button.textContent = "Preparando ZIP...";

  try {
    const response = await apiRequest(
      `/api/lira-voice/library/${encodeURIComponent(id)}/export`
    );

    const blob = await response.blob();

    if (!blob.size) {
      throw new Error("El paquete descargado está vacío.");
    }

    const objectUrl = URL.createObjectURL(blob);
    const link = document.createElement("a");

    link.href = objectUrl;
    link.download = `lira-voice-${id}.zip`;

    document.body.append(link);
    link.click();
    link.remove();

    setTimeout(() => URL.revokeObjectURL(objectUrl), 30000);

    button.textContent = "ZIP descargado";
  } catch (error) {
    button.textContent = "Error al exportar";
    alert(error.message);
  } finally {
    button.disabled = false;

    setTimeout(() => {
      button.textContent = originalText;
    }, 2500);
  }
}

async function deleteVoice(voice, button) {
  const confirmed = window.confirm(
    `¿Eliminar la voz "${voice.name}" de la biblioteca privada?`
  );

  if (!confirmed) return;

  button.disabled = true;
  button.textContent = "Eliminando...";

  try {
    await apiRequest(
      `/api/lira-voice/library/${encodeURIComponent(voice.id)}`,
      {
        method: "DELETE"
      }
    );

    await loadVoiceLibrary();
  } catch (error) {
    button.disabled = false;
    button.textContent = "Error";
    alert(error.message);
  }
}

function resampleAudio(input, inputRate, outputRate) {
  if (!(input instanceof Float32Array) || !input.length) {
    throw new Error("No hay muestras válidas para remuestrear.");
  }

  if (inputRate === outputRate) {
    return new Float32Array(input);
  }

  if (!(inputRate > 0) || !(outputRate > 0)) {
    throw new Error("La frecuencia de muestreo del WAV no es válida.");
  }

  // Remuestreo sinc con ventana Blackman y corte antialias.
  const ratio = outputRate / inputRate;
  const outputLength = Math.max(1, Math.round(input.length * ratio));
  const output = new Float32Array(outputLength);
  const cutoff = Math.min(1, ratio) * 0.94;
  const radius = 48;

  for (let outIndex = 0; outIndex < outputLength; outIndex++) {
    const sourcePosition = outIndex / ratio;
    const center = Math.floor(sourcePosition);
    let weighted = 0;
    let weightSum = 0;

    for (let tap = -radius + 1; tap <= radius; tap++) {
      const sourceIndex = center + tap;

      if (sourceIndex < 0 || sourceIndex >= input.length) {
        continue;
      }

      const distance = sourcePosition - sourceIndex;
      const normalized = distance / radius;

      if (Math.abs(normalized) >= 1) continue;

      const x = Math.PI * distance * cutoff;
      const sinc = Math.abs(x) < 1e-8
        ? 1
        : Math.sin(x) / x;

      const window = 0.42 +
        0.5 * Math.cos(Math.PI * normalized) +
        0.08 * Math.cos(2 * Math.PI * normalized);

      const weight = cutoff * sinc * window;

      weighted += input[sourceIndex] * weight;
      weightSum += weight;
    }

    output[outIndex] = weightSum
      ? weighted / weightSum
      : 0;
  }

  return output;
}

function readWavSamples(buffer) {
  const view = new DataView(buffer);

  if (
    view.byteLength < 44 ||
    view.getUint32(0, false) !== 0x52494646 ||
    view.getUint32(8, false) !== 0x57415645
  ) {
    throw new Error(
      "El archivo no contiene una estructura WAV RIFF válida."
    );
  }

  let offset = 12;
  let format = null;
  let dataOffset = -1;
  let dataSize = 0;

  while (offset + 8 <= view.byteLength) {
    const chunkId = view.getUint32(offset, false);
    const chunkSize = view.getUint32(offset + 4, true);
    const start = offset + 8;

    if (start + chunkSize > view.byteLength) {
      throw new Error("El WAV contiene un bloque truncado.");
    }

    if (chunkId === 0x666d7420) {
      if (chunkSize < 16) {
        throw new Error("El encabezado WAV está incompleto.");
      }

      let audioFormat = view.getUint16(start, true);
      const channels = view.getUint16(start + 2, true);
      const sampleRate = view.getUint32(start + 4, true);
      const blockAlign = view.getUint16(start + 12, true);
      const bitsPerSample = view.getUint16(start + 14, true);

      if (audioFormat === 0xfffe && chunkSize >= 40) {
        audioFormat = view.getUint16(start + 24, true);
      }

      format = {
        audioFormat,
        channels,
        sampleRate,
        blockAlign,
        bitsPerSample
      };
    } else if (chunkId === 0x64617461) {
      dataOffset = start;
      dataSize = chunkSize;
    }

    offset = start + chunkSize + (chunkSize & 1);
  }

  if (!format || dataOffset < 0) {
    throw new Error("El WAV no contiene formato o datos de audio.");
  }

  const {
    audioFormat,
    channels,
    sampleRate,
    blockAlign,
    bitsPerSample
  } = format;

  if (!channels || channels > 8 || !sampleRate || !blockAlign) {
    throw new Error("El WAV declara canales o frecuencia no válidos.");
  }

  if (![1, 3].includes(audioFormat)) {
    throw new Error("Formato WAV no compatible: usa PCM o IEEE Float.");
  }

  if (
    audioFormat === 1 &&
    ![8, 16, 24, 32].includes(bitsPerSample)
  ) {
    throw new Error("Profundidad PCM no compatible.");
  }

  if (
    audioFormat === 3 &&
    ![32, 64].includes(bitsPerSample)
  ) {
    throw new Error("Formato IEEE Float no compatible.");
  }

  const bytesPerSample = bitsPerSample / 8;

  if (blockAlign < channels * bytesPerSample) {
    throw new Error("La alineación de muestras del WAV es incorrecta.");
  }

  const frames = Math.floor(dataSize / blockAlign);

  if (!frames) {
    throw new Error("El WAV no contiene muestras.");
  }

  const mono = new Float32Array(frames);

  for (let frame = 0; frame < frames; frame++) {
    let mixed = 0;

    for (let channel = 0; channel < channels; channel++) {
      const position =
        dataOffset + frame * blockAlign + channel * bytesPerSample;

      let sample;

      if (audioFormat === 3 && bitsPerSample === 32) {
        sample = view.getFloat32(position, true);
      } else if (audioFormat === 3 && bitsPerSample === 64) {
        sample = view.getFloat64(position, true);
      } else if (bitsPerSample === 8) {
        sample = (view.getUint8(position) - 128) / 128;
      } else if (bitsPerSample === 16) {
        sample = view.getInt16(position, true) / 32768;
      } else if (bitsPerSample === 24) {
        let value = view.getUint8(position) |
          (view.getUint8(position + 1) << 8) |
          (view.getUint8(position + 2) << 16);

        if (value & 0x800000) value |= 0xff000000;

        sample = value / 8388608;
      } else {
        sample = view.getInt32(position, true) / 2147483648;
      }

      if (!Number.isFinite(sample)) {
        throw new Error("El WAV contiene muestras no numéricas.");
      }

      mixed += Math.max(-1, Math.min(1, sample)) / channels;
    }

    mono[frame] = mixed;
  }

  return {
    samples: mono,
    sampleRate,
    duration: frames / sampleRate
  };
}
function fftReal(input) {
  const n = input.length;
  const real = new Float64Array(input);
  const imaginary = new Float64Array(n);

  let j = 0;

  for (let i = 1; i < n; i++) {
    let bit = n >> 1;

    while (j & bit) {
      j ^= bit;
      bit >>= 1;
    }

    j ^= bit;

    if (i < j) {
      [real[i], real[j]] = [real[j], real[i]];
    }
  }

  for (let size = 2; size <= n; size <<= 1) {
    const half = size >> 1;
    const angle = -2 * Math.PI / size;

    const stepReal = Math.cos(angle);
    const stepImaginary = Math.sin(angle);

    for (let start = 0; start < n; start += size) {
      let wr = 1;
      let wi = 0;

      for (let k = 0; k < half; k++) {
        const even = start + k;
        const odd = even + half;

        const tr =
          wr * real[odd] - wi * imaginary[odd];

        const ti =
          wr * imaginary[odd] + wi * real[odd];

        real[odd] = real[even] - tr;
        imaginary[odd] = imaginary[even] - ti;

        real[even] += tr;
        imaginary[even] += ti;

        const nextWr = wr * stepReal - wi * stepImaginary;
        wi = wr * stepImaginary + wi * stepReal;
        wr = nextWr;
      }
    }
  }

  return { real, imaginary };
}

function reflectIndex(index, length) {
  if (length < 2) return 0;

  while (index < 0 || index >= length) {
    if (index < 0) index = -index;

    if (index >= length) {
      index = 2 * length - 2 - index;
    }
  }

  return index;
}

function createSpectrogram(audio) {
  if (!(audio instanceof Float32Array) || audio.length < FFT_SIZE) {
    throw new Error(
      "La grabación es demasiado corta para crear el perfil."
    );
  }

  if (audio.length <= REFLECT_PADDING) {
    throw new Error(
      "La grabación no tiene suficientes muestras."
    );
  }

  const paddedLength =
    audio.length + REFLECT_PADDING * 2;

  const padded = new Float32Array(paddedLength);

  for (let i = 0; i < paddedLength; i++) {
    const sourceIndex = reflectIndex(
      i - REFLECT_PADDING,
      audio.length
    );

    padded[i] = audio[sourceIndex];
  }

  const frameCount =
    1 + Math.floor(
      (paddedLength - FFT_SIZE) / HOP_SIZE
    );

  const bins = FFT_SIZE / 2 + 1;

  // Disposición continua [T, 513].
  // ONNX recibe esta matriz con dimensiones [1, T, 513].
  const output = new Float32Array(
    frameCount * bins
  );

  // Ventana Hann periódica, igual que torch.hann_window.
  const window = new Float32Array(FFT_SIZE);

  for (let i = 0; i < FFT_SIZE; i++) {
    window[i] =
      0.5 - 0.5 * Math.cos(
        (2 * Math.PI * i) / FFT_SIZE
      );
  }

  const frame = new Float32Array(FFT_SIZE);

  for (let t = 0; t < frameCount; t++) {
    const offset = t * HOP_SIZE;

    for (let i = 0; i < FFT_SIZE; i++) {
      frame[i] =
        padded[offset + i] * window[i];
    }

    const spectrum = fftReal(frame);

    for (let k = 0; k < bins; k++) {
      const real = spectrum.real[k];
      const imaginary = spectrum.imaginary[k];

      output[t * bins + k] =
        Math.sqrt(
          real * real +
          imaginary * imaginary +
          1e-6
        );
    }
  }

  return {
    data: output,
    frames: frameCount,
    bins
  };
}

async function loadOnnxRuntime() {
  if (ortModule) return ortModule;

  const moduleUrl =
    `${MODEL_PATH}ort.wasm.min.mjs`;

  try {
    ortModule = await import(moduleUrl);
  } catch {
    throw new Error(
      "No se pudo cargar ONNX Runtime Web. " +
      "Comprueba la ruta del motor en Railway."
    );
  }

  ortModule.env.wasm.wasmPaths = MODEL_PATH;
  ortModule.env.wasm.numThreads = 1;
  ortModule.env.wasm.proxy = false;

  return ortModule;
}

async function loadEncoder() {
  if (encoderSession) return encoderSession;
  if (encoderPromise) return encoderPromise;

  encoderPromise = (async () => {
    const ort = await loadOnnxRuntime();

    voiceProcessingStatus.textContent =
      "Descargando el modelo de extracción vocal...";

    const response = await fetch(MODEL_URL, {
      cache: "force-cache"
    });

    if (!response.ok) {
      throw new Error(
        "No se pudo descargar el modelo de OpenVoice V2."
      );
    }

    const modelBuffer = await response.arrayBuffer();

    if (!modelBuffer.byteLength) {
      throw new Error(
        "El modelo descargado está vacío."
      );
    }

    const session = await ort.InferenceSession.create(
      modelBuffer,
      {
        executionProviders: ["wasm"],
        graphOptimizationLevel: "all"
      }
    );

    if (
      !session.inputNames?.length ||
      !session.outputNames?.length
    ) {
      throw new Error(
        "El encoder no contiene entradas o salidas válidas."
      );
    }

    return session;
  })();

  try {
    encoderSession = await encoderPromise;
    return encoderSession;
  } catch (error) {
    encoderPromise = null;
    encoderSession = null;
    throw error;
  }
}

async function readWavFile(file) {
  if (!file) {
    throw new Error("Selecciona una grabación WAV.");
  }

  if (!/\.wav$/i.test(file.name)) {
    throw new Error("El archivo debe tener extensión WAV.");
  }

  if (file.size > 25 * 1024 * 1024) {
    throw new Error(
      "El archivo supera el límite permitido de 25 MB."
    );
  }

  const buffer = await file.arrayBuffer();
  const decoded = readWavSamples(buffer);

  if (decoded.duration > MAX_AUDIO_SECONDS) {
    throw new Error(
      "La grabación no puede superar los 60 segundos."
    );
  }

  if (decoded.duration < 3) {
    throw new Error(
      "La grabación debe durar al menos 3 segundos."
    );
  }

  const samples = resampleAudio(
    decoded.samples,
    decoded.sampleRate,
    TARGET_SAMPLE_RATE
  );

  if (!samples.length) {
    throw new Error(
      "No se pudieron obtener muestras de audio."
    );
  }

  return {
    samples,
    duration: decoded.duration,
    sampleRate: TARGET_SAMPLE_RATE
  };
}

function validateEmbedding(values) {
  if (
    !values ||
    values.length !== EMBEDDING_SIZE
  ) {
    throw new Error(
      "El modelo no devolvió un embedding de 256 valores."
    );
  }

  const output = new Float32Array(EMBEDDING_SIZE);

  let hasSignal = false;

  for (let i = 0; i < EMBEDDING_SIZE; i++) {
    const value = Number(values[i]);

    if (!Number.isFinite(value)) {
      throw new Error(
        "El modelo produjo valores vocales inválidos."
      );
    }

    output[i] = value;

    if (Math.abs(value) > 1e-8) {
      hasSignal = true;
    }
  }

  if (!hasSignal) {
    throw new Error(
      "El perfil vocal está vacío."
    );
  }

  // Conservar la salida original del encoder.
  return output;
}

function embeddingToBase64(embedding) {
  const bytes = new Uint8Array(
    embedding.buffer,
    embedding.byteOffset,
    embedding.byteLength
  );

  let binary = "";

  for (let i = 0; i < bytes.length; i += 0x8000) {
    binary += String.fromCharCode(
      ...bytes.subarray(i, i + 0x8000)
    );
  }

  return btoa(binary);
}

async function extractVoiceEmbedding(audio) {
  const session = await loadEncoder();
  const ort = await loadOnnxRuntime();

  voiceProcessingStatus.textContent =
    "Preparando el espectrograma de OpenVoice V2...";

  const spectrogram = createSpectrogram(audio);

  if (
    spectrogram.bins !== 513 ||
    spectrogram.frames < 1
  ) {
    throw new Error(
      "El espectrograma generado no tiene dimensiones válidas."
    );
  }

  const inputName = session.inputNames[0];

  if (!inputName) {
    throw new Error(
      "El modelo no contiene una entrada válida."
    );
  }

  // ref_encoder.onnx espera [1, T, 513].
  const inputTensor = new ort.Tensor(
    "float32",
    spectrogram.data,
    [
      1,
      spectrogram.frames,
      spectrogram.bins
    ]
  );

  voiceProcessingStatus.textContent =
    "Extrayendo las características de la voz...";

  const result = await session.run({
    [inputName]: inputTensor
  });

  const outputName = session.outputNames[0];
  const outputTensor = result[outputName];

  if (!outputTensor || !outputTensor.data) {
    throw new Error(
      "El encoder no produjo un perfil vocal."
    );
  }

  if (
    outputTensor.dims.length !== 2 ||
    outputTensor.dims[0] !== 1 ||
    outputTensor.dims[1] !== EMBEDDING_SIZE
  ) {
    throw new Error(
      "El encoder devolvió dimensiones inesperadas: " +
      JSON.stringify(outputTensor.dims)
    );
  }

  return validateEmbedding(outputTensor.data);
}

async function saveVoiceProfile(embedding) {
  const name = voiceName.value.trim();
  const language = voiceLanguage.value || "es";

  if (name.length < 2 || name.length > 60) {
    throw new Error(
      "El nombre debe tener entre 2 y 60 caracteres."
    );
  }

  voiceProcessingStatus.textContent =
    "Guardando el perfil en la biblioteca privada...";

  const response = await apiRequest(
    "/api/lira-voice/library",
    {
      method: "POST",
      headers: {
        "Content-Type": "application/json"
      },
      body: JSON.stringify({
        name,
        language,
        embeddingBase64: embeddingToBase64(embedding)
      })
    }
  );

  const result = await response.json();

  if (!result.success || !result.voice) {
    throw new Error(
      "El servidor no confirmó el guardado del perfil."
    );
  }

  return result.voice;
}

async function prepareVoiceProfile() {
  const file = voiceWav.files?.[0];

  if (!file) {
    voiceProcessingStatus.textContent =
      "Selecciona primero un archivo WAV.";
    return;
  }

  prepareVoiceButton.disabled = true;
  prepareVoiceButton.textContent = "Procesando...";

  try {
    voiceProcessingStatus.textContent =
      "Leyendo la grabación localmente...";

    const audio = await readWavFile(file);

    const embedding = await extractVoiceEmbedding(
      audio.samples
    );

    const voice = await saveVoiceProfile(embedding);

    voiceProcessingStatus.textContent =
      `Perfil "${voice.name}" guardado en la biblioteca.`;

    voiceWav.value = "";
    voiceFileInfo.textContent =
      "No has seleccionado ninguna grabación.";

    await loadVoiceLibrary();
  } catch (error) {
    voiceProcessingStatus.textContent =
      error.message ||
      "No se pudo preparar el perfil vocal.";
  } finally {
    prepareVoiceButton.disabled = false;
    prepareVoiceButton.textContent =
      "Preparar perfil vocal";
  }
}

function handleVoiceFileChange() {
  const file = voiceWav.files?.[0];

  if (!file) {
    voiceFileInfo.textContent =
      "No has seleccionado ninguna grabación.";

    prepareVoiceButton.disabled = true;
    return;
  }

  voiceFileInfo.textContent =
    `${file.name} · ${(file.size / 1024 / 1024).toFixed(2)} MB`;

  prepareVoiceButton.disabled = false;

  voiceProcessingStatus.textContent =
    "Archivo seleccionado. Listo para procesar.";
}

loginButton.addEventListener("click", async () => {
  const email = $("voiceEmail")?.value.trim();
  const password = $("voicePassword")?.value;

  if (!email || !password) {
    accessMessage.textContent =
      "Introduce tu correo y contraseña.";
    return;
  }

  loginButton.disabled = true;
  accessMessage.textContent =
    "Verificando credenciales...";

  try {
    await signInWithEmailAndPassword(
      auth,
      email,
      password
    );
  } catch (error) {
    const messages = {
      "auth/invalid-credential":
        "Correo o contraseña incorrectos.",
      "auth/invalid-email":
        "El correo no es válido.",
      "auth/too-many-requests":
        "Demasiados intentos. Espera un momento.",
      "auth/network-request-failed":
        "Comprueba tu conexión."
    };

    accessMessage.textContent =
      messages[error.code] ||
      "No se pudo iniciar sesión.";
  } finally {
    loginButton.disabled = false;
  }
});

logoutButton.addEventListener("click", async () => {
  try {
    await signOut(auth);
    showAccess("Sesión cerrada.");
  } catch {
    accessMessage.textContent =
      "No se pudo cerrar la sesión.";
  }
});

onAuthStateChanged(auth, async user => {
  if (checkingAccess) return;

  if (!user) {
    showAccess("Inicia sesión para continuar.");
    createLoginFields();
    return;
  }

  checkingAccess = true;

  showAccess(
    "Comprobando permisos de administrador..."
  );

  try {
    await verifyAdministrator(user);

    showStudio();
    await loadVoiceLibrary();
  } catch (error) {
    await signOut(auth);
    showAccess(error.message);
  } finally {
    checkingAccess = false;
  }
});

prepareVoiceButton.addEventListener(
  "click",
  prepareVoiceProfile
);

voiceWav.addEventListener(
  "change",
  handleVoiceFileChange
);

importButton.addEventListener("click", () => {
  voicePackage.click();
});

voicePackage.addEventListener("change", () => {
  const file = voicePackage.files?.[0];

  if (!file) return;

  importMessage.textContent =
    "El importador de paquetes ZIP todavía no está integrado.";

  voicePackage.value = "";
});

createLoginFields();
