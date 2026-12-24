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

let checkingAccess = false;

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
      throw new Error("Tu cuenta no tiene permisos de administrador.");
    }

    throw new Error("No se pudo verificar el acceso administrativo.");
  }

  return true;
}

loginButton.addEventListener("click", async () => {
  const email = $("voiceEmail")?.value.trim();
  const password = $("voicePassword")?.value;

  if (!email || !password) {
    accessMessage.textContent = "Introduce tu correo y contraseña.";
    return;
  }

  loginButton.disabled = true;
  accessMessage.textContent = "Verificando credenciales...";

  try {
    await signInWithEmailAndPassword(auth, email, password);
  } catch (error) {
    const messages = {
      "auth/invalid-credential": "Correo o contraseña incorrectos.",
      "auth/invalid-email": "El correo no es válido.",
      "auth/too-many-requests": "Demasiados intentos. Espera un momento.",
      "auth/network-request-failed": "Comprueba tu conexión."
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
    accessMessage.textContent = "No se pudo cerrar la sesión.";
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

voicePackage.addEventListener("change", async () => {
  const file = voicePackage.files?.[0];

  if (!file) return;

  importMessage.textContent = "Comprobando archivo...";

  try {
    if (!file.name.toLowerCase().endsWith(".zip")) {
      throw new Error("Selecciona un archivo ZIP.");
    }

    if (file.size < 4 || file.size > 500 * 1024 * 1024) {
      throw new Error("El tamaño del paquete no es válido.");
    }

    const buffer = await file.slice(0, 4).arrayBuffer();
    const bytes = new Uint8Array(buffer);

    const validZip =
      bytes[0] === 0x50 &&
      bytes[1] === 0x4b &&
      bytes[2] === 0x03 &&
      bytes[3] === 0x04;

    if (!validZip) {
      throw new Error("El archivo no contiene una cabecera ZIP válida.");
    }

    importMessage.textContent =
      "ZIP reconocido. La importación segura está pendiente de conectar.";

  } catch (error) {
    importMessage.textContent = error.message;
  } finally {
    voicePackage.value = "";
  }
});

createLoginFields();
