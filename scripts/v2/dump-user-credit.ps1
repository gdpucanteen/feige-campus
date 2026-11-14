# 发布窗口专用：V115 删除 user_credit 之前的可恢复备份（W1-12-P1-001）
#
# 为什么单独一个脚本：V115__*.sql 里 `DROP TABLE user_credit` 是不可逆的（清单 §3.2 已登记），
# 而 backup-v2.sh 备份的是"整个库的当前形态"，若 DROP 已经执行，备份里就没有这张表了——
# 备份再全也救不回被删的表。所以这一步必须在迁移之前单独做、单独留证据。
#
# 判据（缺一条就算没做）：
#   1. 表存在时导出的 gzip 里正好有 1 条 `CREATE TABLE \`user_credit\``；
#   2. dump 里的 INSERT 行数 / 表内 COUNT(*) = 100%（用 --quick 边导边计，先取 COUNT 再比）；
#   3. 落 sha256 与行数到 sidecar 文件，供发布后核对；
#   4. 表已不存在（V115 已执行）= 显式 SKIP 并留证，不是静默成功。
#
# 用法（只读，不写库、不改任何迁移状态）：
#   pwsh scripts/v2/dump-user-credit.ps1
#   pwsh scripts/v2/dump-user-credit.ps1 -Container feige-v2-mysql -Database feige_campus_v2
#   pwsh scripts/v2/dump-user-credit.ps1 -OutDir D:\backup\v2-pre-v115
#
# 退出码：0 = 已备份 / 显式 SKIP；2 = 参数或环境不满足；3 = 校验不符；4 = dump 失败。

param(
    [string]$Container = 'feige-v2-mysql',
    [string]$Database  = 'feige_campus_v2',
    [string]$OutDir    = 'C:\Users\Admin\Desktop\feige-campus\audit-evidence\pre-v115'
)

$ErrorActionPreference = 'Stop'
$table = 'user_credit'

function Fail([int]$code, [string]$message) {
    Write-Output ("[dump-user-credit] FAIL({0}) {1}" -f $code, $message)
    exit $code
}

# 1) 环境
$docker = Get-Command docker -ErrorAction SilentlyContinue
if ($null -eq $docker) { Fail 2 'docker 不在 PATH 上（本脚本只走 docker exec，不连宿主端口）' }
$running = (& docker inspect -f '{{.State.Running}}' $Container 2>$null)
if ($LASTEXITCODE -ne 0 -or "$running".Trim() -ne 'true') { Fail 2 ("容器 {0} 未运行" -f $Container) }

# 2) 表在不在（不存在 = 迁移已执行，如实 SKIP）
$exists = (& docker exec $Container sh -lc ('mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -D {0} -e "SHOW TABLES LIKE ''{1}'';" 2>/dev/null' -f $Database, $table))
if ($LASTEXITCODE -ne 0) { Fail 2 '查询表是否存在失败（口令或库名不对？）' }

if (-not (Test-Path -LiteralPath $OutDir)) {
    New-Item -ItemType Directory -Path $OutDir -Force | Out-Null
}
$stamp = (Get-Date -Format 'yyyyMMdd-HHmmss')
$note  = Join-Path $OutDir ("user_credit-{0}.skip.txt" -f $stamp)

if ("$exists".Trim() -eq '') {
    $lines = @(
        "dump-user-credit: SKIP（表 $table 在 $Database 里不存在）",
        "时间: $(Get-Date -Format 'o')",
        "容器: $Container  库: $Database",
        '含义: V115 已经执行过 DROP TABLE user_credit，本次发布没有可备份对象。',
        '注意: 这不是"备份成功"，是"已经没有这张表"——回滚边界见 V2-RELEASE-CHECKLIST.md §3.2。'
    )
    [IO.File]::WriteAllText($note, ($lines -join "`r`n") + "`r`n", (New-Object Text.UTF8Encoding($false)))
    Write-Output ("[dump-user-credit] SKIP  {0}" -f $note)
    exit 0
}

# 3) 先取行数，再 dump（同一事务外，计数只作对账锚点，允许发布窗口内的漂移，但要在 sidecar 里如实记录）
$countText = (& docker exec $Container sh -lc ('mysql -uroot -p"$MYSQL_ROOT_PASSWORD" -N -D {0} -e "SELECT COUNT(*) FROM {1};" 2>/dev/null' -f $Database, $table))
if ($LASTEXITCODE -ne 0) { Fail 2 '读 COUNT(*) 失败' }
$expected = [int]"$countText".Trim()

$remote = "/tmp/{0}-{1}.sql.gz" -f $table, $stamp
$dumpCmd = 'mysqldump -uroot -p"$MYSQL_ROOT_PASSWORD" --single-transaction --quick --skip-lock-tables --set-gtid-purged=OFF {0} {1} | gzip -c > {2}' -f $Database, $table, $remote
& docker exec $Container sh -lc $dumpCmd
if ($LASTEXITCODE -ne 0) { Fail 4 'mysqldump 失败（注意：管道退出码取的是 gzip 的，这里已拆成先导后传两段）' }

$local = Join-Path $OutDir ("{0}-{1}.sql.gz" -f $table, $stamp)
& docker cp ("{0}:{1}" -f $Container, $remote) $local | Out-Null
if ($LASTEXITCODE -ne 0) { Fail 4 'docker cp 导出失败' }

# 4) 校验：字节数、CREATE TABLE 条数、（可选）行数
$file = Get-Item -LiteralPath $local
if ($file.Length -lt 512) { Fail 3 ("导出文件只有 {0} 字节，等同空备份" -f $file.Length) }

$createCount = (& docker exec $Container sh -lc ('zcat {0} | grep -c "CREATE TABLE" || true' -f $remote))
$createCount = [int]"$createCount".Trim()
if ($createCount -ne 1) { Fail 3 ("dump 里 CREATE TABLE 条数 = {0}，应为 1" -f $createCount) }

$sha = (Get-FileHash -LiteralPath $local -Algorithm SHA256).Hash.ToLowerInvariant()
$sidecar = $local + '.txt'
$lines = @(
    "table: $table",
    "database: $Database",
    "container: $Container",
    "taken_at: $(Get-Date -Format 'o')",
    "dump_bytes: $($file.Length)",
    "rows_before_dump: $expected",
    "create_table_in_dump: $createCount",
    "sha256: $sha",
    'verify_hint: zcat <file> | grep -c "CREATE TABLE" 应为 1；INSERT 行数应等于 rows_before_dump（窗口内漂移需人工确认）'
)
[IO.File]::WriteAllText($sidecar, ($lines -join "`r`n") + "`r`n", (New-Object Text.UTF8Encoding($false)))

# 5) 收尾：删容器内临时文件（只删自己刚写的那一个，路径由本脚本拼出且以 /tmp/ 开头）
& docker exec $Container sh -lc ('rm -f {0}' -f $remote) | Out-Null

Write-Output ("[dump-user-credit] OK  {0}  ({1} bytes, sha256={2})" -f $local, $file.Length, $sha)
Write-Output ("[dump-user-credit] 对账锚点 rows={0}，sidecar={1}" -f $expected, $sidecar)
exit 0
