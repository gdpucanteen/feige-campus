<#
.SYNOPSIS
    V2 恢复演练：从对象存储取快照 -> 恢复到**隔离库** -> 跑账本/租户/内容对账 -> 出报告。

.DESCRIPTION
    对应主执行文档 阶段 6「生产高可用与灾备」与附录 B Task 13 的"备份写入跨故障域对象存储，
    恢复脚本必须在 staging 执行并保存报告"。

    硬约束（写进代码，不靠口头承诺）：
      1. 恢复目标库必须是隔离库（名字以 feige_campus_v2_drill 开头），禁止覆盖 feige_campus_v2。
         三道机械闸门（OPS-01，判据对象是"改写产物里实际写了什么"，不是"想替换的词找没找到"）：
           a) 入口校验：manifest.database 非空，且与 dump 头部 CREATE DATABASE 的反引号点名字面一致；
           b) 改写后按库名白名单断言：改写产物里所有 USE 的库名全集必须等于 {TargetSchema}，否则拒绝导入；
           c) 「改写命中 N / 残留 0 / USE 全集」在成功路径也落对账结果；守卫拦截时把
              classification=FAILED 封进证据 manifest，不留 RUNNING 半成品。
         -SelfTest 用变异对照自证这三道闸门（注入第二个库名必须红）。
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

# -SelfTest 不产生任何证据目录/清单：自检是纯内存对照，不允许往 audit-evidence 里留
# classification=RUNNING 的半成品（自检退出后没人再收尾它）。
if (-not $SelfTest) {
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
    # 步骤日志与对账表的表头随证据目录一次写齐：成功路径上「改写命中 N / 残留 0」
    # 也落 reconcile.tsv（OPS-01 判据 2），表头不能缺。
    Set-Content -LiteralPath $logFile -Value ("V2 恢复演练 {0} env={1} target={2}" -f $stamp, $Environment, $TargetSchema) -Encoding UTF8
    Set-Content -LiteralPath $tsvFile -Value ("name`tmetric`texpected`tactual`tstatus`tnote") -Encoding UTF8
}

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

# ---------------------------------------------------------------------------
# OPS-01 隔离护栏（纯文本函数，-SelfTest 可直接做变异自证，不需要连库/落盘）：
#   Get-UseTargetFromLine        从一行 SQL 摘出 USE 的目标库名（带不带反引号都认）
#   Assert-RewriteWhitelist      改写产物里 USE 目标的可重集合必须恰好等于 {TargetSchema}
#   Get-DumpHeaderDatabaseFromLines / Get-DumpHeaderDatabase
#                                从 dump 头部摘出 CREATE DATABASE 的反引号点名字面
#   Assert-ManifestDatabaseEntry manifest.database 非空 且 与 dump 头部点名字面一致
# 设计约束（教训自 OPS-01）：自检的输入绝不能再与它要校验的对象同源 —— 旧版残留自检拿
# manifest.database 当 Select-String 搜索词，manifest 与 dump 不同名时 pattern 在文件里
# 根本不存在，0 命中被当成 PASS（恒真通道）。这里所有断言的判据都取自改写产物的实际内容，
# manifest 只允许作为"期望值"出现，且进场前先与 dump 头部对点。
# ---------------------------------------------------------------------------
function Get-UseTargetFromLine {
    # 行锚定 ^\s*USE 排除了 `--` / `/*` 开头的注释行；捕获段不含反引号/空白/分号，
    # 所以带不带反引号、名字里有没有怪字符都拦得下来 —— 宁可误红，不可漏放。
    param([string] $Line)
    if ($Line -match '(?i)^\s*USE\s+`?([^`\s;]+)`?') { return [string] $Matches[1] }
    return $null
}

