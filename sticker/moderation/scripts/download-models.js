"use strict";

const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const { Readable, Transform } = require("node:stream");
const { pipeline } = require("node:stream/promises");

const MODEL_DIR = path.resolve(
  process.env.LIRA_STICKER_MODEL_DIR || "/data/sticker-models"
);

const MAX_FILE_SIZE = 100 * 1024 * 1024;
const USER_AGENT = "LIRA-Sticker-Model-Loader/1.1";

const FILES = [
  {
    name: "image-safety-classifier-s.onnx",
    repository: "OwenElliott/image-safety-classifier-s",
    revision: "eb8b0b203952b70db191e990217174af4af39767",
    file: "onnx/image-safety-classifier-s.onnx"
  },
  {
    name: "yamnet.onnx",
    repository: "audiomagic/yamnet-onnx",
    revision: "f25b741c2f0bdc6d7e6db24b5fddda23347dbafd",
    file: "yamnet.onnx"
  },
  {
    name: "yamnet_class_map.csv",
    repository: "audiomagic/yamnet-onnx",
    revision: "f25b741c2f0bdc6d7e6db24b5fddda23347dbafd",
    file: "yamnet_class_map.csv"
  }
];

const LICENSES = [
  {
    model: "image-safety-classifier-s",
    license: "MIT",
    url: "https://huggingface.co/OwenElliott/image-safety-classifier-s"
  },
  {
    model: "SwiftFormer backbone",
    license: "Apache-2.0",
    url: "https://huggingface.co/OwenElliott/image-safety-classifier-s"
  },
  {
    model: "YAMNet ONNX",
    license: "Apache-2.0",
    url: "https://huggingface.co/audiomagic/yamnet-onnx"
  },
  {
    model: "AudioSet class labels",
    license: "CC-BY-4.0",
    url: "https://huggingface.co/audiomagic/yamnet-onnx"
  }
];

function sha256File(filePath) {
  return new Promise((resolve, reject) => {
    const hash = crypto.createHash("sha256");
    const input = fs.createReadStream(filePath);

    input.on("error", reject);
    input.on("data", chunk => hash.update(chunk));
    input.on("end", () => resolve(hash.digest("hex")));
  });
}

function getTreeUrl(item) {
  const repository = item.repository;
  const revision = encodeURIComponent(item.revision);

  return (
    `https://huggingface.co/api/models/${repository}` +
    `/tree/${revision}?recursive=true&expand=true`
  );
}

async function getTrustedFileMetadata(item) {
  const response = await fetch(getTreeUrl(item), {
    headers: {
      "User-Agent": USER_AGENT
    },
    signal: AbortSignal.timeout(30000)
  });

  if (!response.ok) {
    throw new Error(
      `No se pudieron consultar los metadatos de ${item.name}: ` +
      `HTTP ${response.status}`
    );
  }

  const entries = await response.json();

  if (!Array.isArray(entries)) {
    throw new Error(
      `Respuesta de metadatos inválida para ${item.name}`
    );
  }

  const entry = entries.find(candidate =>
    candidate &&
    candidate.type === "file" &&
    candidate.path === item.file
  );

  if (!entry) {
    throw new Error(
      `El archivo no existe en la revisión fijada: ${item.file}`
    );
  }

  const lfs = entry.lfs || {};
  const rawDigest = String(lfs.oid || "").toLowerCase();
  const digest = rawDigest.replace(/^sha256:/, "");

  if (!/^[a-f0-9]{64}$/.test(digest)) {
    throw new Error(
      `Hugging Face no proporcionó un SHA-256 LFS verificable ` +
      `para ${item.name}. Descarga bloqueada.`
    );
  }

  const size = Number(lfs.size || entry.size || 0);

  if (!Number.isSafeInteger(size) || size <= 0) {
    throw new Error(
      `Tamaño de archivo no verificable para ${item.name}`
    );
  }

  if (size > MAX_FILE_SIZE) {
    throw new Error(
      `El archivo supera el límite de ${MAX_FILE_SIZE} bytes: ` +
      item.name
    );
  }

  return {
    sha256: digest,
    size
  };
}

function getDownloadUrl(item) {
  const encodedPath = item.file
    .split("/")
    .map(encodeURIComponent)
    .join("/");

  return (
    `https://huggingface.co/${item.repository}` +
    `/resolve/${item.revision}/${encodedPath}`
  );
}

