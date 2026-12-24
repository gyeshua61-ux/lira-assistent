import {
  initializeApp
} from "https://www.gstatic.com/firebasejs/11.6.0/firebase-app.js";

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
const importButton = $("importButton");
const voicePackage = $("voicePackage");
const importMessage = $("importMessage");
const voiceLibrary = $("voiceLibrary");
const voiceCount = $("voiceCount");

let checkingAccess = false;
let loadingLibrary = false;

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

  if (message) {
    accessMessage.textContent = message;
  }
}

function showStudio() {
  accessScreen.classList.add("hidden");
  studio.classList.remove("hidden");
}

async function getAuthorizationHeaders() {
  const user = auth.currentUser;

  if (!user) {
    throw new Error("La sesión ha caducado. Inicia sesión nuevamente.");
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
  description.textContent = "Perfiles guardados de forma privada.";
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
      throw new Error("La respuesta de la biblioteca no es válida.");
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

loginButton.addEventListener("click", async () => {
  const email = $("voiceEmail")?.value.trim();
  const password = $("voicePassword")?.value;

  if (!email || !password) {
    accessMessage.textContent =
      "Introduce tu correo y contraseña.";
    return;
  }

  loginButton.disabled = true;
  accessMessage.textContent = "Verificando credenciales...";

  try {
    await signInWithEmailAndPassword(auth, email, password);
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
      messages[error.code] || "No se pudo iniciar sesión.";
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
  showAccess("Comprobando permisos de administrador...");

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

importButton.addEventListener("click", () => {
  voicePackage.click();
});

voicePackage.addEventListener("change", () => {
  const file = voicePackage.files?.[0];

  if (!file) return;

  importMessage.textContent =
    "El importador de paquetes está pendiente de integración.";

  voicePackage.value = "";
});

createLoginFields();