function Assert-RewriteWhitelist {
    # 白名单断言：USE 目标的可重集合必须恰好等于 {ExpectedSchema}（ordinal 逐字符比较，
    # 大小写不同即异名）。空集也算红：backup-v2.sh 用 --databases 导出，快照必带 USE；
    # 一条都没有说明这不是我们认识的快照形状，导入路由未知。
    param([string[]] $UseTargets, [string] $ExpectedSchema)
    if ($null -eq $UseTargets -or $UseTargets.Count -eq 0) {
        throw ('改写产物里没有发现任何 USE 语句 —— 快照形状未知（非 --databases 模式？），无法证明导入会落在 {0}' -f $ExpectedSchema)
    }
    $foreign = @($UseTargets | Where-Object { -not [string]::Equals($_, $ExpectedSchema, [System.StringComparison]::Ordinal) })
    if ($foreign.Count -gt 0) {
        throw ('改写产物里 USE 指向了非隔离库 [{0}]（期望只有 {1}）—— mysql 导入按 dump 内 USE 路由，放行即可能覆盖业务库' -f (($foreign | Select-Object -Unique) -join ','), $ExpectedSchema)
    }
}

function Get-DumpHeaderDatabaseFromLines {
    # mysqldump --databases 的头部形状：
    #   CREATE DATABASE /*!32312 IF NOT EXISTS*/ `库名` /*!40100 DEFAULT CHARACTER SET ... */;
    # 只认反引号点名字面；不带反引号的 CREATE DATABASE 一律判"形状未知"（fail-closed）。
    param([string[]] $HeaderLines)
    foreach ($line in $HeaderLines) {
        if ($line -match '(?i)^\s*CREATE\s+DATABASE\b.*?`([^`]+)`') { return [string] $Matches[1] }
    }
    return $null
}

function Get-DumpHeaderDatabase {
    # 只读解压后明文的前若干行 —— CREATE DATABASE 一定在 mysqldump 头部，不需要全文件扫。
    param([string] $PlainDumpPath, [int] $MaxLines = 500)
    $lines = New-Object System.Collections.Generic.List[string]
    $reader = New-Object System.IO.StreamReader($PlainDumpPath, (New-Object System.Text.UTF8Encoding($false)))
    try {
        while ($lines.Count -lt $MaxLines -and ($null -ne ($l = $reader.ReadLine()))) { $lines.Add($l) }
    } finally { $reader.Close() }
    return Get-DumpHeaderDatabaseFromLines -HeaderLines $lines.ToArray()
}

function Assert-ManifestDatabaseEntry {
    # 入口校验（OPS-01 判据 3）：manifest.database 非空，且与 dump 头部 CREATE DATABASE
    # 点名字面一致。四发对照三红一绿：manifest 空（连改写词是什么都无从谈起）、头部无名
    # （快照形状未知）、两者异名（manifest 陈旧/被编辑/兜底硬编码 —— 正是旧自检恒真通过
    # 的事故态），只有字面一致才放行进改写环节。
    param([string] $ManifestDatabase, [string] $HeaderDatabase)
    if ([string]::IsNullOrWhiteSpace($ManifestDatabase)) {
        throw 'manifest.database 为空或缺失 —— 无法证明快照属于哪个库（改写词无从谈起，白名单自检失效），禁止导入'
    }
    if ([string]::IsNullOrEmpty($HeaderDatabase)) {
        throw 'dump 头部未找到带反引号的 CREATE DATABASE 点名字面 —— 快照形状未知，manifest 无从对点，禁止导入'
    }
    if (-not [string]::Equals($ManifestDatabase, $HeaderDatabase, [System.StringComparison]::Ordinal)) {
        throw ('manifest.database（{0}）与 dump 头部 CREATE DATABASE（{1}）字面不一致 —— manifest 可能陈旧、被编辑或来自兜底硬编码，旧版自检在这种输入下恒真通过，禁止导入' -f $ManifestDatabase, $HeaderDatabase)
    }
}

