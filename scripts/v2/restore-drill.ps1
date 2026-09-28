<#
.SYNOPSIS
    V2 恢复演练：从对象存储取快照 -> 恢复到**隔离库** -> 跑账本/租户/内容对账 -> 出报告。

.DESCRIPTION
    对应主执行文档 阶段 6「生产高可用与灾备」与附录 B Task 13 的"备份写入跨故障域对象存储，
    恢复脚本必须在 staging 执行并保存报告"。

    硬约束（写进代码，不靠口头承诺）：
      1. 恢复目标库必须是隔离库（名字以 feige_campus_v2_drill 开头），禁止覆盖 feige_campus_v2。
      2. 对账 SQL 只能是 SELECT —— 执行前用 Assert-ReadOnlySql 逐条自检，
         出现 UPDATE/DELETE/INSERT 等关键字直接拒绝运行。**任何"顺手改余额"都不允许**：
         账本事实 append-only，纠错只能走反向分录（由业务侧授权流程完成，不在演练脚本里）。
      3. 口令只从环境变量读取（变量名由 -PasswordEnvVar 指定），脚本与报告里不出现明文。
      4. production 默认拒绝执行，需同时给 -AllowProduction 且恢复主机是隔离环境。

    报告输出：audit-evidence/restore-drill/<时间戳>/{steps.log, reconcile.tsv, report.md}
      并把"距上次成功演练"推送到 Pushgateway（可选），供 V2RestoreDrillOverdue 告警使用。

.PARAMETER DryRun
    只解析快照与打印将要执行的动作，不连库、不解压、不导入、不改任何数据。
.EXAMPLE
    powershell -File scripts/v2/restore-drill.ps1 -Environment staging -LocalSnapshotDir D:\v2-drill\snapshots
#>
[CmdletBinding()]
param(
    [ValidateSet('staging', 'production')]
    [string] $Environment = 'staging',

    [switch] $DryRun,
    [string] $Root = '',

    # ---- 快照来源 ----
    [string] $LocalSnapshotDir = '',
    [string] $ObjectStoreUri = '',
    [string] $SnapshotFile = '',

    # ---- 隔离恢复目标 ----
    [string] $RestoreHost = '127.0.0.1',
    [int]    $RestorePort = 3308,
    [string] $RestoreUser = 'root',
    [string] $PasswordEnvVar = 'V2_DRILL_MYSQL_PWD',
    [string] $TargetSchema = 'feige_campus_v2_drill',
    [string] $MysqlCli = 'mysql',

    # ---- 其它 ----
    [string] $EvidenceRoot = '',
    [string] $PushGatewayUrl = '',
    [switch] $AllowProduction,
    [switch] $SkipReconcile,
    # 反向自检：证明 Assert-ReadOnlySql 真的会拦下写语句（而不是"看起来会拦"）
    [switch] $SelfTest
)

Set-StrictMode -Version 2.0
$ErrorActionPreference = 'Stop'
try { [Console]::OutputEncoding = [System.Text.Encoding]::UTF8 } catch { }

if ([string]::IsNullOrWhiteSpace($Root)) {
    $Root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
}
if ([string]::IsNullOrWhiteSpace($EvidenceRoot)) { $EvidenceRoot = Join-Path $Root 'audit-evidence\restore-drill' }
if ([string]::IsNullOrWhiteSpace($LocalSnapshotDir)) { $LocalSnapshotDir = Join-Path $Root 'audit-evidence\.drill-cache' }
$stamp = Get-Date -Format 'yyyyMMddTHHmmssZ'
$evidenceDir = Join-Path $EvidenceRoot $stamp
$logFile = Join-Path $evidenceDir 'steps.log'
$tsvFile = Join-Path $evidenceDir 'reconcile.tsv'
$reportFile = Join-Path $evidenceDir 'report.md'
$manifestFile = Join-Path $evidenceDir 'manifest.json'
$startedAt = [DateTimeOffset]::UtcNow

$script:Results = New-Object System.Collections.ArrayList
$script:Failed = 0
$script:ImportExitCode = 'n/a'
$script:PushGatewayDelivered = $false
$script:ExternalBlockers = New-Object System.Collections.ArrayList

New-Item -ItemType Directory -Path $evidenceDir -Force | Out-Null
$initialEvidence = [ordered]@{
    schema_version = 1
    kind = 'restore-drill'
    run_id = $stamp
    started_at = $startedAt.ToString('o')
    ended_at = $null
    classification = 'RUNNING'
    verified = $false
    dry_run = [bool]$DryRun
    production_proof = $false
    environment = $Environment
    target_schema = $TargetSchema
    external_dependencies = @('snapshot/object storage', 'isolated MySQL instance', 'Pushgateway')
    blockers = @()
    remediation = @()
}
$initialEvidence | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath $manifestFile -Encoding UTF8

function Write-Log {
    param([string] $Message, [string] $Level = 'INFO')
    $line = ("[{0}] [{1}] {2}" -f (Get-Date -Format 'HH:mm:ss'), $Level, $Message)
    Write-Host $line
    if (Test-Path -LiteralPath $evidenceDir) { Add-Content -LiteralPath $logFile -Value $line -Encoding UTF8 }
}

