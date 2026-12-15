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

const FILES = [
  {
    name: "image-safety-classifier-s.onnx",
    repository: "OwenElliott/image-safety-classifier-s",
    revision: "eb8b0b203952b70db191e990217174af4af39767",
    file: "onnx/image-safety-classifier-s.onnx"
  },
  {
    name: "visual-LICENSE.txt",
    repository: "OwenElliott/image-safety-classifier-s",
    revision: "eb8b0b203952b70db191e990217174af4af39767",
    file: "LICENSE"
  },
  {
    name: "visual-SwiftFormer-LICENSE.txt",
    repository: "OwenElliott/image-safety-classifier-s",
    revision: "eb8b0b203952b70db191e990217174af4af39767",
    file: "LICENSE-APACHE-SwiftFormer"
  },
  {
    name: "yamnet.onnx",
    repository: "audiomagic/yamnet-onnx",
    revision: "f25b741",
    file: "yamnet.onnx"
  },
  {
    name: "yamnet_class_map.csv",
    repository: "audiomagic/yamnet-onnx",
    revision: "f25b741",
    file: "yamnet_class_map.csv"
  },
  {
    name: "audio-LICENSE.txt",
    repository: "audiomagic/yamnet-onnx",
    revision: "f25b741",
    file: "LICENSE"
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

function getExpectedDigest(response) {
  const raw =
    response.headers.get("x-linked-etag") ||
    response.headers.get("etag");

  if (!raw) {
    throw new Error(
      "El servidor no proporcionó un identificador de integridad."
    );
  }

  const digest = raw.replace(/^W\//, "").replace(/"/g, "");

  if (!/^[a-f0-9]{64}$/i.test(digest)) {
    throw new Error(
      `El servidor no proporcionó un SHA-256 verificable: ${raw}`
    );
  }

  return digest.toLowerCase();
}

function getDownloadUrl(item) {
  return (
    "https://huggingface.co/" +
    item.repository +
    "/resolve/" +
    item.revision +
    "/" +
    item.file
  );
}

async function downloadFile(item) {
  const destination = path.join(MODEL_DIR, item.name);
  const temporary = `${destination}.part`;

  fs.mkdirSync(MODEL_DIR, { recursive: true });

  const url = getDownloadUrl(item);

  console.log(`Descargando: ${item.name}`);

  const response = await fetch(url, {
    redirect: "follow",
    headers: {
      "User-Agent": "LIRA-Sticker-Model-Loader/1.0"
    }
  });

  if (!response.ok || !response.body) {
    throw new Error(
      `Descarga fallida para ${item.name}: HTTP ${response.status}`
    );
  }

  const expectedDigest = getExpectedDigest(response);

  const declaredLength = Number(
    response.headers.get("content-length") || 0
  );

  if (declaredLength > MAX_FILE_SIZE) {
    throw new Error(
      `El archivo supera el límite permitido: ${item.name}`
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

    if (actualDigest !== expectedDigest) {
      throw new Error(
        `SHA-256 incorrecto para ${item.name}`
      );
    }

    fs.renameSync(temporary, destination);

    console.log(
      `Verificado: ${item.name} (${totalBytes} bytes)`
    );

    return {
      name: item.name,
      sha256: actualDigest,
      bytes: totalBytes,
      verified: true
    };
  } catch (error) {
    if (fs.existsSync(temporary)) {
      fs.unlinkSync(temporary);
    }

    throw error;
  }
}

async function verifyExistingFile(item) {
  const filePath = path.join(MODEL_DIR, item.name);

  if (!fs.existsSync(filePath)) {
    throw new Error(`No existe: ${item.name}`);
  }

  const stat = fs.statSync(filePath);

  if (!stat.isFile() || stat.size <= 0) {
    throw new Error(`Archivo inválido: ${item.name}`);
  }

  return {
    name: item.name,
    bytes: stat.size,
    sha256: await sha256File(filePath),
    present: true
  };
}

async function main() {
  const checkOnly = process.argv.includes("--check");

  fs.mkdirSync(MODEL_DIR, { recursive: true });

  const results = [];
  const errors = [];

  for (const item of FILES) {
    try {
      const result = checkOnly
        ? await verifyExistingFile(item)
        : await downloadFile(item);

      results.push(result);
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
    complete: errors.length === 0,
    checkedAt: new Date().toISOString(),
    directory: MODEL_DIR,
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
