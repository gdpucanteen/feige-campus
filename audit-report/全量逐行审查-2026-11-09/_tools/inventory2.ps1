$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus'
$out  = Join-Path $root 'audit-report\全量逐行审查-2026-11-09'
$inv  = Join-Path $out '_inventory'

function GetLines([string]$p) {
  try { $raw = [IO.File]::ReadAllText($p) } catch { return -1 }
  if ([string]::IsNullOrEmpty($raw)) { return 0 }
  return ($raw -split "`n").Count
}

function CollectFiles([string]$p, [string[]]$exts) {
  $list = New-Object System.Collections.Generic.List[object]
  if (-not (Test-Path -LiteralPath $p)) { return $list }
  $files = Get-ChildItem -LiteralPath $p -Recurse -File -Force -ErrorAction SilentlyContinue |
    Where-Object { $_.FullName -notmatch '\\(node_modules|target|dist|\.turbo|\.git|\.mimosa)\\' }
  foreach ($f in $files) {
    if ($exts -contains $f.Extension.ToLower()) { $list.Add($f) }
  }
  return $list
}

function WriteSlice([string]$slice, [string]$mod, [object[]]$files) {
  $rows = New-Object System.Collections.Generic.List[string]
  foreach ($f in $files) {
    $rel = $f.FullName.Substring($root.Length + 1)
    $rows.Add(('{0}|{1}|{2}|{3}' -f $slice, $mod, $rel, (GetLines $f.FullName)))
  }
  [IO.File]::WriteAllLines((Join-Path $inv ($slice + '.txt')), $rows, (New-Object Text.UTF8Encoding $false))
  $sum = ($rows | ForEach-Object { [int]($_ -split '\|')[3] } | Measure-Object -Sum).Sum
  Write-Output ('{0}`t{1} files`t{2} lines' -f $slice, $rows.Count, $sum)
}

$java = @('.java','.sql','.xml','.properties','.yaml','.yml')
$infraBase = "$root\server-v2\feige-infrastructure\src\main\java\com\feige\v2\infrastructure"

# infra core group
$core = @()
foreach ($d in @('db','event','rabbit','cache','http','search','ratelimit','security','realtime')) {
  $core += CollectFiles (Join-Path $infraBase $d) $java
}
$core += CollectFiles $infraBase @('.java')
WriteSlice 'B8a-infra-core' 'server-v2' $core

# infra services group
$svc = @()
foreach ($d in @('ai','channel','content','identity','mediascan','notify','observability','storage')) {
  $svc += CollectFiles (Join-Path $infraBase $d) $java
}
WriteSlice 'B8b-infra-services' 'server-v2' $svc

# infra test
WriteSlice 'B9-infra-test' 'server-v2' (CollectFiles "$root\server-v2\feige-infrastructure\src\test" @('.java','.xml','.properties','.yaml','.yml') + (CollectFiles "$root\server-v2\feige-infrastructure\src\test\resources" $java))

# other test slices
WriteSlice 'B2T-commerce-test' 'server-v2' (CollectFiles "$root\server-v2\feige-commerce\src\test" @('.java','.xml','.properties','.yaml','.yml'))
WriteSlice 'B5T-platform-test' 'server-v2' (CollectFiles "$root\server-v2\feige-platform\src\test" @('.java','.xml','.properties','.yaml','.yml'))

# db migrations
WriteSlice 'C1-db-migration' 'server-v2' (CollectFiles "$root\server-v2\feige-bootstrap\src\main\resources\db" @('.sql') + (CollectFiles "$root\server-v2\feige-bootstrap\src\test\resources\db" @('.sql')))

# contracts & shared packages
$pkg = @()
foreach ($d in @('api-contract','api-core','ui','i18n')) { $pkg += CollectFiles (Join-Path $root "packages\$d") @('.ts','.vue','.json','.yaml','.yml','.mjs','.js') }
WriteSlice 'C2-contracts' 'packages' $pkg

# frontend
WriteSlice 'F1-mini-trade' 'mini-program' (CollectFiles "$root\apps\mini-program\src\v2\pages-trade" @('.vue','.ts','.json'))
WriteSlice 'F2-mini-social' 'mini-program' (CollectFiles "$root\apps\mini-program\src\v2\pages" @('.vue','.ts','.json'))
WriteSlice 'F3-mini-infra' 'mini-program' ((CollectFiles "$root\apps\mini-program\src\v2\lowcode" @('.vue','.ts','.json')) + (CollectFiles "$root\apps\mini-program\src\v2" @('.ts','.json')) + (CollectFiles "$root\apps\mini-program\src" @('.ts','.json','.scss','.css')))

$adminA = @()
foreach ($d in @('secondhand','orders','trade','riders','errand','settings\payment','settings\withdrawals','dashboard','overview','operational-reports','rewards','approvals')) {
  $p = Join-Path "$root\apps\admin\src\v2\views" $d
  $adminA += CollectFiles $p @('.vue','.ts','.json')
}
WriteSlice 'F4-admin-trade' 'admin' $adminA

$adminAll = CollectFiles "$root\apps\admin\src\v2" @('.vue','.ts','.json','.scss','.css')
$adminArel = @{}
foreach ($f in $adminA) { $adminArel[$f.FullName] = 1 }
$adminB = @()
foreach ($f in $adminAll) { if (-not $adminArel.ContainsKey($f.FullName)) { $adminB += $f } }
WriteSlice 'F5-admin-sys' 'admin' $adminB

# scripts + ops + docs
WriteSlice 'C6-deploy-docs' 'repo' ((CollectFiles "$root\scripts\v2" @('.mjs','.js','.ts','.ps1','.sh','.yaml','.yml')) + (CollectFiles "$root\docker-v2" @('.yml','.yaml','.conf','.sh','.env','.properties','.json')) + (CollectFiles "$root\k8s-v2" @('.yaml','.yml','.properties','.json','.conf')) + (CollectFiles "$root\.github" @('.yml','.yaml','.mjs','.js')) + (CollectFiles "$root\docs\operations" @('.md')))
Write-Output 'done'
