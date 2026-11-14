$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus'
$inv  = Join-Path $root 'audit-report\全量逐行审查-2026-11-09\_inventory'

function GetLines([string]$p) { try { $raw = [IO.File]::ReadAllText($p) } catch { return -1 }; if ([string]::IsNullOrEmpty($raw)) { return 0 }; return ($raw -split "`n").Count }
function CollectFiles([string]$p, [string[]]$exts, [switch]$NoRecurse) {
  $list = New-Object System.Collections.Generic.List[object]
  if (-not (Test-Path -LiteralPath $p)) { return $list }
  $files = Get-ChildItem -LiteralPath $p -File -Force -ErrorAction SilentlyContinue
  if (-not $NoRecurse) { $files = Get-ChildItem -LiteralPath $p -Recurse -File -Force -ErrorAction SilentlyContinue }
  foreach ($f in $files) {
    if ($f.FullName -match '\\(node_modules|target|dist|\.turbo|\.git|coverage)\\' -and -not ($f.FullName -match '\\generated\\')) { continue }
    if ($exts -contains $f.Extension.ToLower()) { $list.Add($f) }
  }
  return $list
}
function WriteSlice([string]$slice, [string]$mod, [object[]]$files) {
  $rows = New-Object System.Collections.Generic.List[string]
  $seen = @{}
  foreach ($f in $files) {
    if ($seen.ContainsKey($f.FullName)) { continue }
    $seen[$f.FullName] = 1
    $rel = $f.FullName.Substring($root.Length + 1).Replace('\','/')
    $rows.Add(('{0}|{1}|{2}|{3}' -f $slice, $mod, $rel, (GetLines $f.FullName)))
  }
  [IO.File]::WriteAllLines((Join-Path $inv ($slice + '.txt')), $rows, (New-Object Text.UTF8Encoding $false))
  $sum = 0; foreach ($r in $rows) { $sum += [int](($r -split '\|')[3]) }
  Write-Output ('{0} | {1} files | {2} lines' -f $slice, $rows.Count, $sum)
}

$java = @('.java','.sql','.xml','.properties','.yaml','.yml')
$infra = "$root\server-v2\feige-infrastructure\src\main\java\com\feige\v2\infrastructure"

# B8a/B8b: db repositories split
$dbA = @()
foreach ($d in @('commerce','money','identity')) { $dbA += CollectFiles (Join-Path $infra "db\$d") $java }
$dbA += CollectFiles (Join-Path $infra 'db') $java -NoRecurse
WriteSlice 'B8a-infra-db-core' 'server-v2' $dbA

$dbB = @()
foreach ($d in @('platform','content','social')) { $dbB += CollectFiles (Join-Path $infra "db\$d") $java }
WriteSlice 'B8b-infra-db-biz' 'server-v2' $dbB

$infraMid = @()
foreach ($d in @('cache','event','rabbit','http','search','ratelimit','security','realtime','ai','channel','content','identity','mediascan','notify','observability','storage')) {
  $infraMid += CollectFiles (Join-Path $infra $d) $java
}
WriteSlice 'B8c-infra-mid' 'server-v2' $infraMid

# frontend F3: mini v2 minus pages/pages-trade
$f3 = @()
foreach ($d in @('lowcode','services','shared','stores','i18n','payments')) { $f3 += CollectFiles (Join-Path $root "apps\mini-program\src\v2\$d") @('.vue','.ts','.json','.scss','.css') }
$f3 += CollectFiles "$root\apps\mini-program\src\v2" @('.ts','.json','.scss','.css') -NoRecurse
WriteSlice 'F3-mini-infra' 'mini-program' $f3

# C2 split: contracts vs i18n/api-core
WriteSlice 'C2a-contracts' 'packages' (CollectFiles "$root\packages\api-contract" @('.ts','.json','.yaml','.yml','.mjs','.js'))
$c2b = @()
foreach ($d in @('api-core','ui','i18n')) { $c2b += CollectFiles (Join-Path $root "packages\$d") @('.ts','.json','.yaml','.yml','.mjs','.js') }
WriteSlice 'C2b-i18n-shared' 'packages' $c2b

# C6 deploy/docs (exclude V1 docker/)
$c6 = @()
foreach ($d in @('scripts\v2','docker-v2','k8s-v2','.github')) { $c6 += CollectFiles (Join-Path $root $d) @('.mjs','.js','.ts','.ps1','.sh','.yaml','.yml','.conf','.properties','.json','.env','.example') }
$c6 += CollectFiles "$root\docs\operations" @('.md')
WriteSlice 'C6-deploy-docs' 'repo' $c6
Write-Output 'inventory3 done'
