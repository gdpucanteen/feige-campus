$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus'
$inv  = Join-Path $root 'audit-report\全量逐行审查-2026-11-09\_inventory'

function GetLines([string]$p) { try { $raw = [IO.File]::ReadAllText($p) } catch { return -1 }; if ([string]::IsNullOrEmpty($raw)) { return 0 }; return ($raw -split "`n").Count }
function CollectFiles([string]$p, [string[]]$exts) {
  $list = New-Object System.Collections.Generic.List[object]
  if (-not (Test-Path -LiteralPath $p)) { return $list }
  foreach ($f in (Get-ChildItem -LiteralPath $p -Recurse -File -Force -ErrorAction SilentlyContinue)) {
    if ($f.FullName -match '\\(node_modules|target|dist|\.turbo|\.git|coverage|\.mimosa)\\' -and $f.FullName -notmatch '\\generated\\') { continue }
    if ($exts -contains $f.Extension.ToLower()) { $list.Add($f) }
  }
  return $list
}
function WriteUnit([string]$id, [string]$mod, [object[]]$files) {
  $rows = New-Object System.Collections.Generic.List[string]
  $seen = @{}
  foreach ($f in $files) {
    if ($seen.ContainsKey($f.FullName)) { continue }
    $seen[$f.FullName] = 1
    $rel = $f.FullName.Substring($root.Length + 1).Replace('\','/')
    $rows.Add(('{0}|{1}|{2}|{3}' -f $id, $mod, $rel, (GetLines $f.FullName)))
  }
  [IO.File]::WriteAllLines((Join-Path $inv ($id + '.txt')), $rows, (New-Object Text.UTF8Encoding $false))
  $sum = 0; foreach ($r in $rows) { $sum += [int](($r -split '\|')[3]) }
  Write-Output ('{0}`t{1} files`t{2} lines' -f $id, $rows.Count, $sum)
}

$S = "$root\server-v2"
$J = @('.java','.sql','.xml','.properties','.yaml','.yml')
$T = @('.java','.xml','.properties','.yaml','.yml','.json')
$A = @('.vue','.ts','.json','.scss','.css','.js')

WriteUnit 'W1-01' 'kernel/money/contracts' ((CollectFiles "$S\feige-kernel" $J) + (CollectFiles "$S\feige-money" $J) + (CollectFiles "$S\feige-contracts" $J))
WriteUnit 'W1-02' 'commerce-main' (CollectFiles "$S\feige-commerce\src\main" $J)
WriteUnit 'W1-03' 'social+content' ((CollectFiles "$S\feige-social" $J) + (CollectFiles "$S\feige-content" $J))
WriteUnit 'W1-04' 'identity' (CollectFiles "$S\feige-identity" $J)
WriteUnit 'W1-05' 'platform' (CollectFiles "$S\feige-platform" $J)
WriteUnit 'W1-06' 'web' ((CollectFiles "$S\feige-web\src\main" $J) + (CollectFiles "$S\feige-web\src\test" $T))
WriteUnit 'W1-07' 'infra-main' (CollectFiles "$S\feige-infrastructure\src\main" $J)
WriteUnit 'W1-08' 'infra-test+bootstrap-main' ((CollectFiles "$S\feige-infrastructure\src\test" $T) + (CollectFiles "$S\feige-bootstrap\src\main" $J))
WriteUnit 'W1-09' 'bootstrap-test+other-tests' ((CollectFiles "$S\feige-bootstrap\src\test" $T) + (CollectFiles "$S\feige-identity\src\test" $T) + (CollectFiles "$S\feige-social\src\test" $T) + (CollectFiles "$S\feige-content\src\test" $T) + (CollectFiles "$S\feige-kernel\src\test" $T) + (CollectFiles "$S\feige-money\src\test" $T) + (CollectFiles "$S\feige-contracts\src\test" $T))
WriteUnit 'W1-11' 'commerce-test+platform-test' ((CollectFiles "$S\feige-commerce\src\test" $T) + (CollectFiles "$S\feige-platform\src\test" $T))
WriteUnit 'W1-12' 'db-migration+deploy-docs' ((CollectFiles "$S\feige-bootstrap\src\main\resources\db" @('.sql')) + (CollectFiles "$S\feige-bootstrap\src\test\resources\db" @('.sql')) + (CollectFiles "$root\scripts\v2" @('.mjs','.js','.ts','.ps1','.sh')) + (CollectFiles "$root\docker-v2" @('.yml','.yaml','.conf','.sh','.env','.properties','.json','.example')) + (CollectFiles "$root\k8s-v2" @('.yaml','.yml','.properties','.json','.conf','.md')) + (CollectFiles "$root\.github" @('.yml','.yaml','.mjs','.js')) + (CollectFiles "$root\docs\operations" @('.md')))
WriteUnit 'W1-13' 'api-contract' (CollectFiles "$root\packages\api-contract" @('.ts','.json','.yaml','.yml','.mjs','.js'))
WriteUnit 'W1-14' 'i18n+api-core+ui' ((CollectFiles "$root\packages\i18n" @('.ts','.json','.yaml','.yml','.mjs','.js')) + (CollectFiles "$root\packages\api-core" @('.ts','.json','.yaml','.yml','.mjs','.js')) + (CollectFiles "$root\packages\ui" @('.ts','.vue','.json','.yaml','.yml','.mjs','.js')))
WriteUnit 'W1-15' 'mini-trade' (CollectFiles "$root\apps\mini-program\src\v2\pages-trade" $A)
WriteUnit 'W1-16' 'mini-pages' (CollectFiles "$root\apps\mini-program\src\v2\pages" $A)
$miniInfra = @()
foreach ($d in @('lowcode','services','shared','stores','i18n','payments')) { $miniInfra += CollectFiles "$root\apps\mini-program\src\v2\$d" $A }
$miniInfra += CollectFiles "$root\apps\mini-program\src\v2" @('.ts','.json','.scss','.css','.vue')
$miniInfra += CollectFiles "$root\apps\mini-program\src" @('.ts','.json','.scss','.css')
WriteUnit 'W1-17' 'mini-infra' $miniInfra

$adminA = @()
foreach ($d in @('secondhand','orders','trade','riders','errand','dashboard','overview','operational-reports','rewards','approvals','settings')) { $adminA += CollectFiles "$root\apps\admin\src\v2\views\$d" $A }
WriteUnit 'W1-18' 'admin-trade' $adminA
$adminAll = CollectFiles "$root\apps\admin\src\v2" $A
$seenA = @{}; foreach ($f in $adminA) { $seenA[$f.FullName] = 1 }
$adminB = @(); foreach ($f in $adminAll) { if (-not $seenA.ContainsKey($f.FullName)) { $adminB += $f } }
$adminB += CollectFiles "$root\apps\admin\src" @('.ts','.vue','.json','.scss','.css','.js')
WriteUnit 'W1-19' 'admin-sys+shell' $adminB
Write-Output 'unit inventory done'
