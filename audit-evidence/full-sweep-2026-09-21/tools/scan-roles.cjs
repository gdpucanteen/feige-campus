const fs = require("fs");
const path = require("path");

function walk(dir, acc) {
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name).split("\\").join("/");
    if (e.isDirectory()) walk(p, acc);
    else if (/\.java$/.test(e.name)) acc.push(p);
  }
  return acc;
}

const yaml = fs.readFileSync("packages/api-contract/openapi.yaml", "utf8").split(/\r?\n/);
const routes = [];
let curPath = null;
for (let i = 0; i < yaml.length; i++) {
  const m = yaml[i].match(/^  (\/[^:]*):\s*$/);
  if (m) { curPath = m[1]; continue; }
  const r = yaml[i].match(/^    (get|post|put|patch|delete):\s*$/);
  if (!r || !curPath) continue;
  let roles = "", opid = "";
  for (let j = i + 1; j < i + 25; j++) {
    const L = yaml[j];
    if (/^  \//.test(L) || /^    [a-z]+:\s*$/.test(L)) break;
    const rm = L.match(/x-roles:\s*\[([^\]]*)\]/);
    if (rm) roles = rm[1].split(",").map((s) => s.trim()).filter(Boolean);
    const om = L.match(/operationId:\s*(\S+)/);
    if (om) opid = om[1];
  }
  if (Array.isArray(roles) && roles.length) routes.push({ path: curPath, verb: r[1].toUpperCase(), opid, roles });
}
const admin = routes.filter((x) => x.path.startsWith("/api/v2/admin"));
console.log("contract operations: " + routes.length + " | admin-path operations: " + admin.length);

// Which guard does each admin controller use, per method?
const controllers = [];
walk("server-v2/feige-web/src/main/java/com/feige/v2/web/rest", controllers);
const src = {};
for (const f of controllers) src[f] = fs.readFileSync(f, "utf8");

// collect, per controller file, the set of guards used
const guardNames = ["administrator", "moneyOperator", "platformAdministrator", "tenantAdmin"];
console.log("\n== guards seen per admin controller ==");
for (const f of Object.keys(src).filter((f) => /rest[\\/]admin[\\/]/.test(f))) {
  const used = guardNames.filter((g) => new RegExp("V2AdminRequests\\." + g + "|\\b" + g + "\\(").test(src[f]));
  const n = (src[f].match(/@(Get|Post|Put|Patch|Delete)Mapping/g) || []).length;
  console.log(path.basename(f) + " | routes~" + n + " | " + (used.join(",") || "NONE"));
}

const narrow = admin.filter((x) => x.roles.length === 2 && x.roles.includes("SCHOOL_ADMIN") && x.roles.includes("PLATFORM_ADMIN"));
console.log("\n== admin operations declaring exactly [SCHOOL_ADMIN, PLATFORM_ADMIN]: " + narrow.length + " ==");
for (const x of narrow) console.log("  " + x.verb + " " + x.path + "  (" + x.opid + ")");
console.log("\n== admin operations whose x-roles include MODERATOR or FINANCE_OPERATOR ==");
for (const x of admin.filter((y) => y.roles.includes("MODERATOR") || y.roles.includes("FINANCE_OPERATOR")))
  console.log("  " + x.verb + " " + x.path + "  [" + x.roles.join(",") + "]");
