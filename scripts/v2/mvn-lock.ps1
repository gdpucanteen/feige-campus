#requires -Version 5.1
<#
.SYNOPSIS
  V2 后端 Maven 互斥包装器（审计 R-22：同一工作树并发 mvn 会互删 target/ 产物并污染 surefire 读数）。
.DESCRIPTION
  在仓库根执行所有 Maven 生命周期时优先用它：

      pwsh -File scripts/v2/mvn-lock.ps1 -B -ntp -pl feige-money test

  行为：
    1) 启动前扫描同一工作树的 java Maven 进程（覆盖不经过本包装器直接跑的 mvn）；
    2) 用 server-v2/.mvn-lock 目录做工作树级互斥（目录创建是原子的；锁内记 PID + 开始时间）；
    3) 持锁进程若已消失，自动清掉过期锁，避免"一次崩溃永久阻塞"；
    4) 结束时（含异常）删除锁目录；退出码透传 mvn 的退出码。

  只读诊断：`pwsh -File scripts/v2/mvn-lock.ps1 -Status` 打印当前锁与运行中的 Maven，不启动构建。
.PARAMETER Status
  只打印状态，不运行 Maven，也不创建锁。
.PARAMETER SelfTest
  验证 Maven 工作树识别规则，不运行 Maven。
.PARAMETER MvnArgs
  其余参数原样透传给 mvn（例如 -B -ntp -pl feige-web -am test）。
.EXAMPLE
  pwsh -File scripts/v2/mvn-lock.ps1 -B -ntp -pl feige-money test
#>
[CmdletBinding()]
param(
    [switch]$Status,
    [switch]$SelfTest,
    [Parameter(ValueFromRemainingArguments = $true)]
    [string[]]$MvnArgs
)

$ErrorActionPreference = 'Stop'

$RepoRoot = Split-Path (Split-Path $PSScriptRoot -Parent) -Parent
$LockDir = Join-Path $RepoRoot 'server-v2\.mvn-lock'
$LockPidFile = Join-Path $LockDir 'pid'
$LockStartedFile = Join-Path $LockDir 'started-at'

function Test-MavenInWorkspace([string]$commandLine) {
    if ($commandLine -match '"-Dmaven\.multiModuleProjectDirectory=([^"]+)"') {
        $projectDirectory = $Matches[1]
    } elseif ($commandLine -match '-Dmaven\.multiModuleProjectDirectory=(\S+)') {
        $projectDirectory = $Matches[1].Trim('"')
    } else {
        return $true
    }
    try {
        $projectDirectory = [System.IO.Path]::GetFullPath($projectDirectory)
    } catch {
        return $true
    }
    return $projectDirectory.Equals($RepoRoot, [System.StringComparison]::OrdinalIgnoreCase) -or
        $projectDirectory.StartsWith($RepoRoot + [System.IO.Path]::DirectorySeparatorChar,
            [System.StringComparison]::OrdinalIgnoreCase)
}

function Get-RunningMaven {
    Get-CimInstance Win32_Process -Filter "Name='java.exe'" |
        Where-Object { $_.CommandLine -and $_.CommandLine -match 'maven|plexus-classworlds' -and
            (Test-MavenInWorkspace $_.CommandLine) } |
        Select-Object ProcessId, CreationDate
}

function Get-LockState {
    if (-not (Test-Path -LiteralPath $LockDir)) {
        return [pscustomobject]@{ Exists = $false; Pid = $null; StartedAt = $null; Alive = $false }
    }
    $pidText = if (Test-Path -LiteralPath $LockPidFile) { (Get-Content -LiteralPath $LockPidFile -ErrorAction SilentlyContinue | Select-Object -First 1) } else { $null }
    $started = if (Test-Path -LiteralPath $LockStartedFile) { (Get-Content -LiteralPath $LockStartedFile -ErrorAction SilentlyContinue | Select-Object -First 1) } else { $null }
    $alive = $false
    if ($pidText -and $pidText -match '^\d+$') {
        $alive = $null -ne (Get-Process -Id ([int]$pidText) -ErrorAction SilentlyContinue)
    }
    return [pscustomobject]@{ Exists = $true; Pid = $pidText; StartedAt = $started; Alive = $alive }
}

if ($SelfTest) {
    $same = '"-Dmaven.multiModuleProjectDirectory=' + (Join-Path $RepoRoot 'server-v2') + '"'
    $other = '"-Dmaven.multiModuleProjectDirectory=' +
        (Join-Path ((Split-Path $RepoRoot -Parent) + '\feige-campus-other') 'server-v2') + '"'
    if (-not (Test-MavenInWorkspace $same) -or (Test-MavenInWorkspace $other) -or
        -not (Test-MavenInWorkspace 'org.codehaus.plexus.classworlds.launcher.Launcher')) {
        throw 'Maven 工作树识别自检失败'
    }
    Write-Host '[mvn-lock] selftest passed'
    exit 0
}

if ($Status) {
    $lock = Get-LockState
    $running = @(Get-RunningMaven)
    if ($lock.Exists) {
        Write-Host ("锁: 存在  pid={0}  started={1}  alive={2}" -f $lock.Pid, $lock.StartedAt, $lock.Alive)
    } else {
        Write-Host '锁: 不存在'
    }
    if ($running.Count -gt 0) {
        Write-Host ('运行中的 Maven 进程: ' + (($running | ForEach-Object { "PID=$($_.ProcessId)" }) -join ', '))
    } else {
        Write-Host '运行中的 Maven 进程: 无'
    }
    exit 0
}

$runningMaven = @(Get-RunningMaven)
if ($runningMaven.Count -gt 0) {
    $pids = ($runningMaven | ForEach-Object { $_.ProcessId }) -join ', '
    throw "拒绝并发 Maven：检测到运行中的 Maven 进程 (PID=$pids)。请等其结束；R-22 已实证并发 mvn 会互删 target/ 并产生假红。"
}

$lock = Get-LockState
if ($lock.Exists) {
    if ($lock.Alive) {
        throw "拒绝并发 Maven：锁被存活进程持有 (PID=$($lock.Pid), started=$($lock.StartedAt))。"
    }
    Write-Warning "清理过期锁（持锁进程 $($lock.Pid) 已不存在）"
    Remove-Item -LiteralPath $LockDir -Recurse -Force -ErrorAction SilentlyContinue
}

if (-not $MvnArgs -or $MvnArgs.Count -eq 0) {
    throw '没有传入 Maven 参数。示例：pwsh -File scripts/v2/mvn-lock.ps1 -B -ntp -pl feige-money test'
}

try {
    New-Item -ItemType Directory -Path $LockDir -ErrorAction Stop | Out-Null
} catch {
    throw "无法创建 Maven 锁目录（可能另一个进程抢先创建）：$LockDir"
}
$exitCode = 0
try {
    $PID | Out-File -LiteralPath $LockPidFile -Encoding ascii
    (Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ssZ') | Out-File -LiteralPath $LockStartedFile -Encoding ascii
    Write-Host ("[mvn-lock] acquired pid={0}; running: mvn {1}" -f $PID, ($MvnArgs -join ' '))
    & mvn @MvnArgs
    $exitCode = $LASTEXITCODE
} finally {
    Remove-Item -LiteralPath $LockDir -Recurse -Force -ErrorAction SilentlyContinue
}
exit $exitCode
