import { access, readFile } from "node:fs/promises";
import { dirname, relative, resolve, sep } from "node:path";
import { spawnSync } from "node:child_process";

const root = resolve(import.meta.dirname, "../..");
const listed = spawnSync("git", ["ls-files", "-z", "*.md"], { cwd: root, encoding: "utf8" });
if (listed.status !== 0) throw new Error(listed.stderr || "Could not list Markdown files");

const files = listed.stdout.split("\0").filter(Boolean);
const failures = [];
let checked = 0;

for (const file of files) {
  const markdown = await readFile(resolve(root, file), "utf8");
  const inline = [...markdown.matchAll(/!?\[[^\]]*]\(([^)]+)\)/g)].map((match) => match[1]);
  const references = [...markdown.matchAll(/^\s*\[[^\]]+]:\s*(?:<([^>]+)>|(\S+))/gm)]
    .map((match) => match[1] ?? match[2]);
  for (const raw of [...inline, ...references]) {
    const destination = raw.trim().match(/^<([^>]+)>|^(\S+)/)?.slice(1).find(Boolean);
    if (!destination || destination.startsWith("#") || /^[a-z][a-z+.-]*:/i.test(destination)
        || destination.startsWith("//")) continue;

    const path = decodeURIComponent(destination.split("#", 1)[0].split("?", 1)[0]);
    if (!path) continue;
    checked++;
    const target = resolve(root, dirname(file), path);
    if (target !== root && !target.startsWith(root + sep)) {
      failures.push(`${file}: link escapes the repository: ${destination}`);
      continue;
    }
    try {
      await access(target);
    } catch {
      failures.push(`${file}: missing ${relative(root, target)} (${destination})`);
    }
  }
}

if (failures.length) throw new Error(`Broken documentation links:\n${failures.join("\n")}`);
console.log(`Checked ${checked} repository-local links in ${files.length} Markdown files.`);
