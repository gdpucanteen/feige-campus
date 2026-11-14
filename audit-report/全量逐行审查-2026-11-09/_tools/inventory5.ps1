$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus'
$inv  = Join-Path $root 'audit-report\全量逐行审查-2026-11-09\_inventory'
function GetLines([string]$p) { try { $raw = [IO.File]::ReadAllText($p) } catch { return -1 }; if ([string]::IsNullOrEmpty($raw)) { return 0 }; return ($raw -split "`n").Count }
function CollectFiles([string]$p, [string[]]$exts, [switch]$TopOnly) {
  $list = New-Object System.Collections.Generic.List[object]
  if (-not (Test-Path -LiteralPath $p)) { return $list }
  $files = Get-ChildItem -LiteralPath $p -File -Force -ErrorAction SilentlyContinue
  if (-not $TopOnly) { $files = Get-ChildItem -LiteralPath $p -Recurse -File -Force -ErrorAction SilentlyContinue }
  foreach ($f in $files) {
    if ($f.FullName -match '\\(node_modules|dist|\.turbo|coverage|\.mimosa)\\' -and $f.FullName -notmatch '\\generated\\') { continue }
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
$T = @('.java','.xml','.properties','.yaml','.yml','.json')
$A = @('.vue','.ts','.json','.scss','.css','.js')

WriteUnit 'W1-09' 'bootstrap-test+core-tests' ((CollectFiles "$S\feige-bootstrap\src\test" $T) + (CollectFiles "$S\feige-kernel\src\test" $T) + (CollectFiles "$S\feige-money\src\test" $T) + (CollectFiles "$S\feige-contracts\src\test" $T))

# mini infra: no pages
$mini = @()
foreach ($d in @('lowcode','services','shared','stores','i18n','payments')) { $mini += CollectFiles "$root\apps\mini-program\src\v2\$d" $A }
$mini += CollectFiles "$root\apps\mini-program\src\v2" $A -TopOnly
foreach ($d in @('assets','build','custom-tab-bar')) { $mini += CollectFiles "$root\apps\mini-program\src\$d" $A }
$mini += CollectFiles "$root\apps\mini-program\src" $A -TopOnly
WriteUnit 'W1-17' 'mini-infra' $mini

# admin sys + shell
$adminA = @()
foreach ($d in @('secondhand','orders','trade','riders','errand','dashboard','overview','operational-reports','rewards','approvals','settings')) { $adminA += CollectFiles "$root\apps\admin\src\v2\views\$d" $A }
$seenA = @{}; foreach ($f in $adminA) { $seenA[$f.FullName] = 1 }
$adminAll = CollectFiles "$root\apps\admin\src\v2" $A
$adminB = @()
foreach ($f in $adminAll) { if (-not $seenA.ContainsKey($f.FullName)) { $adminB += $f } }
$adminB += CollectFiles "$root\apps\admin\src" $A -TopOnly
foreach ($d in @('layout','router','stores','styles','utils','test')) { $adminB += CollectFiles "$root\apps\admin\src\$d" $A }
WriteUnit 'W1-19' 'admin-sys+shell' $adminB
Write-Output 'fix done'