function Save-FailedEvidence {
    # 守卫拦截即终局：把 classification=FAILED 与拦截读数封进证据 manifest。
    # 这些退出点早于第 6 步（reconcile.tsv / report.md 都还没写），不封口的话证据目录会
    # 停在 classification=RUNNING 的半成品状态，事后翻证据分不清"跑完了"与"被拦下"。
    param([string] $Stage, [string] $Reason)
    $sealed = [ordered]@{
        schema_version = 1
        kind = 'restore-drill'
        run_id = $stamp
        started_at = $startedAt.ToString('o')
        ended_at = [DateTimeOffset]::UtcNow.ToString('o')
        classification = 'FAILED'
        verified = $false
        dry_run = [bool]$DryRun
        production_proof = $false
        environment = $Environment
        target_schema = $TargetSchema
        blocked_at_stage = $Stage
        blocked_reason = $Reason
        checks = $script:Results
        blockers = @($Stage)
        remediation = @('Guard blocked the import; fix the snapshot/manifest mismatch above and rerun. A guard-blocked drill must not be recorded as a passed drill.')
    }
    $sealed | ConvertTo-Json -Depth 12 | Set-Content -LiteralPath $manifestFile -Encoding UTF8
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
# 1) Assert-ReadOnlySql：4 条写语句必须被拒；
# 2) OPS-01 隔离护栏的变异自证：白名单断言与入口校验必须在"注入第二个库名 / manifest 异名 /
#    manifest 空 / 头部无名"时变红，正常路径保持绿；台账 14.1 的 A/B/C/D 四发对照
#    常驻为自检场景（合成行集，纯内存、不连库、不落盘）。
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
    Write-Host ('只读护栏自检：{0}/{1} 条写语句被拒绝' -f $caught, $badSql.Count)
    if ($caught -ne $badSql.Count) { exit 1 }

    $drill = 'feige_campus_v2_drill'
    $biz = 'feige_campus_v2'
    $misses = 0

    # -- A. USE 行提取 + 白名单断言（判据 1/4）--------------------------------
    $wlCases = @(
        @{ Desc = '干净：USE 全部指向隔离库';           Lines = @("USE ``$drill``;");                    Expect = 'OK' }
        @{ Desc = '变异：注入第二个库名（业务库）';     Lines = @("USE ``$drill``;", "USE ``$biz``;");   Expect = 'THROW' }
        @{ Desc = '变异：USE 不带反引号指向业务库';     Lines = @("USE ``$drill``;", "USE $biz;");       Expect = 'THROW' }
        @{ Desc = '变异：同名不同大小写（ordinal 严格）'; Lines = @("USE ``FEIGE_CAMPUS_V2_DRILL``;");   Expect = 'THROW' }
        @{ Desc = '变异：一条 USE 都没有（空集）';      Lines = @('-- nothing here');                    Expect = 'THROW' }
        @{ Desc = '干净：注释行里的 USE 不算目标';      Lines = @("-- USE ``$biz``", "USE ``$drill``;"); Expect = 'OK' }
    )
    foreach ($c in $wlCases) {
        $targets = @($c.Lines | ForEach-Object { Get-UseTargetFromLine -Line $_ } | Where-Object { $null -ne $_ })
        $threw = $false
        try { Assert-RewriteWhitelist -UseTargets $targets -ExpectedSchema $drill } catch { $threw = $true }
        if (($c.Expect -eq 'THROW') -eq $threw) {
            Write-Host ('[PASS] 白名单自检：' + $c.Desc)
        } else {
            $misses = $misses + 1
            Write-Host ('[FAIL] 白名单自检：' + $c.Desc + ' —— 期望 ' + $(if ($c.Expect -eq 'THROW') { '红' } else { '绿' }) + '，实际 ' + $(if ($threw) { '红' } else { '绿' }))
        }
    }

    # -- B. dump 头部库名提取 + 入口校验（判据 3/4）---------------------------
    $hdrName = Get-DumpHeaderDatabaseFromLines -HeaderLines @(
        '-- MySQL dump 10.19  Distrib 8.4.4, for Win64 (x86_64)',
        '-- Host: 127.0.0.1    Database: feige_campus_v2',
        'CREATE DATABASE /*!32312 IF NOT EXISTS*/ `feige_campus_v2` /*!40100 DEFAULT CHARACTER SET utf8mb4 */;',
        'USE `feige_campus_v2`;'
    )
    if ([string]::Equals($hdrName, $biz, [System.StringComparison]::Ordinal)) {
        Write-Host '[PASS] 头部提取：mysqldump 形状的 CREATE DATABASE 点出 feige_campus_v2'
    } else {
        $misses = $misses + 1
        Write-Host ('[FAIL] 头部提取：期望 feige_campus_v2，实际 ' + $(if ($null -eq $hdrName) { '<null>' } else { $hdrName }))
    }
    if ($null -eq (Get-DumpHeaderDatabaseFromLines -HeaderLines @('USE `x`;'))) {
        Write-Host '[PASS] 头部提取：无 CREATE DATABASE 的头部不产库名（fail-closed）'
    } else {
        $misses = $misses + 1
        Write-Host '[FAIL] 头部提取：无 CREATE DATABASE 的头部竟产出了库名'
    }
    $entryCases = @(
        @{ Desc = '干净：manifest 与 dump 头部同名';     Manifest = $biz;  Header = $biz;  Expect = 'OK' }
        @{ Desc = '变异：manifest 陈旧（异名）';         Manifest = 'feige_campus_v2_legacy'; Header = $biz; Expect = 'THROW' }
        @{ Desc = '变异：manifest.database 为空';        Manifest = '';    Header = $biz;  Expect = 'THROW' }
        @{ Desc = '变异：头部无 CREATE DATABASE 字面';   Manifest = $biz;  Header = $null; Expect = 'THROW' }
    )
    foreach ($c in $entryCases) {
        $threw = $false
        try { Assert-ManifestDatabaseEntry -ManifestDatabase $c.Manifest -HeaderDatabase $c.Header } catch { $threw = $true }
        if (($c.Expect -eq 'THROW') -eq $threw) {
            Write-Host ('[PASS] 入口校验自检：' + $c.Desc)
        } else {
            $misses = $misses + 1
            Write-Host ('[FAIL] 入口校验自检：' + $c.Desc + ' —— 期望 ' + $(if ($c.Expect -eq 'THROW') { '红' } else { '绿' }) + '，实际 ' + $(if ($threw) { '红' } else { '绿' }))
        }
    }

    # -- C. 台账 14.1 四发对照的常驻等价（合成 dump，纯内存）------------------
    # 旧实现里 B/C/D 三发"自检 PASS 而导入落业务库"；现在入口校验 + 白名单必须全部红掉。
    # 场景B2 故意绕过入口校验直接改写：证明白名单兜底本身拦得住（两道闸门互为备份，不靠单一防线）。
    $dumpA = @(
        'CREATE DATABASE /*!32312 IF NOT EXISTS*/ `feige_campus_v2` /*!40100 DEFAULT CHARACTER SET utf8mb4 */;',
        'USE `feige_campus_v2`;',
        'DROP TABLE IF EXISTS `ledger_account`;'
    )
    $dumpD = @(
        'CREATE DATABASE /*!32312 IF NOT EXISTS*/ `feige_campus_staging` /*!40100 DEFAULT CHARACTER SET utf8mb4 */;',
        'USE `feige_campus_staging`;'
    )
    $scenarioCases = @(
        @{ Desc = '场景A：manifest 与 dump 同名（正常路径必绿）';       Manifest = $biz; Dump = $dumpA; SkipEntry = $false; Expect = 'OK' }
        @{ Desc = '场景B：manifest 陈旧异名 —— 旧实现恒真通过';         Manifest = 'feige_campus_v2_legacy'; Dump = $dumpA; SkipEntry = $false; Expect = 'THROW' }
        @{ Desc = '场景B2：绕过入口直接改写 —— 白名单兜底必须红';       Manifest = 'feige_campus_v2_legacy'; Dump = $dumpA; SkipEntry = $true; Expect = 'THROW' }
        @{ Desc = '场景C：manifest.database 为空';                      Manifest = '';   Dump = $dumpA; SkipEntry = $false; Expect = 'THROW' }
        @{ Desc = '场景D：兜底硬编码 vs 异名快照';                      Manifest = $biz; Dump = $dumpD; SkipEntry = $false; Expect = 'THROW' }
    )
    foreach ($c in $scenarioCases) {
        $threw = $false
        try {
            $header = Get-DumpHeaderDatabaseFromLines -HeaderLines $c.Dump
            if (-not $c.SkipEntry) { Assert-ManifestDatabaseEntry -ManifestDatabase $c.Manifest -HeaderDatabase $header }
            $srcQuoted = '`' + [regex]::Escape($c.Manifest) + '`'
            $srcRe = New-Object System.Text.RegularExpressions.Regex($srcQuoted)
            $targets = @()
            foreach ($l in $c.Dump) {
                $t = Get-UseTargetFromLine -Line ($srcRe.Replace($l, { param($m) ('`' + $drill + '`') }))
                if ($null -ne $t) { $targets += $t }
            }
            Assert-RewriteWhitelist -UseTargets $targets -ExpectedSchema $drill
        } catch { $threw = $true }
        if (($c.Expect -eq 'THROW') -eq $threw) {
            Write-Host ('[PASS] 隔离场景自检：' + $c.Desc)
        } else {
            $misses = $misses + 1
            Write-Host ('[FAIL] 隔离场景自检：' + $c.Desc + ' —— 期望 ' + $(if ($c.Expect -eq 'THROW') { '红' } else { '绿' }) + '，实际 ' + $(if ($threw) { '红' } else { '绿' }))
        }
    }

    if ($misses -gt 0) {
        Write-Host ('隔离护栏自检结论：{0} 条判据未按预期变红/变绿 —— 隔离自检不成立，不得出演练证据' -f $misses)
        exit 1
    }
    Write-Host '隔离护栏自检结论：白名单断言/入口校验/四发对照全部按预期（注入第二个库名必红，正常路径必绿）'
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
# （证据目录/步骤日志/对账表头已在文件头部随 -not $SelfTest 一次性创建，这里不再有懒加载分支。）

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
        # 没有清单时，用文件名与本地哈希构造最小清单，并在报告里标注"未经 manifest 校验"。
        # 这里的 database 是兜底猜测值（快照来自另一命名库的事故态 = 台账 14.1 Case D）：
        # 第 3 步的入口校验会拿它与 dump 头部 CREATE DATABASE 点名字面对点，不一致直接红掉，
        # 猜错不再可能被带进改写环节。
        $hash = (Get-FileHash -LiteralPath $dumpPath -Algorithm SHA256).Hash.ToLowerInvariant()
        $manifest = [pscustomobject]@{
            dump_file = $leaf; sha256 = $hash; size_bytes = (Get-Item -LiteralPath $dumpPath).Length
            database = 'feige_campus_v2'; binlog_position_file = 'n/a（缺 manifest，PITR 起点未知）'
            object_storage_uri = 'n/a'; upload_state = 'ok'; created_at_utc = 'n/a'
        }
        Write-Log '未找到 manifest：按本地文件自算 sha256，PITR 起点与跨故障域状态无法证实（报告中已标注）；库名为兜底猜测，导入前必须过 dump 头部对点' 'WARN'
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
# ---- 入口校验·第一半（OPS-01 判据 3a）：manifest.database 必须非空且存在 ----
# manifest 可能陈旧/被编辑/缺字段；database 一旦为空，改写词就退化为 ``（会对整份 dump
# 做"连续两个反引号"的无意义替换，台账 14.1 Case C），后面所有隔离断言随之失效 ——
# 这里在 sha256 校验之前就红掉，不带病进改写环节。
# 通过后统一走 $manifestDb（StrictMode 下也安全，不直接摸可能不存在的 JSON 属性）。
$manifestDb = ''
if ($null -ne $manifest -and $manifest.PSObject.Properties['database']) { $manifestDb = [string] $manifest.database }
if ([string]::IsNullOrWhiteSpace($manifestDb)) {
    Write-Log 'manifest.database 为空或缺失 —— 无法证明快照属于哪个库，拒绝导入' 'FAIL'
    Add-Result -Name 'manifest.database 非空' -Metric 'manifest_database_present' `
        -Expected 'non-empty' -Actual ([string] $manifestDb) `
        -Note '空 database 让改写词退化为``，整份 dump 会被无意义替换（OPS-01 Case C）'
    Save-FailedEvidence -Stage 'manifest_database_present' -Reason 'manifest.database is empty or missing'
    exit 2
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
    Write-Log ("隔离库就绪：{0}；dump 内的 USE/CREATE DATABASE 将被改写为该库，绝不指向 {1}" -f $TargetSchema, $manifestDb) 'WARN'

    $gz = [System.IO.File]::OpenRead($dumpPath)
    $decompressed = New-Object System.IO.Compression.GZipStream($gz, [System.IO.Compression.CompressionMode]::Decompress)
    $plain = Join-Path $env:TEMP ('v2-drill-' + $stamp + '.sql')
    $outFs = [System.IO.File]::Create($plain)
    $decompressed.CopyTo($outFs)
    $outFs.Close(); $decompressed.Close(); $gz.Close()
    Write-Log ("解压完成：{0} 字节" -f (Get-Item -LiteralPath $plain).Length)

    # ---- 入口校验·第二半（OPS-01 判据 3b）：manifest.database 与 dump 头部 CREATE DATABASE 点名字面一致 ----
    # 旧实现把 manifest.database 既当改写词又当残留自检的搜索词，两者同源 ⇒ manifest 与 dump
    # 不同名时残留 pattern 在文件里根本不存在，0 命中被当成 PASS（恒真通道，台账 14.1 B/C/D）。
    # 这里先把两者对点：陈旧/被编辑/兜底硬编码的 manifest 在改写环节之前就被红掉。
    $headerDb = Get-DumpHeaderDatabase -PlainDumpPath $plain
    try {
        Assert-ManifestDatabaseEntry -ManifestDatabase $manifestDb -HeaderDatabase $headerDb
    } catch {
        $msg = $_.Exception.Message
        Write-Log ("入口校验失败：{0}" -f $msg) 'FAIL'
        Add-Result -Name 'manifest 与 dump 头部对点' -Metric 'manifest_database_literal_match' `
            -Expected $manifestDb `
            -Actual ($(if ($null -eq $headerDb) { '<dump 头部无 CREATE DATABASE 字面>' } else { $headerDb })) `
            -Note 'manifest 与 dump 不同名时旧自检恒真通过（OPS-01），必须先对点再改写'
        Save-FailedEvidence -Stage 'manifest_dump_header_match' -Reason $msg
        Remove-Item -LiteralPath $plain -Force -ErrorAction SilentlyContinue
        exit 2
    }
    Write-Log ("入口校验通过：manifest.database={0} 与 dump 头部 CREATE DATABASE 点名字面一致" -f $manifestDb) 'PASS'

    # dump 里带 `CREATE DATABASE`/`USE`，改写到隔离库后才允许导入。
    # 这里只换"被反引号包住的库名"这一个 token，且两侧反引号都吃进模式（历史坑记录）：
    # 2026-09-21 第一次真跑时用的是 'CREATE DATABASE.*?<库名>'（不含闭合反引号），
    # 而真实 mysqldump 头部是
    #   CREATE DATABASE /*!32312 IF NOT EXISTS*/ `feige_campus_v2` /*!40100 DEFAULT CHARACTER SET ... */;
    # 非贪婪只吃到库名的**开**反引号，替换后留下一个游离的闭合反引号 ⇒ 导入报
    #   ERROR 1064 ... near '`feige_campus_v2_drill`;'
    # ⇒ 演练在第 3/6 步就断，任何由 backup-v2.sh 产出的快照都导不进去（RTO 不成立）。
    # 两侧反引号都进模式，顺带保留 /*!40100 ... */ 字符集片段（丢掉它会让隔离库按服务器
    # 默认字符集建库，对账就不再是"同一份 schema"）。
    $srcQuoted = '`' + [regex]::Escape($manifestDb) + '`'
    $dstQuoted = '`' + $TargetSchema + '`'
    # 读写都必须显式按 UTF-8（且不带 BOM）：PowerShell 5.1 的 Get-Content 不指定编码时按
    # 系统 ANSI（本机 GBK）解码，而 V2 的 schema 注释里全是中文 —— 实测改写后注释变成
    # mojibake 并把导入炸成 "ERROR 1064 ... near 'HMAC-SHA256 鍗佸叚杩涘埗...'"（第 69 行）。
    # 也就是说：**任何带非 ASCII 注释的快照都导不进去**，而这是 V2 每一个快照的形状。
    $utf8NoBom = New-Object System.Text.UTF8Encoding($false)
    $renamed = $plain + '.drill'
    # 预编译一次：逐行既数命中数（判据 2 的读数），又做替换。
    # 替换走 MatchEvaluator 委托而不是替换串模板：TargetSchema 里即使混入 `$` 之类的替换
    # 元字符也按字面落盘，不会被 .NET 当成反向引用展开。
    $srcRegex = New-Object System.Text.RegularExpressions.Regex($srcQuoted)
    $rewriteHits = 0
    $useTargets = New-Object System.Collections.ArrayList
    $reader = New-Object System.IO.StreamReader($plain, $utf8NoBom)
    $writer = New-Object System.IO.StreamWriter($renamed, $false, $utf8NoBom)
    $writer.NewLine = "`n"
    try {
        while ($null -ne ($line = $reader.ReadLine())) {
            $newLine = $srcRegex.Replace($line, { param($m) $dstQuoted })
            $rewriteHits += $srcRegex.Matches($line).Count
            # 在**替换后**的那一行上收集 USE 目标：与喂给 mysql 的 $renamed 逐字节一致。
            $useTarget = Get-UseTargetFromLine -Line $newLine
            if ($null -ne $useTarget) { [void] $useTargets.Add($useTarget) }
            $writer.WriteLine($newLine)
        }
    } finally {
        $writer.Close(); $reader.Close()
    }

    # ---- 改写后白名单断言（OPS-01 判据 1）------------------------------------
    # 判据对象是"改写产物里实际写了什么"：所有 USE 的库名全集必须恰好等于 {TargetSchema}，
    # 空集或出现任何异名（含大小写不同）都拒绝导入。旧版拿 manifest.database 当
    # Select-String 搜索词 —— 输入与被校验对象同源，结构上不可能失败，这条把它换掉。
    $useSet = @($useTargets | Select-Object -Unique | Sort-Object)
    $foreign = @($useTargets | Where-Object { -not [string]::Equals($_, $TargetSchema, [System.StringComparison]::Ordinal) })
    try {
        Assert-RewriteWhitelist -UseTargets $useTargets -ExpectedSchema $TargetSchema
    } catch {
        $msg = $_.Exception.Message
        Write-Log ("白名单断言失败：{0}" -f $msg) 'FAIL'
        Add-Result -Name 'dump 改写（USE 白名单）' -Metric 'use_target_schemas' `
            -Expected $TargetSchema -Actual (@($useSet | Select-Object -First 8) -join ',') `
            -Note ('改写命中 {0} 处；非隔离库 USE {1} 行 —— 放行即按 dump 内 USE 路由，可能覆盖业务库' -f $rewriteHits, $foreign.Count)
        Save-FailedEvidence -Stage 'use_whitelist' -Reason $msg
        Remove-Item -LiteralPath $plain -Force -ErrorAction SilentlyContinue
        Write-Log ("保留改写产物供排查：{0}" -f $renamed) 'WARN'
        exit 2
    }

    # ---- 判据 2：成功路径同样登记「改写命中 N / 残留 0 / USE 全集」----------
    # 旧版这三条读数只在失败分支出现，成功路径上翻 reconcile.tsv / report.md 分不出
    # "改了 3 处"与"一处都没改"（台账 14.1 第二缺陷）。走不到这里就是白名单已红，故
    # Actual 必然是 0 / 全 drill 集 —— 读数取自上面的实算值，不是硬编码。
    Add-Result -Name 'dump 改写（USE 白名单）' -Metric 'use_target_schemas' `
        -Expected $TargetSchema -Actual ($useSet -join ',') `
        -Note '改写产物中全部 USE 指向隔离库'
    Add-Result -Name 'dump 改写（残留源库引用）' -Metric 'leftover_source_refs' `
        -Expected '0' -Actual ([string] $foreign.Count) `
        -Note ('改写命中 {0} 处（{1} -> {2}）；USE 全集=[{3}]' -f $rewriteHits, $manifestDb, $TargetSchema, ($useSet -join ','))
    Write-Log ("改写完成：命中 {0} 处；USE 全集=[{1}]；残留 {2}" -f $rewriteHits, ($useSet -join ','), $foreign.Count) 'PASS'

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
$report += ('- 快照：{0}（sha256={1}，{2} 字节，源库={3}，已与 dump 头部 CREATE DATABASE 对点）' -f $manifest.dump_file, $manifest.sha256, $manifest.size_bytes, $manifestDb)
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
    snapshot = if ($null -ne $manifest) { [ordered]@{ dump_file = $manifest.dump_file; sha256 = $manifest.sha256; size_bytes = $manifest.size_bytes; upload_state = $manifest.upload_state; database = $manifestDb } } else { $null }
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
