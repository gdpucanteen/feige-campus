#!/usr/bin/env bash
# ============================================================
# 肥哥校园 — CI 安全门禁脚本
# 编写: Engineer A
# 日期: 2026-08-28
# 用法: bash scripts/security-gate.sh
# 返回: 0=通过, 1=失败(阻止PR合并)
# ============================================================
set -euo pipefail

# ============================================================
# 【已退役 2026-09-23】V1 已下线，本门禁退役。
#
# 本脚本 11 条规则全部以 server/（V1）为目标树；维护者已拍板删除 V1
# （server/ 已从工作树整体删除，全部历史归档在标签 v1-final-archive），
# 门禁已无对象可查。
# V2 安全审计由 Mimosa 深度扫描承担，最近 seal 见
#   audit-evidence/parallel/agent-b/mimosa-scan/
# V2 侧门禁见 scripts/v2/（接入 .github/workflows/ci-v2.yml）。
#
# 脚本文件保留（历史可查）：.github/workflows/ci.yml 与
# docs/operations/RELEASE-AND-ROLLBACK.md 等处仍引用本路径，故保留此壳
# 打退役说明并以 exit 0 退出；下方原 11 条规则不再执行。
# ============================================================
echo "========================================"
echo "  肥哥校园 CI 安全门禁（V1）—— 已退役"
echo "========================================"
echo "V1 已下线：server/ 已整体删除（历史归档见标签 v1-final-archive）。"
echo "本门禁退役；V2 安全审计由 Mimosa 深度扫描承担，"
echo "最近 seal 见 audit-evidence/parallel/agent-b/mimosa-scan/。"
echo "V2 门禁清单见 scripts/v2/（.github/workflows/ci-v2.yml）。"
exit 0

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
echo -n "🔒 [1/11] 扫描硬编码密钥... "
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
echo -n "📝 [2/11] 扫描 System.out / printStackTrace... "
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
echo -n "🔐 [3/11] 扫描不安全加密算法... "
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
echo -n "📅 [4/11] 扫描 SimpleDateFormat... "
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
# V3-R5修复: 原 bash 正则按 getter 名启发式匹配（getType()/getStatus() 等），
# 但实体字段按 MyBatis-Plus 惯例为包装类型（Integer/Long），
# `entity.getType() != null` 是有意义的判空（防 Mass Assignment 清空列），
# 曾把 AnnouncementServiceImpl 等 13 处合法代码全部误报。改为类型感知检查：
# 解析 receiver 声明类型 → 实体字段 → 仅基本类型判空才报错（解析失败跳过，
# 真·基本类型判空是编译错误，规则 10 的 mvn compile 兜底必拦）。
# 真阳性/假阴性 fixture 回归测试固化在 scripts/__tests__/（V4-R3 T1.3），
# 仅开发期手动运行: node scripts/__tests__/check-primitive-null.spec.mjs —— 门禁不执行。
# ----------------------------------------------------------
echo -n "🔢 [5/11] 扫描基本类型与null比较... "
if node "$SCRIPT_DIR/check-primitive-null.mjs" 2>/dev/null; then
  echo -e "${GREEN}✅ PASS${NC}"
else
  echo -e "${RED}❌ FAIL${NC}"
  echo "   发现基本类型与 null 比较！Java基本类型不能为null。"
  echo "   运行 'node scripts/check-primitive-null.mjs' 查看详细违规。"
  ERRORS=$((ERRORS + 1))
fi

