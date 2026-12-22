import { mkdtemp, mkdir, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import { join, resolve } from "node:path";
import { spawnSync } from "node:child_process";

const root = resolve(import.meta.dirname, "..");
const packages = ["core", "tanstack-query"];
const temporary = await mkdtemp(join(tmpdir(), "budstikke-pack-"));
const packDestination = process.env.BUDSTIKKE_PACK_DIR
  ? resolve(process.env.BUDSTIKKE_PACK_DIR)
  : temporary;

function run(command, args, cwd = root) {
  const result = spawnSync(command, args, { cwd, encoding: "utf8", stdio: "pipe" });
  if (result.status !== 0) throw new Error(`${command} ${args.join(" ")}\n${result.stdout}${result.stderr}`);
  return result.stdout;
}

function pnpm(args, cwd = root) {
  return run("corepack", ["pnpm", ...args], cwd);
}

try {
  await mkdir(packDestination, { recursive: true });
  const tarballs = [];
  for (const name of packages) {
    const directory = join(root, "packages", name);
    const { filename, files } = JSON.parse(pnpm(["pack", "--json", "--pack-destination", packDestination], directory));
    const unexpected = files.map(({ path }) => path).filter((path) =>
      path !== "package.json" && path !== "README.md" && path !== "LICENSE" && !path.startsWith("dist/"));
    if (unexpected.length) throw new Error(`${name} tarball contains unexpected files: ${unexpected.join(", ")}`);
    const tarball = resolve(filename);
    pnpm(["exec", "publint", "run", tarball, "--strict"]);
    pnpm(["exec", "attw", tarball, "--profile", "esm-only"]);
    tarballs.push(tarball);
  }

  const nodeConsumer = join(temporary, "node-consumer");
  await mkdir(nodeConsumer);
  await writeFile(join(nodeConsumer, "package.json"),
    JSON.stringify({ name: "budstikke-npm", version: "0.0.0", type: "module", private: true }));
  run("npm", ["install", "--ignore-scripts", ...tarballs], nodeConsumer);
  await writeFile(join(nodeConsumer, "index.mjs"), [
    'import { createLive } from "@khopland/budstikke";',
    'import { createLiveQueries } from "@khopland/budstikke-tanstack";',
    'if (typeof createLive !== "function" || typeof createLiveQueries !== "function") process.exit(1);',
  ].join("\n"));
  run("node", ["index.mjs"], nodeConsumer);
  await writeFile(join(packDestination, "budstikke-npm.cdx.json"),
    run("npm", ["sbom", "--sbom-format", "cyclonedx"], nodeConsumer));

  const viteConsumer = join(temporary, "vite-consumer");
  await mkdir(join(viteConsumer, "src"), { recursive: true });
  await writeFile(join(viteConsumer, "package.json"), JSON.stringify({ type: "module", private: true }));
  await writeFile(join(viteConsumer, "index.html"), '<script type="module" src="/src.js"></script>');
  await writeFile(join(viteConsumer, "src.js"), [
    'import { createLive } from "@khopland/budstikke";',
    'import { createLiveQueries } from "@khopland/budstikke-tanstack";',
    'console.log(createLive, createLiveQueries);',
  ].join("\n"));
  run("npm", ["install", "--ignore-scripts", "vite@7.3.6", ...tarballs], viteConsumer);
  run("npx", ["vite", "build"], viteConsumer);

  const adapter = await readFile(join(root, "packages/tanstack-query/dist/index.js"), "utf8");
  if (/class Query(Client|Cache)\b/.test(adapter)) throw new Error("TanStack Query was bundled unexpectedly");
  console.log("Package tarballs, Node ESM import, and Vite bundle verified.");
} finally {
  await rm(temporary, { recursive: true, force: true });
}
