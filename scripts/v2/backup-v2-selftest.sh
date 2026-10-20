#!/bin/sh
# =====================================================================================
# backup-v2-selftest.sh —— backup-v2.sh 的失败语义回归测试（POSIX sh，无 Docker）
#
# 为什么存在：2026-10-20 R-04 整改把 backup-v2.sh 的"上传失败"从"rclone 退出码 5 直接
# 中止、无 manifest"改为 `UPLOAD_STATE=failed` + 写 manifest + exit 3；mismatch/skipped
# 也各自 exit 3。这些分支只有在上传层出错时才走到，平时没有机器判据，回归一次就可能
# 退回"三不像现场"。本脚本用**临时 PATH 命令桩**（mysql/mysqldump/gzip/rclone/curl）
# 在无 Docker、无真 MySQL、无对象存储的 runner 上真实执行 scripts/v2/backup-v2.sh：
#
#   1) success     : 上传+回读一致  -> exit 0，manifest upload_state=ok
#   2) upload-fail : rclone copyto 失败（桩故意退出 5，模拟真 rclone 临时错误）
#                    -> exit 3（不得是 5），manifest upload_state=failed，日志含"不计为可用备份"
#   3) mismatch    : 上传成功但回读 sha/bytes 不符 -> exit 3，upload_state=mismatch
#   4) skipped     : OBJECT_STORAGE_URI 空 -> exit 3，upload_state=skipped
#
# 四种失败/成功路径都额外断言：**不推送 last_success 指标**（除 ok 外；
# 本测试不配置 PUSH_GATEWAY_URL，并用 curl 桩留 marker 证明没被调用）。
#
# 约束：不修改 backup-v2.sh；只依赖 POSIX sh + coreutils（CI ubuntu-latest 自带）。
# 用法：sh scripts/v2/backup-v2-selftest.sh   （失败时退出码 1；全部通过 0）
# =====================================================================================
set -eu

SCRIPT_DIR=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
ROOT=$(CDPATH= cd -- "$SCRIPT_DIR/../.." && pwd)
BACKUP="$ROOT/scripts/v2/backup-v2.sh"

if [ ! -f "$BACKUP" ]; then
    printf 'FATAL: 找不到被测脚本 %s\n' "$BACKUP" >&2
    exit 1
fi

WORK=$(mktemp -d 2>/dev/null || mktemp -d -t backup-selftest)
# 调试/归档用：SELFTEST_KEEP_WORK=1 时保留临时工作目录（含四场景 console.log/manifest），
# 并把路径打印出来；默认仍然清理干净（CI 不设该变量）。
KEEP_WORK="${SELFTEST_KEEP_WORK:-}"
cleanup() {
    if [ -n "$KEEP_WORK" ]; then
        printf '\n[backup-v2-selftest] 保留工作目录：%s\n' "$WORK"
        return 0
    fi
    rm -rf "$WORK"
}
trap cleanup EXIT HUP INT TERM

BIN="$WORK/bin"
mkdir -p "$BIN"

# ---------------------------------------------------------------- 命令桩
# mysql：按 SQL 关键词给桩事实（GTID / binlog 位点 / 基表数 / FLUSH 成功）
cat >"$BIN/mysql" <<'STUB_MYSQL'
#!/bin/sh
case "$*" in
  *"SELECT @@global.gtid_executed"*) printf 'stub-uuid:1-3\n'; exit 0 ;;
  *"SHOW BINARY LOG STATUS"*)        printf 'mysql-bin.000001\t123\n'; exit 0 ;;
  *"SHOW MASTER STATUS"*)            printf 'mysql-bin.000001\t123\n'; exit 0 ;;
  *"FLUSH BINARY LOGS"*)             exit 0 ;;
  *"information_schema.tables"*)     printf '3\n'; exit 0 ;;
esac
exit 0
STUB_MYSQL

# mysqldump：输出 3 条 CREATE TABLE（与 mysql 桩的基表数一致）+ 收尾标记 + GTID_PURGED；
# stderr 保持为空（脚本会 grep access denied / need privilege）。
cat >"$BIN/mysqldump" <<'STUB_MYSQLDUMP'
#!/bin/sh
printf "SET @@GLOBAL.GTID_PURGED='stub-uuid:1-3';\n"
printf 'CREATE TABLE stub_t1 (id BIGINT PRIMARY KEY);\n'
printf 'CREATE TABLE stub_t2 (id BIGINT PRIMARY KEY);\n'
printf 'CREATE TABLE stub_t3 (id BIGINT PRIMARY KEY);\n'
printf -- '-- Dump completed on 2026-10-20\n'
exit 0
STUB_MYSQLDUMP

# gzip：-t 直接成功；-c <file> 原样输出（避免依赖真实压缩实现，sha256 仍用真工具计算）
cat >"$BIN/gzip" <<'STUB_GZIP'
#!/bin/sh
for arg in "$@"; do
  if [ "$arg" = "-t" ]; then exit 0; fi
done
last=""
for arg in "$@"; do last=$arg; done
if [ -n "$last" ] && [ -f "$last" ]; then cat "$last"; fi
exit 0
STUB_GZIP

