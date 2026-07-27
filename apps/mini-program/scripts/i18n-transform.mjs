/**
 * 小程序 i18n 批量转换脚本
 * 将 mini-program/src 下所有 Vue 文件中的硬编码中文替换为 t() 调用
 */
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const srcDir = path.join(__dirname, '..', 'src');

const skipAttrs = new Set(['class', 'style', 'src', 'href', 'color', 'span', 'prop', 'width', 'min-width', 'max-width', 'type', 'size', 'fixed', 'sortable', 'align', 'direction', 'icon', 'mode', 'lazy', 'show-info', 'stroke-width', 'activeColor', 'backgroundColor', 'border', 'gap']);

function transformFile(filePath) {
  let content = fs.readFileSync(filePath, 'utf-8');
  let modified = false;
  const hasI18n = content.includes('useI18n');
  
  // 1. attr="中文" → :attr="t('xxx')"
  content = content.replace(/([a-zA-Z][\w-]*)=("(?:[^"]*[\u4e00-\u9fff][^"]*)"|'(?:[^']*[\u4e00-\u9fff][^']*)')/g, (match, attr, quoted) => {
    if (skipAttrs.has(attr)) return match;
    const val = quoted.slice(1, -1);
    modified = true;
    return `:${attr}="t('${val.trim()}')"`;
  });
  
  // 2. 多行/单行文本节点 >中文<
  content = content.replace(/>\s*([\u4e00-\u9fff][\u4e00-\u9fff\w\s·，。！？（）、："'%/]*)\s*</g, (match, text) => {
    const trimmed = text.trim();
    if (!trimmed || trimmed.includes('{{') || trimmed.startsWith('t(')) return match;
    modified = true;
    return `>{{ t('${trimmed}') }}<`;
  });
  
  // 3. {{ '中文' }} → {{ t('中文') }}
  content = content.replace(/\{\{\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]\s*\}\}/g, (match, val) => {
    modified = true;
    return `{{ t('${val.trim()}') }}`;
  });
  
  // 4. 三元表达式
  content = content.replace(/\?\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]\s*:\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, v1, v2) => {
    modified = true;
    return `? t('${v1.trim()}') : t('${v2.trim()}')`;
  });
  content = content.replace(/\?\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, val) => {
    modified = true;
    return `? t('${val.trim()}')`;
  });
  content = content.replace(/:\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, val) => {
    modified = true;
    return `: t('${val.trim()}')`;
  });
  
  // 5. || '中文'
  content = content.replace(/\|\|\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, val) => {
    modified = true;
    return `|| t('${val.trim()}')`;
  });
  
  // 6. Taro.showToast({ title: '中文' }) 
  content = content.replace(/(showToast\(\{[^}]*title:\s*)['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, prefix, val) => {
    modified = true;
    return `${prefix}t('${val.trim()}')`;
  });
  
  // 7. ElMessage/uni.showToast 等
  content = content.replace(/(showToast\(\{[^}]*content:\s*)['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, prefix, val) => {
    modified = true;
    return `${prefix}t('${val.trim()}')`;
  });
  
  if (modified && !hasI18n) {
    const scriptMatch = content.match(/<script\s+setup[^>]*>\n?/);
    if (scriptMatch) {
      const scriptStart = content.indexOf(scriptMatch[0]) + scriptMatch[0].length;
      const scriptContent = content.substring(scriptStart);
      let lastImportEnd = 0;
      const importRegex = /^import\s+.*$/gm;
      let m;
      while ((m = importRegex.exec(scriptContent)) !== null) {
        lastImportEnd = m.index + m[0].length;
      }
      
      const importLine = "\nimport { useI18n } from 'vue-i18n'";
      const constLine = "\nconst { t } = useI18n()";
      
      if (lastImportEnd > 0) {
        const insertPos = scriptStart + lastImportEnd;
        content = content.substring(0, insertPos) + importLine + content.substring(insertPos);
        const afterImport = insertPos + importLine.length;
        let pos = afterImport;
        while (pos < content.length && (content[pos] === '\n' || content[pos] === '\r')) pos++;
        content = content.substring(0, pos) + constLine.substring(1) + "\n" + content.substring(pos);
      } else {
        content = content.substring(0, scriptStart) + 
          importLine.substring(1) + "\n" + constLine.substring(1) + "\n" +
          content.substring(scriptStart);
      }
    }
  }
  
  if (modified) {
    fs.writeFileSync(filePath, content, 'utf-8');
    console.log(`✅ ${path.relative(srcDir, filePath)}`);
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
      if (transformFile(fullPath)) count++;
    }
  }
  return count;
}

console.log('🔄 小程序 i18n 批量转换...');
const count = scanDir(srcDir);
console.log(`\n✨ 完成! ${count} 个文件`);
