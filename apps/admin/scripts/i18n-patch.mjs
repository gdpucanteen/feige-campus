/**
 * i18n 补丁脚本 - 处理多行文本节点
 */
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const viewsDir = path.join(__dirname, '..', 'src', 'views');

function patchFile(filePath) {
  let content = fs.readFileSync(filePath, 'utf-8');
  let modified = false;
  
  // 修复多行文本节点: >\n  中文\n  < → >{{ t('中文') }}<
  content = content.replace(/>\s+([\u4e00-\u9fff][\u4e00-\u9fff\w\s·，。！？（）、：]*?)\s+</g, (match, text) => {
    const trimmed = text.trim();
    if (!trimmed || trimmed.includes('{{')) return match;
    // 跳过已经是 t() 的
    if (trimmed.startsWith('t(')) return match;
    modified = true;
    return `>{{ t('${trimmed}') }}<`;
  });
  
  // 修复同一行的文本节点: >中文< (之前漏掉的)
  content = content.replace(/>([\u4e00-\u9fff][\u4e00-\u9fff\w\s·，。！？（）、：]+)</g, (match, text) => {
    const trimmed = text.trim();
    if (!trimmed || trimmed.includes('{{') || trimmed.startsWith('t(')) return match;
    modified = true;
    return `>{{ t('${trimmed}') }}<`;
  });
  
  // 修复模板字符串中的中文 (反引号)
  // `确定${action}商品` → `${t('确定')}${action}${t('商品')}`
  // 这个太复杂，跳过
  
  if (modified) {
    fs.writeFileSync(filePath, content, 'utf-8');
    console.log(`✅ ${path.relative(viewsDir, filePath)}`);
    return true;
  }
  return false;
}

function scanDir(dir) {
  const files = fs.readdirSync(dir);
  let count = 0;
  for (const file of files) {
    const fullPath = path.join(dir, file);
    const stat = fs.statSync(fullPath);
    if (stat.isDirectory()) {
      count += scanDir(fullPath);
    } else if (file.endsWith('.vue')) {
      if (patchFile(fullPath)) count++;
    }
  }
  return count;
}

console.log('🔄 i18n 补丁...');
const count = scanDir(viewsDir);
console.log(`\n✨ 完成! ${count} 个文件`);
