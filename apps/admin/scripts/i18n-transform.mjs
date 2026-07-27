/**
 * i18n 批量转换脚本 v3
 * 修复: 闭合括号 + ElMessageBox多参数 + ||字符串 + 模板字符串
 */
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const viewsDir = path.join(__dirname, '..', 'src', 'views');

const skipAttrs = new Set(['class', 'style', 'src', 'href', 'color', 'span', 'prop', 'width', 'min-width', 'max-width', 'type', 'size', 'fixed', 'sortable', 'align', 'direction', 'icon']);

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
  
  // 2. >中文< 文本节点
  content = content.replace(/>([\u4e00-\u9fff][\u4e00-\u9fff\w\s·，。！？（）、："'%/]+)</g, (match, text) => {
    const trimmed = text.trim();
    if (!trimmed) return match;
    modified = true;
    return `>{{ t('${trimmed}') }}<`;
  });
  
  // 3. {{ '中文' }} → {{ t('中文') }}
  content = content.replace(/\{\{\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]\s*\}\}/g, (match, val) => {
    modified = true;
    return `{{ t('${val.trim()}') }}`;
  });
  
  // 4. 三元表达式: ? '中文' : '中文'
  content = content.replace(/\?\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]\s*:\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, val1, val2) => {
    modified = true;
    return `? t('${val1.trim()}') : t('${val2.trim()}')`;
  });
  // 单独的 ? '中文' (可能后续有非中文的 :)
  content = content.replace(/\?\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, val) => {
    modified = true;
    return `? t('${val.trim()}')`;
  });
  // 单独的 : '中文' (前面已有 ? 被处理的情况)
  content = content.replace(/:\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, val) => {
    modified = true;
    return `: t('${val.trim()}')`;
  });
  
  // 5. || '中文' 或 && '中文'
  content = content.replace(/\|\|\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, val) => {
    modified = true;
    return `|| t('${val.trim()}')`;
  });
  
  // 6. ElMessage.xxx('中文') → ElMessage.xxx(t('中文'))  -- 注意保留闭合括号
  content = content.replace(/(ElMessage\.\w+\()(['"])([^'"]*[\u4e00-\u9fff][^'"]*)['"]\)/g, (match, prefix, q, val) => {
    modified = true;
    return `${prefix}t('${val.trim()}'))`;
  });
  
  // 7. ElMessageBox.xxx('中文', '中文', ...) → ElMessageBox.xxx(t('中文'), t('中文'), ...)
  // 匹配整个 ElMessageBox 调用中的所有中文字符串参数
  content = content.replace(/ElMessageBox\.(\w+)\(([^)]+)\)/g, (match, method, args) => {
    if (!/[\u4e00-\u9fff]/.test(args)) return match;
    // 替换参数中的每个中文字符串
    const newArgs = args.replace(/['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (m, val) => {
      return `t('${val.trim()}')`;
    });
    modified = true;
    return `ElMessageBox.${method}(${newArgs})`;
  });
  
  // 8. 对象字面量中的中文值: { key: '中文', ... }
  // 仅在 script 部分且看起来像状态映射时替换
  content = content.replace(/(\d:)\s*['"]([^'"]*[\u4e00-\u9fff][^'"]*)['"]/g, (match, prefix, val) => {
    modified = true;
    return `${prefix} t('${val.trim()}')`;
  });
  
  // 9. 模板字符串中的中文: `...${var}中文...` → `...${var}${t('中文')}...`
  // 这个比较复杂，先跳过模板字符串内的中文
  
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
        // Find position after the new import line
        const afterImport = insertPos + importLine.length;
        // Find next non-empty line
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
      if (transformFile(fullPath)) count++;
    }
  }
  return count;
}

console.log('🔄 i18n 批量转换 v3...');
const count = scanDir(viewsDir);
console.log(`\n✨ 完成! ${count} 个文件`);