# rclone：模拟对象存储。RCLONE_STUB_MODE=ok|fail|mismatch；RCLONE_STUB_STATE 为状态目录。
#   copyto SRC DST  —— fail 模式退出 5（模拟 rclone temporary error），其余把 SRC 存进状态目录
#   cat REMOTE      —— mismatch 模式返回错误 sha；ok 模式返回已上传的 sidecar 内容
#   ls REMOTE       —— mismatch 模式返回错误字节数；ok 模式返回真实字节数
cat >"$BIN/rclone" <<'STUB_RCLONE'
#!/bin/sh
mode=${RCLONE_STUB_MODE:-ok}
state=${RCLONE_STUB_STATE:-}
cmd=${1:-}
case "$cmd" in
  copyto)
    src=${2:-}
    dst=${3:-}
    if [ "$mode" = "fail" ]; then
      printf 'stub rclone: simulated transport error (connection refused)\n' >&2
      exit 5
    fi
    base=$(basename -- "$dst")
    mkdir -p "$state/objects"
    cp -- "$src" "$state/objects/$base"
    exit 0
    ;;
  cat)
    remote=${2:-}
    base=$(basename -- "$remote")
    if [ "$mode" = "mismatch" ]; then
      printf '0000000000000000000000000000000000000000000000000000000000000000  %s\n' "$base"
    else
      cat -- "$state/objects/$base"
    fi
    exit 0
    ;;
  ls)
    remote=${2:-}
    base=$(basename -- "$remote")
    if [ "$mode" = "mismatch" ]; then
      printf '999999 %s\n' "$base"
    else
      size=$(wc -c <"$state/objects/$base" | tr -d ' ')
      printf '%s %s\n' "$size" "$base"
    fi
    exit 0
    ;;
esac
exit 0
STUB_RCLONE

# curl：正常路径不应被调用（PUSH_GATEWAY_URL 恒为空）；被调用就留 marker 让断言失败。
cat >"$BIN/curl" <<'STUB_CURL'
#!/bin/sh
if [ -n "${SELFTEST_CURL_MARKER:-}" ]; then
  printf 'curl-called\n' >>"$SELFTEST_CURL_MARKER" 2>/dev/null || true
fi
exit 1
STUB_CURL

chmod +x "$BIN/mysql" "$BIN/mysqldump" "$BIN/gzip" "$BIN/rclone" "$BIN/curl"

# ---------------------------------------------------------------- 断言工具
PASS_COUNT=0
FAIL_COUNT=0
CASE_NAME=""
CASE_RC=0
CASE_DIR=""
CASE_OUT=""
CASE_STATE=""

pass() { PASS_COUNT=$((PASS_COUNT + 1)); printf '  PASS  %s\n' "$*"; }
fail() { FAIL_COUNT=$((FAIL_COUNT + 1)); printf '  FAIL  %s\n' "$*" >&2; }

assert_eq() {
    label=$1
    want=$2
    got=$3
    if [ "$want" = "$got" ]; then
        pass "$label = $got"
    else
        fail "$label: want=[$want] got=[$got]"
    fi
}

assert_contains() {
    label=$1
    needle=$2
    file=$3
    if grep -qF -- "$needle" "$file" 2>/dev/null; then
        pass "$label 含 \"$needle\""
    else
        fail "$label 缺 \"$needle\"（文件 $file）"
    fi
}

assert_not_contains() {
    label=$1
    needle=$2
    file=$3
    if grep -qF -- "$needle" "$file" 2>/dev/null; then
        fail "$label 不应含 \"$needle\"（文件 $file 命中）"
    else
        pass "$label 不含 \"$needle\""
    fi
}

assert_file() {
    label=$1
    path=$2
    if [ -f "$path" ]; then
        pass "$label 存在"
    else
        fail "$label 不存在（$path）"
    fi
}

assert_no_file() {
    label=$1
    path=$2
    if [ -e "$path" ]; then
        fail "$label 不应存在（$path）"
    else
        pass "$label 不存在"
    fi
}

manifest_state() {
    # 从 case 的输出目录取唯一 manifest 的 upload_state（没有 manifest 则输出 <no-manifest>）
    manifest=$(ls "$CASE_OUT"/manifest-*.json 2>/dev/null | head -n 1 || true)
    if [ -z "$manifest" ]; then
        printf '<no-manifest>\n'
        return 0
    fi
    sed -n 's/.*"upload_state": *"\([^"]*\)".*/\1/p' "$manifest"
}

