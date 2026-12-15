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
const USER_AGENT = "LIRA-Sticker-Model-Loader/1.3";

const FILES = [
  {
    name: "image-safety-classifier-s.onnx",
    repository: "OwenElliott/image-safety-classifier-s",
    revision: "eb8b0b203952b70db191e990217174af4af39767",
    file: "onnx/image-safety-classifier-s.onnx",
    size: 23701765,
    sha256: "fef443ed68ae25ed693b6fef9e456071692ed3963cff4168acb39c3de6f017e7"
  },
  {
    name: "yamnet.onnx",
    repository: "rostrumstudios/yamnet",
    revision: "8a60ee8ab77a3306461331f5011a1df603f4b38b",
    file: "yamnet.onnx",
    size: 16093603,
    sha256: "1510041dce24a2e9e84ec546807ac408ae496da6d1ed41bc3ccba649623f8e19"
  },
  {
    name: "yamnet_class_map.csv",
    repository: "rostrumstudios/yamnet",
    revision: "8a60ee8ab77a3306461331f5011a1df603f4b38b",
    file: "yamnet_class_map.csv",
    size: 14096,
    sha256: "cdf24d193e196d9e95912a2667051ae203e92a2ba09449218ccb40ef787c6df2"
  },
  {
    name: "visual-LICENSE.txt",
    repository: "OwenElliott/image-safety-classifier-s",
    revision: "68667681a0a99593d9d1abcc70d83b6a400e6406",
    file: "LICENSE",
    gitBlob: true
  },
  {
    name: "visual-SwiftFormer-LICENSE.txt",
    repository: "OwenElliott/image-safety-classifier-s",
    revision: "5c5f54ae2f7cbb49228cb41ad1c5dff41b6b7f03",
    file: "LICENSE-APACHE-SwiftFormer",
    gitBlob: true
  },
  {
    name: "audio-LICENSE.txt",
    repository: "rostrumstudios/yamnet",
    revision: "8a60ee8ab77a3306461331f5011a1df603f4b38b",
    file: "LICENSE",
    gitBlob: true
  },
  {
    name: "audio-class-map-LICENSE.txt",
    repository: "rostrumstudios/yamnet",
    revision: "8a60ee8ab77a3306461331f5011a1df603f4b38b",
    file: "LICENSE-class-map",
    gitBlob: true
  }
];

const LICENSES = [
  {
    file: "visual-LICENSE.txt",
    license: "MIT",
    source: "OwenElliott/image-safety-classifier-s"
  },
  {
    file: "visual-SwiftFormer-LICENSE.txt",
    license: "Apache-2.0",
    source: "SwiftFormer"
  },
  {
    file: "audio-LICENSE.txt",
    license: "Apache-2.0",
    source: "Google YAMNet"
  },
  {
    file: "audio-class-map-LICENSE.txt",
    license: "CC-BY-SA-4.0",
    source: "AudioSet class map"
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
  return (
    `https://huggingface.co/api/models/${item.repository}` +
    `/tree/${item.revision}?recursive=true&expand=true`
  );
}

async function getGitBlobMetadata(item) {
  const response = await fetch(getTreeUrl(item), {
    headers: { "User-Agent": USER_AGENT },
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
    throw new Error("Metadatos del repositorio inválidos.");
  }

  const entry = entries.find(candidate =>
    candidate &&
    candidate.type === "file" &&
    candidate.path === item.file
  );

  if (!entry) {
    throw new Error(
      `No existe el archivo fijado: ${item.file}`
    );
  }

  const oid = String(entry.oid || "").toLowerCase();
  const size = Number(entry.size);

  if (!/^[a-f0-9]{40}$/.test(oid)) {
    throw new Error(
      `Identificador Git inválido para ${item.name}`
    );
  }

  if (
    !Number.isSafeInteger(size) ||
    size <= 0 ||
    size > 2 * 1024 * 1024
  ) {
    throw new Error(
      `Tamaño de licencia inválido: ${item.name}`
    );
  }

  return { oid, size };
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
    headers: { "User-Agent": USER_AGENT },
    signal: AbortSignal.timeout(180000)
  });

  if (!response.ok || !response.body) {
    throw new Error(
      `Descarga fallida: HTTP ${response.status}`
    );
  }

  const expectedSize = metadata.size;
  const expectedSha256 = metadata.sha256;
  const expectedGitOid = metadata.oid;

  const hash = crypto.createHash(
    expectedGitOid ? "sha1" : "sha256"
  );

  if (expectedGitOid) {
    hash.update(`blob ${expectedSize}\0`);
  }

  let totalBytes = 0;

  const verifier = new Transform({
    transform(chunk, encoding, callback) {
      totalBytes += chunk.length;

      if (
        totalBytes > MAX_FILE_SIZE ||
        totalBytes > expectedSize
      ) {
        callback(
          new Error(`Tamaño excedido: ${item.name}`)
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

    if (totalBytes !== expectedSize) {
      throw new Error(
        `Tamaño incorrecto: ${totalBytes}/${expectedSize}`
      );
    }

    const expectedDigest = expectedGitOid || expectedSha256;

    if (actualDigest !== expectedDigest) {
      throw new Error(
        `Integridad incorrecta para ${item.name}`
      );
    }

    fs.renameSync(temporary, destination);

    return {
      name: item.name,
      bytes: totalBytes,
      integrity: expectedGitOid ? "git-blob-sha1" : "sha256",
      digest: actualDigest,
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
    throw new Error(`Tamaño incorrecto: ${item.name}`);
  }

  let actualDigest;

  if (metadata.oid) {
    const hash = crypto.createHash("sha1");
    hash.update(`blob ${stat.size}\0`);

    const input = fs.createReadStream(filePath);

    for await (const chunk of input) {
      hash.update(chunk);
    }

    actualDigest = hash.digest("hex");
  } else {
    actualDigest = await sha256File(filePath);
  }

  const expectedDigest = metadata.oid || metadata.sha256;

  if (actualDigest !== expectedDigest) {
    throw new Error(`Integridad incorrecta: ${item.name}`);
  }

  return {
    name: item.name,
    bytes: stat.size,
    digest: actualDigest,
    verified: true
  };
}

async function getMetadata(item) {
  if (item.gitBlob) {
    return getGitBlobMetadata(item);
  }

  if (
    !/^[a-f0-9]{64}$/.test(item.sha256) ||
    !Number.isSafeInteger(item.size) ||
    item.size <= 0
  ) {
    throw new Error(
      `Hash o tamaño fijado inválido: ${item.name}`
    );
  }

  return {
    sha256: item.sha256,
    size: item.size
  };
}

async function main() {
  const checkOnly = process.argv.includes("--check");

  fs.mkdirSync(MODEL_DIR, { recursive: true });

  const results = [];
  const errors = [];

  for (const item of FILES) {
    try {
      console.log(`Verificando fuente: ${item.name}`);

      const metadata = await getMetadata(item);

      const result = checkOnly
        ? await verifyExistingFile(item, metadata)
        : await downloadFile(item, metadata);

      results.push(result);

      console.log(`Correcto: ${item.name}`);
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
    version: "1.3.0",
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

