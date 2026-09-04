#!/usr/bin/env bash
# ============================================================
# 肥哥校园 — CI 安全门禁脚本
# 编写: Engineer A
# 日期: 2026-08-28
# 用法: bash scripts/security-gate.sh
# 返回: 0=通过, 1=失败(阻止PR合并)
# ============================================================
set -euo pipefail

# 颜色输出
RED='\033[0;31m'
GREEN='\033[0;32m'
YELLOW='\033[1;33m'
NC='\033[0m' # No Color

ERRORS=0
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
SERVER_DIR="$PROJECT_ROOT/server"

echo "========================================"
echo "  肥哥校园 CI 安全门禁检查"
echo "========================================"
echo ""

# ----------------------------------------------------------
# 规则 1: 硬编码密钥扫描
# Bug #197, #204, #207 — 密钥/凭证硬编码
# ----------------------------------------------------------
echo -n "🔒 [1/10] 扫描硬编码密钥... "
if grep -rEn '(secret|password|apikey|app_?secret|hmac.*key)\s*=\s*["'"'"'][a-zA-Z0-9]{16,}["'"'"']' \
  --include="*.java" --include="*.yml" --include="*.properties" \
  --exclude-dir=target --exclude-dir=node_modules --exclude-dir=.git \
  "$SERVER_DIR" 2>/dev/null; then
  echo -e "${RED}❌ FAIL${NC}"
  echo "   发现硬编码密钥！请使用 @Value + 环境变量注入。"
  ERRORS=$((ERRORS + 1))
else
  echo -e "${GREEN}✅ PASS${NC}"
fi

# ----------------------------------------------------------
# 规则 2: System.out / printStackTrace 扫描
# Bug #196 — 安全事件使用System.out.println
# ----------------------------------------------------------
echo -n "📝 [2/10] 扫描 System.out / printStackTrace... "
if grep -rn 'System\.out\.print\|System\.err\.print\|\.printStackTrace()' \
  --include="*.java" --exclude-dir=target \
  "$SERVER_DIR" 2>/dev/null; then
  echo -e "${RED}❌ FAIL${NC}"
  echo "   发现 System.out 或 printStackTrace！请使用 SLF4J 日志。"
  ERRORS=$((ERRORS + 1))
else
  echo -e "${GREEN}✅ PASS${NC}"
fi

# ----------------------------------------------------------
# 规则 3: 不安全加密算法扫描
# Bug #193, #206 — RSA使用ECB模式/PKCS1Padding
# ----------------------------------------------------------
echo -n "🔐 [3/10] 扫描不安全加密算法... "
# 豁免 ZhengfangRsaEncryptor — 正方教务系统强制要求 PKCS1Padding，属第三方协议兼容
if grep -rn 'Cipher\.getInstance("RSA"\)\|PKCS1Padding\|Cipher\.getInstance("AES/ECB"' \
  --include="*.java" --exclude-dir=target \
  "$SERVER_DIR" 2>/dev/null | grep -v 'ZhengfangRsaEncryptor'; then
  echo -e "${RED}❌ FAIL${NC}"
  echo "   发现不安全加密算法！RSA必须用OAEP，AES必须用GCM/CBC+随机IV。"
  echo "   (ZhengfangRsaEncryptor 中的 PKCS1Padding 为正方教务系统协议兼容，已豁免)"
  ERRORS=$((ERRORS + 1))
else
  echo -e "${GREEN}✅ PASS${NC}"
fi

# ----------------------------------------------------------
# 规则 4: SimpleDateFormat 扫描
# Bug #215 — SimpleDateFormat非线程安全
# ----------------------------------------------------------
echo -n "📅 [4/10] 扫描 SimpleDateFormat... "
if grep -rn 'SimpleDateFormat' \
  --include="*.java" --exclude-dir=target \
  "$SERVER_DIR" 2>/dev/null; then
  echo -e "${RED}❌ FAIL${NC}"
  echo "   发现 SimpleDateFormat！请使用 DateTimeFormatter（线程安全）。"
  ERRORS=$((ERRORS + 1))
else
  echo -e "${GREEN}✅ PASS${NC}"
fi

# ----------------------------------------------------------
# 规则 5: int/long/boolean 与 null 比较
# 编译遗留 — Java基本类型不能与null比较
# ----------------------------------------------------------
echo -n "🔢 [5/10] 扫描基本类型与null比较... "
# 检查 getInt() != null, getScores() != null 等基本类型与null的比较
if grep -rn 'get[A-Z].*!= null\|get[A-Z].*== null' \
  --include="*.java" --exclude-dir=target \
  "$SERVER_DIR" 2>/dev/null | \
  grep -iE 'get(ContentState|ContentType|Scores|Status|Type|Num|Count|Score|Level)\(\)\s*(==|!=)\s*null'; then
  echo -e "${RED}❌ FAIL${NC}"
  echo "   发现基本类型(int)与null比较！Java基本类型不能为null。"
  ERRORS=$((ERRORS + 1))
else
  echo -e "${GREEN}✅ PASS${NC}"
fi

