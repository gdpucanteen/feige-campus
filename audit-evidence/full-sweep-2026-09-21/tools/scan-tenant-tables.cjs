// Exhaustive check: every entity table must EITHER have a school tenant column in its DDL
// OR be listed in MybatisPlusConfig.IGNORE_TABLES. A table with neither gets `school_id = ?`
// injected into every statement -> MySQL "Unknown column" at runtime.
const fs = require("fs");
const path = require("path");

const root = "server";
function walk(dir, acc) {
  if (!fs.existsSync(dir)) return acc;
  for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
    const p = path.join(dir, e.name).split("\\").join("/");
    if (e.isDirectory()) walk(p, acc);
    else acc.push(p);
  }
  return acc;
}
const java = [];
walk(root + "/feige-service/src/main/java", java);
walk(root + "/feige-web/src/main/java", java);
walk(root + "/feige-common/src/main/java", java);

// 1. entities: @TableName("x") -> does the class or its DDL carry a school column?
const entities = new Map(); // table -> {file, hasSchoolField}
for (const f of java) {
  const src = fs.readFileSync(f, "utf8");
  const m = src.match(/@TableName\(\s*(?:value\s*=\s*)?"([^"]+)"/);
  if (!m) continue;
  const table = m[1];
  const hasSchoolField = /private\s+\w+\s+(schoolId|schoolID)\s*[;=]/.test(src)
    || /@TableField\(\s*"?school_?id"?/i.test(src);
  const prior = entities.get(table);
  if (!prior || hasSchoolField) entities.set(table, { file: f, hasSchoolField });
}

// 2. DDL: parse CREATE TABLE / ALTER TABLE ADD COLUMN from flyway migrations
const sqlFiles = [];
walk(root + "/feige-web/src/main/resources/db/migration", sqlFiles);
sqlFiles.sort();
const cols = new Map(); // table -> Set(column)
for (const f of sqlFiles) {
  if (!/\.sql$/.test(f)) continue;
  const src = fs.readFileSync(f, "utf8");
  const createRe = /CREATE TABLE(?:\s+IF NOT EXISTS)?\s+`?(\w+)`?\s*\(([\s\S]*?)\n\)\s*(?:ENGINE|COMMENT|;)/gi;
  let cm;
  while ((cm = createRe.exec(src))) {
    const t = cm[1].toLowerCase();
    const set = cols.get(t) || new Set();
    for (const line of cm[2].split(/\r?\n/)) {
      const lm = line.trim().match(/^`?(\w+)`?\s+[a-zA-Z]/);
      if (lm && !/^(primary|unique|key|constraint|index|foreign)$/i.test(lm[1])) set.add(lm[1].toLowerCase());
    }
    cols.set(t, set);
  }
  const alterRe = /ALTER TABLE\s+`?(\w+)`?\s+([\s\S]*?);/gi;
  let am;
  while ((am = alterRe.exec(src))) {
    const t = am[1].toLowerCase();
    const set = cols.get(t) || new Set();
    for (const line of am[2].split(/\r?\n/)) {
      const lm = line.match(/ADD (?:COLUMN\s+)?`?(\w+)`?/i);
      if (lm) set.add(lm[1].toLowerCase());
    }
    cols.set(t, set);
  }
}

// 3. IGNORE_TABLES from the config
const cfg = fs.readFileSync(root + "/feige-web/src/main/java/com/feige/web/config/MybatisPlusConfig.java", "utf8");
const block = cfg.match(/IGNORE_TABLES\s*=\s*Set\.of\(([\s\S]*?)\);/);
const ignored = new Set((block ? block[1].match(/"([^"]+)"/g) || [] : []).map((s) => s.replace(/"/g, "").toLowerCase()));

const hasSchoolCol = (t) => {
  const set = cols.get(t);
  if (!set) return null; // unknown DDL
  return set.has("school_id") || set.has("schoolid");
};

const problems = [];
const unknownDdl = [];
for (const [table, info] of entities) {
  const t = table.toLowerCase();
  if (ignored.has(t)) continue;
  const col = hasSchoolCol(t);
  if (col === null) { unknownDdl.push(t + "  (" + info.file + ")"); continue; }
  if (!col) problems.push({ table: t, file: info.file, entityField: info.hasSchoolField, ddl: "no school_id/schoolId column" });
  else if (!info.hasSchoolField) problems.push({ table: t, file: info.file, entityField: false, ddl: "column exists but entity has no schoolId field (INSERT will not populate it)" });
}
console.log("entities with @TableName: " + entities.size + " | tables in DDL: " + cols.size + " | IGNORE_TABLES entries: " + ignored.size);
console.log("\n== A. NO tenant column in DDL and NOT ignored -> injected school_id predicate = MySQL Unknown column ==");
for (const p of problems.filter((x) => x.ddl.startsWith("no "))) console.log("  " + p.table + "   " + p.file);
console.log("\n== B. DDL has the column but the entity has no schoolId field -> INSERT leaves it at DDL default ==");
for (const p of problems.filter((x) => x.ddl.startsWith("column exists"))) console.log("  " + p.table + "   " + p.file);
console.log("\n== C. entities whose DDL I could not parse (need a human) ==");
for (const u of unknownDdl.slice(0, 25)) console.log("  " + u);
if (unknownDdl.length > 25) console.log("  ... " + (unknownDdl.length - 25) + " more");
console.log("\n== D. IGNORE_TABLES entries matching no @TableName entity (typo / dead entry) ==");
const allTables = new Set([...entities.keys()].map((s) => s.toLowerCase()));
for (const g of ignored) if (!allTables.has(g)) console.log("  " + g);
