#!/usr/bin/env node
/**
 * 计算覆盖率缺口：给定 coverage-final.json，输出总语句数、未覆盖语句、按缺口排序的文件清单。
 * 用法: node scripts/cov-gap.cjs <path-to-coverage-final.json> [threshold]
 */
const fs = require('fs');
const path = require('path');

const target = process.argv[2];
const threshold = process.argv[3] ? parseFloat(process.argv[3]) : 0.98;
if (!target) {
  console.error('usage: node cov-gap.cjs <coverage-final.json> [threshold]');
  process.exit(1);
}

const json = JSON.parse(fs.readFileSync(target, 'utf8'));
let total = 0;
let covered = 0;
const files = [];

for (const key of Object.keys(json)) {
  const f = json[key];
  const s = f.s || {};
  const keys = Object.keys(s);
  const tot = keys.length;
  const cov = keys.filter((k) => s[k] > 0).length;
  total += tot;
  covered += cov;
  const name = f.fileName || key;
  if (tot > 0 && cov / tot < threshold) {
    files.push({
      file: name,
      missed: tot - cov,
      total: tot,
      pct: Math.round((1000 * cov) / tot) / 10,
    });
  }
}

console.log(
  `TOTAL: ${total}  COVERED: ${covered}  MISSED: ${total - covered}  PCT: ${((100 * covered) / total).toFixed(2)}%`
);
console.log(`---FILES BELOW ${(threshold * 100).toFixed(0)}%---`);
files
  .sort((a, b) => b.missed - a.missed)
  .forEach((f) =>
    console.log(
      String(f.missed).padStart(6),
      String(f.total).padStart(6),
      String(f.pct).padStart(6) + '%',
      f.file
    )
  );
