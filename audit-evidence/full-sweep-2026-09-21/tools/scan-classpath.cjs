const { execSync } = require("child_process");
const fs = require("fs");
const path = require("path");

const root = process.argv[2] || process.cwd();
const tracked = new Set(
  execSync("git ls-files", { cwd: root, maxBuffer: 1 << 26 })
    .toString()
    .split(/\r?\n/)
    .map((s) => s.split("\\").join("/"))
);

function walk(dir, acc) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    if (["node_modules", "target", "dist", ".git", "build", "coverage"].includes(e.name)) continue;
    const p = path.join(dir, e.name).split("\\").join("/");
    if (e.isDirectory()) walk(p, acc);
    else if (/\.(java|kt)$/.test(e.name)) acc.push(p);
  }
  return acc;
}

const javaFiles = [];
for (const mod of ["server", "server-v2"]) {
  const d = path.join(root, mod);
  if (fs.existsSync(d)) walk(d, javaFiles);
}

const roots = new Set();
for (const f of javaFiles) {
  const mm = f.match(/^(.*?)\/src\/(main|test)\/java(\/|$)/);
  if (mm) {
    roots.add(mm[1] + "/src/main/resources");
    roots.add(mm[1] + "/src/test/resources");
  }
}
const existingRoots = [...roots].filter((r) => fs.existsSync(r));

const EXT = "\\.(?:pem|key|txt|json|yml|yaml|sql|csv|p12|jks|cer|crt|xml|properties|bin)";
const bad = [];
const seen = new Set();
for (const f of javaFiles) {
  const src = fs.readFileSync(f, "utf8");
  const rel = f.split("\\").join("/").slice(root.length + 1);
  const pats = [
    new RegExp("classpath:/?([A-Za-z0-9_\\-. /]+" + EXT + ")", "g"),
    new RegExp("new ClassPathResource\\(\\s*\"([^\"]+" + EXT + ")\"", "g"),
    new RegExp("getResource(?:AsStream)?\\(\\s*\"([^\"]+" + EXT + ")\"", "g"),
  ];
  for (const re of pats) {
    let m;
    while ((m = re.exec(src))) {
      const name = m[1].trim().replace(/^\//, "");
      let found = null;
      for (const r of existingRoots) {
        const cand = r + "/" + name;
        if (fs.existsSync(cand)) { found = cand; break; }
      }
      const base = path.posix.basename(name);
      if (!found) {
        for (const t of tracked) if (path.posix.basename(t) === base) { found = t; break; }
      }
      const key = name + "|" + (found || "MISSING");
      if (seen.has(rel + key)) continue;
      seen.add(rel + key);
      const isTemplate = /\$\{|%\{/.test(name);
      if (isTemplate) continue;
      // 故意造出不存在的资源来走异常分支的测试替身名，不算缺口
      if (/missing|absent|nonexistent|no-such|typo/i.test(base)) continue;
      if (!found) bad.push(["MISSING", rel, name, ""]);
      else if (!tracked.has(found.split("\\").join("/"))) bad.push(["UNTRACKED", rel, name, found]);
    }
  }
}
console.log("java files scanned: " + javaFiles.length + " | resource roots: " + existingRoots.length);
if (!bad.length) console.log("CLEAN: every classpath file reference resolves to a tracked file");
for (const b of bad) console.log(b[0] + " | " + b[1] + " | " + b[2] + (b[3] ? " -> " + b[3] : " -> NOT ANYWHERE"));
