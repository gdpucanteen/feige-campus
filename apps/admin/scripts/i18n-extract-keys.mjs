/**
 * 提取所有 t('中文') 调用中的中文文本，生成 flat locale 文件
 */
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const viewsDir = path.join(__dirname, '..', 'src', 'views');
const localeDir = path.join(__dirname, '..', '..', '..', 'packages', 'i18n', 'src', 'locales');

const allKeys = new Set();

function scanFile(filePath) {
  const content = fs.readFileSync(filePath, 'utf-8');
  // 匹配 t('中文') 和 t("中文")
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

// Also scan layout and other src files
const srcDir = path.join(__dirname, '..', 'src');
scanDir(viewsDir);
scanDir(path.join(srcDir, 'layout'));

console.log(`找到 ${allKeys.size} 个中文 key`);

// 读取现有 zh-CN.json
const zhCNPath = path.join(localeDir, 'zh-CN.json');
const zhCN = JSON.parse(fs.readFileSync(zhCNPath, 'utf-8'));

// 添加 flat keys
if (!zhCN._flat) zhCN._flat = {};
for (const key of allKeys) {
  if (!zhCN._flat[key]) {
    zhCN._flat[key] = key; // zh-CN: identity mapping
  }
}

fs.writeFileSync(zhCNPath, JSON.stringify(zhCN, null, 2) + '\n', 'utf-8');
console.log(`已更新 zh-CN.json (${allKeys.size} 个 flat key)`);

// 输出所有 key 供其他语言翻译
const keysArray = [...allKeys].sort();
console.log('\n=== 所有中文 key ===');
keysArray.forEach(k => console.log(k));