async function downloadFile(item, metadata) {
  const destination = path.join(MODEL_DIR, item.name);
  const temporary = `${destination}.part`;

  const response = await fetch(getDownloadUrl(item), {
    redirect: "follow",
    headers: {
      "User-Agent": USER_AGENT
    },
    signal: AbortSignal.timeout(180000)
  });

  if (!response.ok || !response.body) {
    throw new Error(
      `Descarga fallida para ${item.name}: HTTP ${response.status}`
    );
  }

  const declaredLength = Number(
    response.headers.get("content-length") || 0
  );

  if (
    declaredLength > 0 &&
    declaredLength !== metadata.size
  ) {
    throw new Error(
      `El tamaño anunciado no coincide con los metadatos: ${item.name}`
    );
  }

  const hash = crypto.createHash("sha256");
  let totalBytes = 0;

  const verifier = new Transform({
    transform(chunk, encoding, callback) {
      totalBytes += chunk.length;

      if (totalBytes > MAX_FILE_SIZE) {
        callback(
          new Error(`Tamaño máximo superado: ${item.name}`)
        );
        return;
      }

      if (totalBytes > metadata.size) {
        callback(
          new Error(`Tamaño superior al esperado: ${item.name}`)
        );
        return;
      }

      hash.update(chunk);
      callback(null, chunk);
    }
  });

  try {
    await pipeline(
      Readable.fromWeb(response.body),
      verifier,
      fs.createWriteStream(temporary, { flags: "w" })
    );

    const actualDigest = hash.digest("hex");

    if (totalBytes !== metadata.size) {
      throw new Error(
        `Tamaño incompleto para ${item.name}: ` +
        `${totalBytes}/${metadata.size}`
      );
    }

    if (actualDigest !== metadata.sha256) {
      throw new Error(
        `SHA-256 incorrecto para ${item.name}. ` +
        `El archivo no será instalado.`
      );
    }

    fs.renameSync(temporary, destination);

    return {
      name: item.name,
      bytes: totalBytes,
      sha256: actualDigest,
      verified: true
    };
  } catch (error) {
    if (fs.existsSync(temporary)) {
      fs.unlinkSync(temporary);
    }

    throw error;
  }
}

async function verifyExistingFile(item, metadata) {
  const filePath = path.join(MODEL_DIR, item.name);

  if (!fs.existsSync(filePath)) {
    throw new Error(`No existe: ${item.name}`);
  }

  const stat = fs.statSync(filePath);

  if (!stat.isFile() || stat.size !== metadata.size) {
    throw new Error(
      `Tamaño incorrecto para ${item.name}`
    );
  }

  const actualDigest = await sha256File(filePath);

  if (actualDigest !== metadata.sha256) {
    throw new Error(
      `SHA-256 incorrecto para ${item.name}`
    );
  }

  return {
    name: item.name,
    bytes: stat.size,
    sha256: actualDigest,
    verified: true
  };
}

async function main() {
  const checkOnly = process.argv.includes("--check");

  fs.mkdirSync(MODEL_DIR, { recursive: true });

  const results = [];
  const errors = [];

  for (const item of FILES) {
    try {
      console.log(
        `Consultando integridad: ${item.name}`
      );

      const metadata = await getTrustedFileMetadata(item);

      const result = checkOnly
        ? await verifyExistingFile(item, metadata)
        : await downloadFile(item, metadata);

      results.push(result);

      console.log(
        `${checkOnly ? "Verificado" : "Descargado y verificado"}: ` +
        item.name
      );
    } catch (error) {
      errors.push({
        file: item.name,
        message: error.message
      });

      console.error(
        `ERROR ${item.name}: ${error.message}`
      );
    }
  }

  const report = {
    engine: "LIRA_MODEL_DOWNLOADER",
    version: "1.1.0",
    complete:
      errors.length === 0 &&
      results.length === FILES.length,
    checkedAt: new Date().toISOString(),
    directory: MODEL_DIR,
    licenses: LICENSES,
    results,
    errors
  };

  const reportPath = path.join(
    MODEL_DIR,
    "download-manifest.json"
  );

  fs.writeFileSync(
    reportPath,
    JSON.stringify(report, null, 2) + "\n",
    "utf8"
  );

  console.log("\nResultado:");
  console.log(JSON.stringify(report, null, 2));

  if (!report.complete) {
    process.exitCode = 1;
  }
}

main().catch(error => {
  console.error("FALLO DEL DESCARGADOR:", error);
  process.exitCode = 1;
});