# ----------------------------------------------------------
# 规则 6: SecurityConfig 白名单数量门禁
# Bug #195 — 20+接口排除拦截器
# ----------------------------------------------------------
echo -n "📋 [6/11] 检查 SecurityConfig 白名单数量... "
SECURITY_CONFIG="$SERVER_DIR/feige-web/src/main/java/com/feige/web/config/SecurityConfig.java"
if [ -f "$SECURITY_CONFIG" ]; then
  # 注: `grep -c` 无匹配时输出 "0" 且退出码为 1，若再 `|| echo 0` 会拼出 "0\n0"，
  # 导致后续 [ 整数比较报 "integer expected"（V3-R5顺带修复），改用 `|| true` 保留其自带的 0 输出。
  PERMITALL_COUNT=$(grep -c 'permitAll()' "$SECURITY_CONFIG" 2>/dev/null || true)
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
echo -n "📋 [7/11] 检查 @PublicApi 注解一致性... "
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
echo -n "🔤 [8/11] 检查 API 调用泛型参数... "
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
echo -n "⏱️  [9/11] 检查 @PostMapping 端点是否有 @RateLimit... "
# Bug #43 防御: 无认证的公开写端点必须有 @RateLimit。
# V3-R5顺带修复: 原实现按"文件级 grep 计数"启发式，且因 `grep -c || echo 0` 拼出
# "0\n0" 的整数比较错误，FAIL 分支自引入起从未真正生效（形同死规则）。现改为方法块级检查:
#   同一注解块内 @PublicApi + @PostMapping 且无 @RateLimit → FAIL（公开 POST 是未认证滥用面）。
# 已认证端点（ADMIN/JWT）按各域策略选择性限流（admin-api.md: "状态变更类接口多带 @RateLimit"），
# 不在本门禁强制，避免把 65 处既有端点误判为违规。
# 豁免: PaymentController 支付回调 — 由 PAYMENT_CALLBACK_IP_WHITELIST + 验签保护，
#       回调不可限流（可能丢失支付结果），见 KNOWN-ISSUES-AND-OPS.md 第 3 节。
RATE_LIMIT_MISSING=0
for file in $(grep -rlZ '@PublicApi' --include="*.java" --exclude-dir=target "$SERVER_DIR" 2>/dev/null | tr '\0' '\n'); do
  case "$file" in
    */PaymentController.java) continue ;;
    *) ;;
  esac
  HITS=$(awk '
    /^[[:space:]]*\/\// || /^[[:space:]]*\*/ || /^[[:space:]]*\/\*/ { next }
    /@PublicApi/ { pub=1; next }
    /@PostMapping/ { post=1; next }
    /@(com\.feige\.web\.security\.)?RateLimit/ { rate=1; next }
    /(public|protected|private)[[:space:]].*\(/ {
      if (pub && post && !rate) { print FILENAME " (around line " NR ")"; bad=1 }
      pub=0; post=0; rate=0
    }
    END { if (pub && post && !rate) { print FILENAME " (end of file)"; bad=1 } }
  ' "$file")
  if [ -n "$HITS" ]; then
    echo -e "${RED}❌ FAIL${NC}"
    echo "   $file 有 @PublicApi 的 POST 端点未加 @RateLimit！"
    echo "$HITS" | sed 's/^/     /'
    RATE_LIMIT_MISSING=1
    ERRORS=$((ERRORS + 1))
    break
  fi
done
if [ "$RATE_LIMIT_MISSING" -eq 0 ]; then
  echo -e "${GREEN}✅ PASS${NC}"
fi

# ----------------------------------------------------------
# 规则 10: PII 脱敏门禁
# 敏感字段未脱敏时必须阻断发布
# ----------------------------------------------------------
echo -n "🔐 [10/11] PII 脱敏门禁... "
if node "$SCRIPT_DIR/check-pii-masking.mjs" --strict 2>/dev/null; then
  echo -e "${GREEN}✅ PASS${NC}"
else
  echo -e "${RED}❌ FAIL${NC}"
  echo "   发现未脱敏的 PII 敏感字段，请修复后重新提交。"
  ERRORS=$((ERRORS + 1))
fi

# ----------------------------------------------------------
# 规则 11: 编译门禁
# 编译遗留 — 编译错误必须被拦截
# ----------------------------------------------------------
echo -n "🔨 [11/11] Maven 编译门禁... "
# 原写法 `if ! cd "$SERVER_DIR" && mvn compile …` 里 `!` 只作用在 `cd` 这一条 pipeline 上：
# cd 成功 ⇒ `! cd` 为假 ⇒ `&&` 短路，Maven 根本不跑，分支恒判 PASS。
# 实测（2026-09-21）：在编译真失败的一棵树上，本规则仍打印 ✅ PASS。
# 用子 shell 包整条，既恢复 `!` 对整个 `cd && mvn` 的取反，也不再泄漏 cwd。
if ! (cd "$SERVER_DIR" && mvn compile -B -q -Dmaven.test.skip=true 2>/dev/null); then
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