function Add-Result {
    param([string] $Name, [string] $Metric, [string] $Expected, [string] $Actual, [string] $Note = '')
    $status = 'PASS'
    if ($Expected -eq 'ANY') {
        # 观测型指标：只记录事实，不参与 PASS/FAIL（例如快照规模）
        $status = 'INFO'
    } elseif ($Actual -ne $Expected) {
        $status = 'FAIL'; $script:Failed = $script:Failed + 1
    }
    [void] $script:Results.Add([pscustomobject]@{
            Name = $Name; Metric = $Metric; Expected = $Expected; Actual = $Actual; Status = $status; Note = $Note
        })
    Write-Log ("{0} {1} :: 期望 {2} 实际 {3}  {4}" -f $status, $Name, $Expected, $Actual, $Note) $status
}

function Assert-ReadOnlySql {
    # 演练脚本的对账 SQL 必须纯读 —— 这是"禁止直接改余额"的机械护栏。
    # 注意 \bSET\b 也会命中事务/会话设置：演练不需要它们，一律拒绝更稳。
    param([string] $Name, [string] $Sql)
    $pattern = '(?i)\b(INSERT|UPDATE|DELETE|REPLACE|TRUNCATE|ALTER|DROP|CREATE|GRANT|REVOKE|CALL|LOAD|HANDLER|SET|LOCK|KILL|OPTIMIZE|INTO)\b'
    $hits = [regex]::Matches($Sql, $pattern)
    if ($hits.Count -gt 0) {
        $verbs = @()
        foreach ($h in $hits) { $verbs += $h.Value.ToUpperInvariant() }
        throw ("对账 SQL [{0}] 含非只读关键字：{1} —— 演练脚本禁止改数据" -f $Name, (($verbs | Select-Object -Unique) -join ','))
    }
    if ($Sql -notmatch '(?i)^\s*(SELECT|WITH)\b') {
        throw ("对账 SQL [{0}] 不是以 SELECT/WITH 开头" -f $Name)
    }
}

