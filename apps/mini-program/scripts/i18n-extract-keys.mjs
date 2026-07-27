/**
 * 提取小程序中的 t('中文') 调用，合并到 locale _flat
 */
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const srcDir = path.join(__dirname, '..', 'src');
const localeDir = path.join(__dirname, '..', '..', '..', 'packages', 'i18n', 'src', 'locales');

const allKeys = new Set();

function scanFile(filePath) {
  const content = fs.readFileSync(filePath, 'utf-8');
  const regex = /t\(['"]([^'"]+)['"]\)/g;
  let m;
  while ((m = regex.exec(content)) !== null) {
    if (/[\u4e00-\u9fff]/.test(m[1])) {
      allKeys.add(m[1].trim());
    }
  }
}

function scanDir(dir) {
  const files = fs.readdirSync(dir);
  for (const file of files) {
    const fullPath = path.join(dir, file);
    const stat = fs.statSync(fullPath);
    if (stat.isDirectory()) {
      scanDir(fullPath);
    } else if (file.endsWith('.vue') || file.endsWith('.ts')) {
      scanFile(fullPath);
    }
  }
}

scanDir(srcDir);
console.log(`小程序中文 key: ${allKeys.size}`);

// 读取 zh-CN 并合并
const zhCNPath = path.join(localeDir, 'zh-CN.json');
const zhCN = JSON.parse(fs.readFileSync(zhCNPath, 'utf-8'));
if (!zhCN._flat) zhCN._flat = {};
let newCount = 0;
for (const key of allKeys) {
  if (!zhCN._flat[key]) {
    zhCN._flat[key] = key;
    newCount++;
  }
}
fs.writeFileSync(zhCNPath, JSON.stringify(zhCN, null, 2) + '\n', 'utf-8');
console.log(`zh-CN: 新增 ${newCount} 个 key, 总计 ${Object.keys(zhCN._flat).length}`);

// 简体→繁体 (复用之前的映射)
const s2t = JSON.parse(fs.readFileSync(path.join(localeDir, 'zh-TW.json'), 'utf-8'))._flat || {};
const zhTWPath = path.join(localeDir, 'zh-TW.json');
const zhTW = JSON.parse(fs.readFileSync(zhTWPath, 'utf-8'));
if (!zhTW._flat) zhTW._flat = {};

// 简单繁体转换：如果 zh-TW 已有对应翻译就用，否则用 zh-CN 的值
for (const key of allKeys) {
  if (!zhTW._flat[key]) {
    // 尝试找已有的繁体翻译
    zhTW._flat[key] = s2t[key] || key; // fallback to simplified
  }
}
fs.writeFileSync(zhTWPath, JSON.stringify(zhTW, null, 2) + '\n', 'utf-8');
console.log(`zh-TW: ${Object.keys(zhTW._flat).length} 个 key`);

// en-US, ja-JP: 通过 fallback 机制处理
for (const lang of ['en-US', 'ja-JP']) {
  const filePath = path.join(localeDir, `${lang}.json`);
  const data = JSON.parse(fs.readFileSync(filePath, 'utf-8'));
  if (!data._flat) data._flat = {};
  fs.writeFileSync(filePath, JSON.stringify(data, null, 2) + '\n', 'utf-8');
}
console.log('en-US, ja-JP: 通过 fallback 机制显示中文');

console.log('\n✅ 完成!');