# ---------------------------------------------------------------- 场景执行
# run_case <名字> <rclone 模式> <OBJECT_STORAGE_URI>
run_case() {
    CASE_NAME=$1
    rclone_mode=$2
    uri=$3
    CASE_DIR="$WORK/case-$CASE_NAME"
    CASE_OUT="$CASE_DIR/backup/v2"
    CASE_STATE="$CASE_DIR/state"
    mkdir -p "$CASE_DIR/backup" "$CASE_STATE"

    CASE_RC=0
    (
        export PATH="$BIN:$PATH"
        export MYSQL_HOST=stub-mysql
        export MYSQL_PORT=3306
        export MYSQL_DATABASE=feige_campus_v2
        export MYSQL_USER=feige_v2_backup
        export MYSQL_PWD=stub-password
        export BACKUP_ROOT="$CASE_DIR/backup"
        export OBJECT_STORAGE_URI="$uri"
        export OBJECT_STORAGE_TOOL=rclone
        export RCLONE_STUB_MODE="$rclone_mode"
        export RCLONE_STUB_STATE="$CASE_STATE"
        export SELFTEST_CURL_MARKER="$CASE_STATE/curl-called.txt"
        export PUSH_GATEWAY_URL=""
        sh "$BACKUP"
    ) >"$CASE_DIR/console.log" 2>&1 || CASE_RC=$?

    printf '\n[selftest] 场景 %s（rclone=%s, uri="%s"）-> exit=%s\n' \
        "$CASE_NAME" "$rclone_mode" "$uri" "$CASE_RC"
}

echo "============================================================"
echo " backup-v2.sh 失败语义回归（POSIX sh 命令桩）"
echo " 被测：$BACKUP"
echo " 工作目录：$WORK"
echo "============================================================"

# ---- 场景 1：成功（上传 + 回读一致） ----
run_case success ok "s3://stub-bucket/drill/"
assert_eq "success 退出码" "0" "$CASE_RC"
assert_contains "success 日志" "已上传" "$CASE_DIR/console.log"
assert_contains "success 日志" "结果：OK" "$CASE_DIR/console.log"
assert_file "success 本地产物" "$CASE_OUT/full-"*.sql.gz
assert_file "success manifest" "$CASE_OUT/manifest-"*.json
assert_eq "success manifest upload_state" "ok" "$(manifest_state)"
assert_no_file "success curl 未被调用" "$CASE_STATE/curl-called.txt"

# ---- 场景 2：上传失败（桩 rclone copyto 退出 5 → 脚本必须收敛为 failed + exit 3） ----
run_case upload-fail fail "s3://stub-bucket/drill/"
assert_eq "upload-fail 退出码（不得继承 5）" "3" "$CASE_RC"
assert_contains "upload-fail 日志" "上传到对象存储失败" "$CASE_DIR/console.log"
assert_contains "upload-fail 日志" "不计为可用备份" "$CASE_DIR/console.log"
assert_contains "upload-fail 日志" "不推 last_success 指标" "$CASE_DIR/console.log"
assert_not_contains "upload-fail 日志" "结果：OK" "$CASE_DIR/console.log"
assert_file "upload-fail 本地产物保留" "$CASE_OUT/full-"*.sql.gz
assert_file "upload-fail 仍写 manifest" "$CASE_OUT/manifest-"*.json
assert_eq "upload-fail manifest upload_state" "failed" "$(manifest_state)"
assert_no_file "upload-fail curl 未被调用" "$CASE_STATE/curl-called.txt"

# ---- 场景 3：上传成功但读回 mismatch ----
run_case mismatch mismatch "s3://stub-bucket/drill/"
assert_eq "mismatch 退出码" "3" "$CASE_RC"
assert_contains "mismatch 日志" "读回比对不符" "$CASE_DIR/console.log"
assert_contains "mismatch 日志" "不计为可用备份" "$CASE_DIR/console.log"
assert_not_contains "mismatch 日志" "结果：OK" "$CASE_DIR/console.log"
assert_file "mismatch 本地产物保留" "$CASE_OUT/full-"*.sql.gz
assert_eq "mismatch manifest upload_state" "mismatch" "$(manifest_state)"
assert_no_file "mismatch curl 未被调用" "$CASE_STATE/curl-called.txt"

# ---- 场景 4：未配置对象存储（skipped） ----
run_case skipped ok ""
assert_eq "skipped 退出码" "3" "$CASE_RC"
assert_contains "skipped 日志" "未上传跨故障域" "$CASE_DIR/console.log"
assert_contains "skipped 日志" "不计为可用备份" "$CASE_DIR/console.log"
assert_not_contains "skipped 日志" "结果：OK" "$CASE_DIR/console.log"
assert_file "skipped 本地产物" "$CASE_OUT/full-"*.sql.gz
assert_eq "skipped manifest upload_state" "skipped" "$(manifest_state)"
assert_no_file "skipped curl 未被调用" "$CASE_STATE/curl-called.txt"

# ---------------------------------------------------------------- 汇总
echo
echo "============================================================"
echo "[backup-v2-selftest] 断言：PASS=$PASS_COUNT FAIL=$FAIL_COUNT（场景 4 个）"
echo "============================================================"
if [ "$FAIL_COUNT" -ne 0 ]; then
    echo "[backup-v2-selftest] 失败：$FAIL_COUNT 条断言未通过" >&2
    exit 1
fi
echo "[backup-v2-selftest] 通过：success=ok / upload-fail=failed+exit3 / mismatch=exit3 / skipped=exit3"
exit 0