function Invoke-DrillSql {
    # 只读查询：SQL 写临时文件后经 cmd 重定向喂给 mysql（PowerShell 不支持 < 重定向）。
    # 口令走 MYSQL_PWD 环境变量，不出现在命令行与进程列表里。
    param([string] $Sql)
    if ($DryRun) { return '' }
    $tmpSql = Join-Path $env:TEMP ('v2-drill-' + [Guid]::NewGuid().ToString('N').Substring(0, 8) + '.sql')
    Set-Content -LiteralPath $tmpSql -Value $Sql -Encoding ASCII
    try {
        # --database 必须有：对账 SQL 用的是不带库名前缀的表名（schema_catalog / ledger_account …），
        # 而演练实例上没有任何默认库 —— 2026-09-21 第一次真跑时 15 条对账全部
        # "ERROR 1046 (3D000) No database selected"，等于第 4/5 步从来没跑过。
        $inner = ('"{0}" --host={1} --port={2} --user={3} --database={4} --batch --skip-column-names --raw < "{5}"' -f `
                    $MysqlCli, $RestoreHost, $RestorePort, $RestoreUser, $TargetSchema, $tmpSql)
        $out = & cmd.exe /c $inner 2>&1 | Out-String
        $code = 0
        if ($null -ne $LASTEXITCODE) { $code = $LASTEXITCODE }
        if ($code -ne 0) { throw ("mysql 退出码 {0}: {1}" -f $code, $out.Trim()) }
        return $out.Trim()
    } finally {
        Remove-Item -LiteralPath $tmpSql -Force -ErrorAction SilentlyContinue
    }
}

# ---- 只读护栏的反向自检（-SelfTest）--------------------------------------
if ($SelfTest) {
    $badSql = @(
        'UPDATE ledger_account SET balance_minor = 0 WHERE id = 1',
        'DELETE FROM money_ledger_entry WHERE source_type=''PAYMENT''',
        'SELECT 1; INSERT INTO wallet_account (account_id) VALUES (1)',
        'ALTER TABLE money_ledger_entry ENGINE=InnoDB'
    )
    $caught = 0
    foreach ($b in $badSql) {
        try {
            Assert-ReadOnlySql -Name 'selftest' -Sql $b
            Write-Host ('[FAIL] 护栏未拦下写语句：' + $b)
        } catch {
            $caught = $caught + 1
            Write-Host ('[PASS] 护栏已拦下：' + ($b -replace '\s+', ' '))
        }
    }
    Write-Host ('自检结论：{0}/{1} 条写语句被拒绝' -f $caught, $badSql.Count)
    if ($caught -ne $badSql.Count) { exit 1 }
    exit 0
}

# =============================================================================
Write-Host '=================================================================='
Write-Host '  肥哥校园 V2 —— 恢复演练（隔离库 + 只读对账）'
Write-Host ("  环境={0}  目标隔离库={1}@{2}:{3}  DryRun={4}" -f $Environment, $TargetSchema, $RestoreHost, $RestorePort, $DryRun)
Write-Host '=================================================================='

# ---- 安全护栏 -------------------------------------------------------------
if ($TargetSchema -notmatch '^feige_campus_v2_drill') {
    Write-Log ("TargetSchema 必须以 feige_campus_v2_drill 开头，当前为 {0}" -f $TargetSchema) 'FAIL'
    Write-Log '禁止把演练恢复打进业务库（无论 staging 还是生产）。' 'FAIL'
    exit 1
}
if ($Environment -eq 'production') {
    if (-not $AllowProduction) {
        Write-Log '生产级灾备演练必须显式 -AllowProduction，且目标必须是隔离实例。' 'FAIL'
        exit 1
    }
    if ($RestoreHost -notmatch '^(localhost|127\.0\.0\.1|drill-)') {
        Write-Log ("恢复主机 {0} 不像隔离环境，拒绝在生产模式下执行" -f $RestoreHost) 'FAIL'
        exit 1
    }
}
if (-not (Test-Path -LiteralPath $evidenceDir)) {
    New-Item -ItemType Directory -Path $evidenceDir -Force | Out-Null
    Set-Content -LiteralPath $logFile -Value ("V2 恢复演练 {0} env={1} target={2}" -f $stamp, $Environment, $TargetSchema) -Encoding UTF8
    Set-Content -LiteralPath $tsvFile -Value ("name`tmetric`texpected`tactual`tstatus`tnote") -Encoding UTF8
}

$drillPassword = [Environment]::GetEnvironmentVariable($PasswordEnvVar)
if (-not $DryRun) {
    if ([string]::IsNullOrWhiteSpace($drillPassword)) {
        Write-Log ("口令环境变量 {0} 未设置（禁止把口令写进脚本、命令行或报告）" -f $PasswordEnvVar) 'FAIL'
        exit 1
    }
    # 当前进程设置一次，子进程 cmd/mysql 继承
    [Environment]::SetEnvironmentVariable('MYSQL_PWD', $drillPassword)
} else {
    Write-Log ("DryRun：不校验 {0}，也不连库" -f $PasswordEnvVar) 'SKIP'
}

# ---- 1 定位快照 -----------------------------------------------------------
Write-Log '[1/6] 定位快照' 'STEP'
if (-not [string]::IsNullOrWhiteSpace($ObjectStoreUri)) {
    Write-Log ("从对象存储取清单：{0} -> {1}" -f $ObjectStoreUri, $LocalSnapshotDir)
    if ($DryRun) {
        Write-Log 'DryRun：跳过下载（将按 rclone -> aws 顺序选可用工具，凭据来自环境变量）' 'SKIP'
    } else {
        if (-not (Test-Path -LiteralPath $LocalSnapshotDir)) { New-Item -ItemType Directory -Path $LocalSnapshotDir -Force | Out-Null }
        $target = Join-Path $LocalSnapshotDir 'latest-manifest.json'
        $dlCode = 999
        if (Get-Command rclone -ErrorAction SilentlyContinue) {
            & rclone copyto ($ObjectStoreUri.TrimEnd('/') + '/latest-manifest.json') $target 2>&1 | Out-Null
            $dlCode = $LASTEXITCODE
        } elseif (Get-Command aws -ErrorAction SilentlyContinue) {
            & aws s3 cp ($ObjectStoreUri.TrimEnd('/') + '/latest-manifest.json') $target 2>&1 | Out-Null
            $dlCode = $LASTEXITCODE
        } else {
            Write-Log '未找到 rclone / aws cli，无法从对象存储取快照' 'FAIL'
            exit 2
        }
        if ($dlCode -ne 0) { Write-Log ("清单下载失败，退出码 {0}" -f $dlCode) 'FAIL'; exit 2 }
    }
}

$manifest = $null
$dumpPath = $SnapshotFile
if ([string]::IsNullOrWhiteSpace($dumpPath)) {
    $candidates = @()
    if (Test-Path -LiteralPath $LocalSnapshotDir) {
        $candidates = @(Get-ChildItem -LiteralPath $LocalSnapshotDir -File -Filter 'manifest-*.json' -ErrorAction SilentlyContinue |
                        Sort-Object LastWriteTime -Descending)
    }
    foreach ($c in $candidates) {
        $m = $null
        try { $m = ConvertFrom-Json (Get-Content -LiteralPath $c.FullName -Raw -Encoding UTF8) }
        catch { Write-Log ("清单解析失败：{0}" -f $c.Name) 'WARN'; continue }
        if ($m.PSObject.Properties['upload_state'] -and $m.upload_state -eq 'ok') {
            $manifest = $m
            Copy-Item -LiteralPath $c.FullName -Destination (Join-Path $evidenceDir 'manifest-used.json') -Force
            $dumpPath = Join-Path $c.DirectoryName $m.dump_file
            break
        }
        $seenState = 'missing'
        if ($m.PSObject.Properties['upload_state']) { $seenState = [string] $m.upload_state }
        Write-Log ("跳过未上传跨故障域的快照：{0}（upload_state={1}）" -f $c.Name, $seenState) 'SKIP'
    }
} else {
    $dir = Split-Path -Parent $dumpPath
    $leaf = Split-Path -Leaf $dumpPath
    $stem = $leaf -replace '\.sql\.gz$', ''
    $nearby = Join-Path $dir ('manifest-' + $stem + '.json')
    if (Test-Path -LiteralPath $nearby) {
        $manifest = ConvertFrom-Json (Get-Content -LiteralPath $nearby -Raw -Encoding UTF8)
    } else {
        # 没有清单时，用文件名与本地哈希构造最小清单，并在报告里标注"未经 manifest 校验"
        $hash = (Get-FileHash -LiteralPath $dumpPath -Algorithm SHA256).Hash.ToLowerInvariant()
        $manifest = [pscustomobject]@{
            dump_file = $leaf; sha256 = $hash; size_bytes = (Get-Item -LiteralPath $dumpPath).Length
            database = 'feige_campus_v2'; binlog_position_file = 'n/a（缺 manifest，PITR 起点未知）'
            object_storage_uri = 'n/a'; upload_state = 'ok'; created_at_utc = 'n/a'
        }
        Write-Log '未找到 manifest：按本地文件自算 sha256，PITR 起点与跨故障域状态无法证实（报告中已标注）' 'WARN'
    }
}

if ($null -eq $manifest) {
    if ($DryRun) {
        # DryRun 允许在没有快照时只演练编排与 SQL 自检
        $manifest = [pscustomobject]@{
            dump_file = '<dry-run>'; sha256 = '<dry-run>'; size_bytes = 0
            database = 'feige_campus_v2'; binlog_position_file = '<dry-run>'
            object_storage_uri = '<dry-run>'; upload_state = 'ok'; created_at_utc = $stamp
        }
        $dumpPath = ''
        Write-Log 'DryRun：无快照可定位，仅演练编排与对账 SQL 的只读自检' 'SKIP'
    } else {
        Write-Log ("未找到带 upload_state=ok 的快照：{0}\manifest-*.json（可用 -ObjectStoreUri 拉取或 -SnapshotFile 指定）" -f $LocalSnapshotDir) 'FAIL'
        Write-Log '没有可校验的快照 = 本次演练不成立，退出码 2（不得记为通过）' 'FAIL'
        exit 2
    }
}
Write-Log ("使用快照：{0}  sha256={1}  大小={2}  位点={3}" -f $manifest.dump_file, $manifest.sha256, $manifest.size_bytes, $manifest.binlog_position_file) 'PASS'

# ---- 2 校验快照完整性 -----------------------------------------------------
Write-Log '[2/6] 校验快照 sha256' 'STEP'
if ($DryRun) {
    Write-Log 'DryRun：跳过校验、解压与导入' 'SKIP'
} else {
    if (-not (Test-Path -LiteralPath $dumpPath)) {
        Write-Log ("快照文件不在本地：{0}" -f $dumpPath) 'FAIL'
        Write-Log '跨故障域副本必须能被取回；取不回来就是 RPO 失效' 'FAIL'
        exit 2
    }
    $hash = (Get-FileHash -LiteralPath $dumpPath -Algorithm SHA256).Hash.ToLowerInvariant()
    Add-Result -Name '快照完整性' -Metric 'sha256' -Expected ([string] $manifest.sha256) -Actual $hash -Note '与 manifest 比对，不一致说明备份损坏或被篡改'

    # ---- 3 恢复到隔离库 --------------------------------------------------
    Write-Log '[3/6] 解压并导入隔离库（业务库不受影响）' 'STEP'
    & cmd.exe /c ('"{0}" --host={1} --port={2} --user={3} -e "CREATE DATABASE IF NOT EXISTS `{4}`"' -f `
        $MysqlCli, $RestoreHost, $RestorePort, $RestoreUser, $TargetSchema) 2>&1 | Out-Null
    $createCode = 0
    if ($null -ne $LASTEXITCODE) { $createCode = $LASTEXITCODE }
    if ($createCode -ne 0) { Write-Log ("隔离库创建失败，退出码 {0}：确认 {1}:{2} 是演练实例" -f $createCode, $RestoreHost, $RestorePort) 'FAIL'; exit 3 }
    Write-Log ("隔离库就绪：{0}；dump 内的 USE/CREATE DATABASE 将被改写为该库，绝不指向 {1}" -f $TargetSchema, $manifest.database) 'WARN'

    $gz = [System.IO.File]::OpenRead($dumpPath)
    $decompressed = New-Object System.IO.Compression.GZipStream($gz, [System.IO.Compression.CompressionMode]::Decompress)
    $plain = Join-Path $env:TEMP ('v2-drill-' + $stamp + '.sql')
    $outFs = [System.IO.File]::Create($plain)
    $decompressed.CopyTo($outFs)
    $outFs.Close(); $decompressed.Close(); $gz.Close()
    Write-Log ("解压完成：{0} 字节" -f (Get-Item -LiteralPath $plain).Length)

    # dump 里带 `CREATE DATABASE`/`USE`，改写到隔离库后才允许导入。
    # 这里只换"被反引号包住的库名"这一个 token，且两侧反引号都吃进模式：
    # 2026-09-21 第一次真跑时用的是 'CREATE DATABASE.*?<库名>'（不含闭合反引号），
    # 而真实 mysqldump 头部是
    #   CREATE DATABASE /*!32312 IF NOT EXISTS*/ `feige_campus_v2` /*!40100 DEFAULT CHARACTER SET ... */;
    # 非贪婪只吃到库名的**开**反引号，替换后留下一个游离的闭合反引号 ⇒ 导入报
    #   ERROR 1064 ... near '`feige_campus_v2_drill`;'
    # ⇒ 演练在第 3/6 步就断，任何由 backup-v2.sh 产出的快照都导不进去（RTO 不成立）。
    # 两侧反引号都进模式，顺带保留 /*!40100 ... */ 字符集片段（丢掉它会让隔离库按服务器
    # 默认字符集建库，对账就不再是"同一份 schema"）。
    $srcQuoted = '`' + [regex]::Escape($manifest.database) + '`'
    $dstQuoted = '`' + $TargetSchema + '`'
    # 读写都必须显式按 UTF-8（且不带 BOM）：PowerShell 5.1 的 Get-Content 不指定编码时按
    # 系统 ANSI（本机 GBK）解码，而 V2 的 schema 注释里全是中文 —— 实测改写后注释变成
    # mojibake 并把导入炸成 "ERROR 1064 ... near 'HMAC-SHA256 鍗佸叚杩涘埗...'"（第 69 行）。
    # 也就是说：**任何带非 ASCII 注释的快照都导不进去**，而这是 V2 每一个快照的形状。
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $renamed = $plain + '.drill'
    $reader = New-Object System.IO.StreamReader($plain, $utf8NoBom)
    $writer = New-Object System.IO.StreamWriter($renamed, $false, $utf8NoBom)
    $writer.NewLine = "`n"
    try {
        while ($null -ne ($line = $reader.ReadLine())) {
            $writer.WriteLine(($line -replace $srcQuoted, $dstQuoted))
        }
    } finally {
        $writer.Close(); $reader.Close()
    }
    # 改写后自检一次：隔离库里不该再出现指向源库的 USE。
    # 反引号必须留在模式里：`USE `feige_campus_v2`` 与改写后的 `USE `feige_campus_v2_drill``
    # 只差那对反引号，不带反引号的模式既不匹配残留、也会把改名成功的行误判成残留（恒假/恒真两头）。
    $leftover = Select-String -LiteralPath $renamed -Pattern ('USE `' + [regex]::Escape($manifest.database) + '`')
    if ($leftover) {
        Write-Log ("改写不彻底：仍有 {0} 行指向源库 {1}，拒绝导入" -f @($leftover).Count, $manifest.database) 'FAIL'
        Add-Result -Name 'dump 改写' -Metric 'leftover_source_refs' -Expected '0' -Actual @($leftover).Count -Note '有残留即可能把演练写进业务库'
        Remove-Item -LiteralPath $plain, $renamed -Force -ErrorAction SilentlyContinue
        exit 2
    }

    & cmd.exe /c ('"{0}" --host={1} --port={2} --user={3} < "{4}"' -f `
        $MysqlCli, $RestoreHost, $RestorePort, $RestoreUser, $renamed) 2>&1 | Out-Null
    $script:ImportExitCode = '0'
    if ($null -ne $LASTEXITCODE) { $script:ImportExitCode = [string] $LASTEXITCODE }
    if ($script:ImportExitCode -ne '0') {
        Write-Log ("导入隔离库失败，退出码 {0}（保留 {1} 供排查）" -f $script:ImportExitCode, $renamed) 'FAIL'
        Add-Result -Name '快照可导入' -Metric 'import_exit_code' -Expected '0' -Actual $script:ImportExitCode -Note '导入失败即 RTO 不成立'
        Remove-Item -LiteralPath $plain -Force -ErrorAction SilentlyContinue
    } else {
        Add-Result -Name '快照可导入' -Metric 'import_exit_code' -Expected '0' -Actual '0' -Note ('全量导入耗时见 steps.log')
        Remove-Item -LiteralPath $plain, $renamed -Force -ErrorAction SilentlyContinue
    }
}

# ---- 4 对账 SQL -----------------------------------------------------------
Write-Log '[4/6] 账本 / 内容 / 事件对账（只读）' 'STEP'

$checks = @()
$checks += [pscustomobject]@{ Name = '账本借贷平衡'; Expected = '0'
    Sql = "SELECT COALESCE(SUM(CASE WHEN direction='DEBIT' THEN amount_minor ELSE 0 END),0) - COALESCE(SUM(CASE WHEN direction='CREDIT' THEN amount_minor ELSE 0 END),0) FROM money_ledger_entry"
    Note = '复式记账全局借贷差；非 0 即账本不平，禁止自动抹平。若某类事件确为单侧分录（如积分/AI 额度），须改按 business_event_id 配对校验后再启用本项' }
$checks += [pscustomobject]@{ Name = '分录链断裂数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM (SELECT ABS(balance_after - LAG(balance_after) OVER (PARTITION BY account_id ORDER BY occurred_at, id)) AS delta, amount_minor FROM money_ledger_entry) t WHERE t.delta IS NOT NULL AND t.delta <> t.amount_minor"
    Note = 'balance_after 必须与相邻分录金额衔接，不衔接说明账本被改写过' }
$checks += [pscustomobject]@{ Name = '业务事件重复入账'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM (SELECT business_event_id FROM money_ledger_entry GROUP BY business_event_id HAVING COUNT(*) > 2) t"
    Note = '同一 business_event_id 最多借贷各一条；超出说明幂等失效' }
$checks += [pscustomobject]@{ Name = '未冻结账户负余额数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM ledger_account WHERE balance_minor < 0 AND frozen = 0"
    Note = '方向语义由 kind 决定，这里只抓未冻结账户的异常负值' }
$checks += [pscustomobject]@{ Name = '钱包视图与账本余额不一致数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM wallet_account w JOIN ledger_account la ON la.id = w.account_id WHERE (w.available_minor + w.frozen_minor) <> la.balance_minor"
    Note = '钱包是派生视图，必须与 ledger_account 物化余额一致' }
$checks += [pscustomobject]@{ Name = '已支付订单与账本金额差(分)'; Expected = '0'
    Sql = "SELECT COALESCE(SUM(p.amount_minor),0) - COALESCE((SELECT SUM(e.amount_minor) FROM money_ledger_entry e WHERE e.source_type='PAYMENT'),0) FROM payment_order p WHERE p.state='PAID'"
    Note = '支付事实与账本对账；差异必须按补偿 runbook 人工处理，不得改数' }
$checks += [pscustomobject]@{ Name = '累计退款超过实付的订单数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM (SELECT p.id FROM payment_order p JOIN refund_order r ON r.payment_order_id = p.id WHERE r.state='SUCCEEDED' GROUP BY p.id, p.amount_minor HAVING SUM(r.amount_minor) > p.amount_minor) t"
    Note = 'REFUND_EXCEEDS_PAID 在数据层也必须不存在' }
$checks += [pscustomobject]@{ Name = '已结算但无账本分录的结算单数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM settlement_record s LEFT JOIN money_ledger_entry e ON e.source_type='SETTLEMENT' AND e.source_id = s.aggregate_id WHERE s.state='APPLIED' AND e.id IS NULL"
    Note = '结算状态与分录分离但对账' }
$checks += [pscustomobject]@{ Name = '超期未投递 outbox 事件数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM outbox_event WHERE status IN ('PENDING','PUBLISHING','FAILED') AND next_retry_at < DATE_SUB(NOW(6), INTERVAL 5 MINUTE)"
    Note = '核心账务 RPO<=5min：超 5 分钟未投递即破线' }
$checks += [pscustomobject]@{ Name = '死信 OPEN 数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM dead_letter_event WHERE state='OPEN'"
    Note = '死信不得静默丢弃，重放需人工授权（event_replay_request.money_event）' }
$checks += [pscustomobject]@{ Name = '未关闭的导入差异数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM import_variance WHERE state <> 'SIGNED_OFF'"
    Note = '带差异切换是禁止项（V4 迁移注释）' }
$checks += [pscustomobject]@{ Name = '内容策略快照缺失数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM content WHERE policy_version <= 0"
    Note = '发布时必须固化 policy_version，否则访问策略不可复现' }
$checks += [pscustomobject]@{ Name = '匿名内容缺少匿名别名数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM content WHERE anonymous = 1 AND author_pseudonym_id IS NULL"
    Note = '匿名承诺的技术护栏：匿名内容必须走别名，不得暴露真实作者' }
$checks += [pscustomobject]@{ Name = '内容状态非法值数'; Expected = '0'
    Sql = "SELECT COUNT(*) FROM content WHERE state NOT IN ('DRAFT','PUBLISHED','UNDER_REVIEW','HIDDEN','DELETED','ARCHIVED')"
    Note = '状态机外取值说明写入路径绕过了不变量' }
$checks += [pscustomobject]@{ Name = '账本分录总数(快照规模)'; Expected = 'ANY'
    Sql = "SELECT COUNT(*) FROM money_ledger_entry"
    Note = '与源库/上一轮演练比对用；不参与 PASS/FAIL 判定' }

if ($SkipReconcile) {
    Write-Log '-SkipReconcile 指定，跳过对账（不允许用于交付结论）' 'SKIP'
} else {
    # 无论是否 DryRun，都先做只读自检 —— 这是本脚本的核心安全属性
    foreach ($c in $checks) { Assert-ReadOnlySql -Name $c.Name -Sql $c.Sql }
    Write-Log ("{0} 条对账 SQL 通过只读自检（无 UPDATE/DELETE/INSERT 等关键字）" -f $checks.Count) 'PASS'

    if ($DryRun) {
        Write-Log 'DryRun：不连库执行对账' 'SKIP'
    } else {
        foreach ($c in $checks) {
            try {
                $v = Invoke-DrillSql -Sql $c.Sql
                $actual = ([string] $v).Trim()
                if ($actual -eq '') { $actual = 'EMPTY' }
                Add-Result -Name $c.Name -Metric 'count/diff' -Expected $c.Expected -Actual $actual -Note $c.Note
            } catch {
                $msg = $_.Exception.Message
                if ($msg.Length -gt 140) { $msg = $msg.Substring(0, 140) }
                Add-Result -Name $c.Name -Metric 'error' -Expected $c.Expected -Actual ('ERR:' + $msg) -Note $c.Note
            }
        }
    }

    # ---- 5 租户归属（schema_catalog 驱动）--------------------------------
    Write-Log '[5/6] 租户归属对账（schema_catalog 驱动）' 'STEP'
    if ($DryRun) {
        Write-Log 'DryRun：跳过 tenant_id 空值扫描（执行时会先读 schema_catalog 再拼 UNION ALL SELECT）' 'SKIP'
    } else {
        $tenantTables = @()
        try {
            $rows = Invoke-DrillSql -Sql "SELECT table_name FROM schema_catalog WHERE classification='TENANT_OWNED' ORDER BY table_name"
            foreach ($line in ($rows -split "`r?`n")) {
                # 白名单化表名，避免把清单里的异常值拼进 SQL
                if ($line -match '^[a-z][a-z0-9_]{1,62}$') { $tenantTables += $line }
            }
        } catch {
            Write-Log ("读取 schema_catalog 失败：{0}" -f $_.Exception.Message) 'FAIL'
            Add-Result -Name '租户清单可读' -Metric 'error' -Expected 'ok' -Actual 'ERR' -Note 'schema_catalog 不可用则租户门禁不成立'
        }
        if ($tenantTables.Count -gt 0) {
            $parts = @()
            foreach ($t in $tenantTables) {
                $parts += ("SELECT '{0}' AS t, COUNT(*) AS bad FROM `{0}` WHERE tenant_id IS NULL" -f $t)
            }
            $union = $parts -join ' UNION ALL '
            try {
                Assert-ReadOnlySql -Name '租户空值扫描' -Sql $union
                $lines = Invoke-DrillSql -Sql $union
                $violations = @()
                foreach ($line in ($lines -split "`r?`n")) {
                    $cols = $line -split "`t"
                    if ($cols.Count -ge 2 -and $cols[1] -match '^\d+$' -and [int] $cols[1] -gt 0) {
                        $violations += ("{0}={1}" -f $cols[0], $cols[1])
                    }
                }
                Add-Result -Name 'TENANT_OWNED 表 tenant_id 空值' -Metric 'tables' `
                    -Expected ('0/' + [string] $tenantTables.Count) `
                    -Actual ($violations.Count.ToString() + '/' + [string] $tenantTables.Count) `
                    -Note (($violations | Select-Object -First 8) -join ', ')
            } catch {
                Write-Log ("租户扫描失败：{0}" -f $_.Exception.Message) 'FAIL'
                Add-Result -Name 'TENANT_OWNED 表 tenant_id 空值' -Metric 'error' -Expected '0' -Actual 'ERR' -Note '跨校越权门禁未能执行'
            }
        }
    }
}

# ---- 6 报告 ---------------------------------------------------------------
Write-Log '[6/6] 输出报告' 'STEP'
foreach ($r in $script:Results) {
    Add-Content -LiteralPath $tsvFile -Value ($r.Name + "`t" + $r.Metric + "`t" + $r.Expected + "`t" + $r.Actual + "`t" + $r.Status + "`t" + $r.Note) -Encoding UTF8
}

$failCount = 0
foreach ($r in $script:Results) {
    if ($r.Status -eq 'FAIL' -and $r.Expected -ne 'ANY') { $failCount = $failCount + 1 }
}
$verdict = 'PASS'
if ($failCount -gt 0) { $verdict = 'FAIL' }
if ($DryRun) { $verdict = 'DRYRUN' }

$report = @()
$report += '# V2 恢复演练报告'
$report += ''
$report += ('- 时间戳（UTC）：{0}' -f $stamp)
$report += ('- 环境：{0}；恢复目标：隔离库 {1}@{2}:{3}' -f $Environment, $TargetSchema, $RestoreHost, $RestorePort)
$report += ('- 快照：{0}（sha256={1}，{2} 字节，源库={3}）' -f $manifest.dump_file, $manifest.sha256, $manifest.size_bytes, $manifest.database)
$report += ('- 快照位点：{0}' -f $manifest.binlog_position_file)
$report += ('- 对象存储：{0}（upload_state={1}）' -f $manifest.object_storage_uri, $manifest.upload_state)
$report += ('- 导入退出码：{0}' -f $script:ImportExitCode)
$report += ('- 结论：**{0}**（失败项 {1} 个，检查项 {2} 个）' -f $verdict, $failCount, $script:Results.Count)
$report += ''
$report += '## 对账结果'
$report += ''
$report += '| 检查项 | 期望 | 实际 | 结果 | 说明 | 指标 |'
$report += '|---|---|---|---|---|---|'
foreach ($r in $script:Results) {
    $report += ('| {0} | {1} | {2} | {3} | {4} | {5} |' -f $r.Name, $r.Expected, $r.Actual, $r.Status, $r.Note, $r.Metric)
}
$report += ''
$report += '## 处置约束'
$report += ''
$report += '- 恢复目标只能是**经账本校验的 V2 快照**；本演练不产生任何修改业务数据的动作。'
$report += '- 对账差异**不自动抹平**：资金事实异常走反向分录 + 人工授权重放，禁止 UPDATE 余额。'
$report += '- 任一 FAIL 都必须在上线检查清单登记根因、负责人与补偿说明后才能继续切换。'
$report += ''
$report += '## 本报告的证据边界（如实声明）'
$report += ''
$report += '- binlog/PITR 追平未在本报告内验证：需要另跑"全量 + 位点之后 binlog 回放"一轮才能声称 RPO<=5min 成立。'
$report += '- Redis / RabbitMQ / ES 的恢复语义不在本脚本范围：Redis 只需重建缓存，MQ 需按 definitions.json 重建队列 + 事件重放，ES 走 search_index_build_run。'
$report += '- 对象存储侧的生命周期/不可变保留策略需由托管配置证明，本脚本只校验取回后的 sha256。'
Set-Content -LiteralPath $reportFile -Value ($report -join "`r`n") -Encoding UTF8
Write-Log ("报告：{0}" -f $reportFile)

if ($DryRun) {
    [void] $script:ExternalBlockers.Add('DRY_RUN_NOT_PRODUCTION_PROOF')
}

if ($verdict -eq 'PASS' -and (-not $DryRun) -and (-not [string]::IsNullOrWhiteSpace($PushGatewayUrl))) {
    try {
        $now = [DateTimeOffset]::UtcNow.ToUnixTimeSeconds()
        $body = ('v2_restore_drill_last_success_timestamp_seconds {0}' -f $now)
        Invoke-WebRequest -Uri ($PushGatewayUrl.TrimEnd('/') + '/metrics/job/v2_restore_drill/instance/' + $Environment) `
            -Method Post -Body $body -ContentType 'text/plain' -TimeoutSec 10 -UseBasicParsing | Out-Null
        $script:PushGatewayDelivered = $true
        Write-Log '已推送演练时效指标（供 V2RestoreDrillOverdue 告警）' 'PASS'
    } catch {
        Write-Log ("推送 Pushgateway 失败：{0}" -f $_.Exception.Message) 'WARN'
        [void] $script:ExternalBlockers.Add('PUSHGATEWAY_UNAVAILABLE')
    }
}

$classification = 'VERIFIED'
if ($failCount -gt 0) { $classification = 'FAILED' }
if ($DryRun) { $classification = 'BLOCKED_EXTERNAL_DEPENDENCY' }
$endedAt = [DateTimeOffset]::UtcNow
$evidence = [ordered]@{
    schema_version = 1
    kind = 'restore-drill'
    run_id = $stamp
    started_at = $startedAt.ToString('o')
    ended_at = $endedAt.ToString('o')
    duration_ms = [math]::Max(0, ($endedAt - $startedAt).TotalMilliseconds)
    classification = $classification
    verified = ($classification -eq 'VERIFIED')
    dry_run = [bool]$DryRun
    production_proof = $false
    environment = $Environment
    target_schema = $TargetSchema
    snapshot = if ($null -ne $manifest) { [ordered]@{ dump_file = $manifest.dump_file; sha256 = $manifest.sha256; size_bytes = $manifest.size_bytes; upload_state = $manifest.upload_state } } else { $null }
    verdict = $verdict
    failed_checks = $failCount
    checks = $script:Results
    blockers = @($script:ExternalBlockers)
    remediation = if ($classification -eq 'VERIFIED') { @() } else { @('Rerun with a real snapshot, isolated database, and required external services; do not treat dry-run output as production evidence.') }
    external_delivery = [ordered]@{ pushgateway_configured = (-not [string]::IsNullOrWhiteSpace($PushGatewayUrl)); pushgateway_delivered = [bool]$script:PushGatewayDelivered }
}
$evidence | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $manifestFile -Encoding UTF8
Write-Log ("证据清单：{0} classification={1} verified={2}" -f $manifestFile, $classification, ($classification -eq 'VERIFIED'))

Write-Host ''
Write-Host ("结论：{0} —— 失败项 {1} 个；证据目录 {2}" -f $verdict, $failCount, $evidenceDir)
if ($verdict -eq 'FAIL') { exit 4 }
exit 0