# ----------------------------------------------------------
# 规则 6: SecurityConfig 白名单数量门禁
# Bug #195 — 20+接口排除拦截器
# ----------------------------------------------------------
echo -n "📋 [6/10] 检查 SecurityConfig 白名单数量... "
SECURITY_CONFIG="$SERVER_DIR/feige-web/src/main/java/com/feige/web/config/SecurityConfig.java"
if [ -f "$SECURITY_CONFIG" ]; then
  PERMITALL_COUNT=$(grep -c 'permitAll()' "$SECURITY_CONFIG" 2>/dev/null || echo 0)
  if [ "$PERMITALL_COUNT" -gt 10 ]; then
    echo -e "${RED}❌ FAIL${NC}"
    echo "   白名单 permitAll() 数量=$PERMITALL_COUNT 超过 10 个上限！"
    ERRORS=$((ERRORS + 1))
  else
    echo -e "${GREEN}✅ PASS${NC} (数量=$PERMITALL_COUNT)"
  fi
else
  echo -e "${YELLOW}⚠️ SKIP${NC} (SecurityConfig.java 不存在)"
fi

# ----------------------------------------------------------
# 规则 7: @PublicApi 注解与 Security 配置一致性检查
# BUG-J 防御 — 公开接口未标注 @PublicApi 或 permitAll 路径无对应注解
# ----------------------------------------------------------
echo -n "📋 [7/10] 检查 @PublicApi 注解一致性... "
if node "$SCRIPT_DIR/check-public-api.mjs" 2>/dev/null; then
  echo -e "${GREEN}✅ PASS${NC}"
else
  echo -e "${RED}❌ FAIL${NC}"
  echo "   @PublicApi 注解与 SecurityConfig permitAll 不一致！"
  echo "   运行 'node scripts/check-public-api.mjs' 查看详细错误。"
  ERRORS=$((ERRORS + 1))
fi

# ----------------------------------------------------------
# 规则 8: API 调用泛型参数检查
# BUG-H 防御 — request() 调用缺少泛型参数导致返回 unknown
# ----------------------------------------------------------
echo -n "🔤 [8/10] 检查 API 调用泛型参数... "
if node "$SCRIPT_DIR/check-api-types.mjs" 2>/dev/null; then
  echo -e "${GREEN}✅ PASS${NC}"
else
  echo -e "${RED}❌ FAIL${NC}"
  echo "   发现 request() 调用缺少泛型参数（BUG-H）。"
  echo "   运行 'node scripts/check-api-types.mjs' 查看详细违规。"
  ERRORS=$((ERRORS + 1))
fi

# ----------------------------------------------------------
# 规则 9: @PostMapping 端点缺少 @RateLimit
# Bug #43 — RefreshToken无Rate Limit
# ----------------------------------------------------------
echo -n "⏱️  [9/10] 检查 @PostMapping 端点是否有 @RateLimit... "
# 找到所有 @PostMapping 方法的文件
RATE_LIMIT_MISSING=0
for file in $(grep -rl '@PostMapping' --include="*.java" --exclude-dir=target "$SERVER_DIR" 2>/dev/null); do
  # 检查文件中 @PostMapping 是否都有对应的 @RateLimit
  POST_COUNT=$(grep -c '@PostMapping' "$file" 2>/dev/null || echo 0)
  RATE_COUNT=$(grep -c '@RateLimit' "$file" 2>/dev/null || echo 0)
  # 允许 PublicApi 的端点不需要 RateLimit，但至少应该大部分都有
  if [ "$POST_COUNT" -gt 0 ] && [ "$RATE_COUNT" -eq 0 ]; then
    echo -e "${RED}❌ FAIL${NC}"
    echo "   $file 有 @PostMapping 但无 @RateLimit！"
    RATE_LIMIT_MISSING=1
    ERRORS=$((ERRORS + 1))
    break
  fi
done
if [ "$RATE_LIMIT_MISSING" -eq 0 ]; then
  echo -e "${GREEN}✅ PASS${NC}"
fi

# ----------------------------------------------------------
# 规则 10: 编译门禁
# 编译遗留 — 编译错误必须被拦截
# ----------------------------------------------------------
echo -n "🔨 [10/10] Maven 编译门禁... "
if ! cd "$SERVER_DIR" && mvn compile -B -q -Dmaven.test.skip=true 2>/dev/null; then
  echo -e "${RED}❌ FAIL${NC}"
  echo "   Maven 编译失败！请修复编译错误后重新提交。"
  echo "   运行 'mvn compile -B' 查看详细错误。"
  ERRORS=$((ERRORS + 1))
else
  echo -e "${GREEN}✅ PASS${NC}"
fi

# ----------------------------------------------------------
# 汇总结果
# ----------------------------------------------------------
echo ""
echo "========================================"
if [ "$ERRORS" -gt 0 ]; then
  echo -e "${RED}  安全门禁未通过: $ERRORS 个错误${NC}"
  echo "  请修复上述问题后重新提交 PR。"
  echo "========================================"
  exit 1
else
  echo -e "${GREEN}  安全门禁全部通过 ✅${NC}"
  echo "========================================"
  exit 0
fi
