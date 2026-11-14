$ErrorActionPreference = 'Stop'
$root = 'C:\Users\Admin\Desktop\feige-campus'
$out  = Join-Path $root 'audit-report\全量逐行审查-2026-11-09'
$inv  = Join-Path $out '_inventory'
New-Item -ItemType Directory -Force -Path $inv | Out-Null

function GetLines([string]$p) {
  try { $raw = [IO.File]::ReadAllText($p) } catch { return -1 }
  if ([string]::IsNullOrEmpty($raw)) { return 0 }
  return ($raw -split "`n").Count
}

function EmitRows([string]$slice, [string]$mod, [string[]]$paths, [string[]]$exts) {
  $rows = New-Object System.Collections.Generic.List[string]
  foreach ($p in $paths) {
    if (-not (Test-Path -LiteralPath $p)) { continue }
    $files = Get-ChildItem -LiteralPath $p -Recurse -File -Force -ErrorAction SilentlyContinue |
      Where-Object { $_.FullName -notmatch '\\(node_modules|target|dist|\.turbo|\.git)\\' -and $exts -contains $_.Extension.ToLower() }
    foreach ($f in $files) {
      $rel = $f.FullName.Substring($root.Length + 1)
      $rows.Add(('{0}|{1}|{2}|{3}' -f $slice, $mod, $rel, (GetLines $f.FullName)))
    }
  }
  return $rows
}

$spec = @(
  @{ s='B1-kernel-money-contracts'; m='server-v2'; p=@("$root\server-v2\feige-kernel","$root\server-v2\feige-money","$root\server-v2\feige-contracts"); e=@('.java','.sql','.xml','.properties','.yaml','.yml') },
  @{ s='B2-commerce'; m='server-v2'; p=@("$root\server-v2\feige-commerce"); e=@('.java','.sql','.xml','.properties','.yaml','.yml') },
  @{ s='B3-social-content'; m='server-v2'; p=@("$root\server-v2\feige-social","$root\server-v2\feige-content"); e=@('.java','.sql','.xml','.properties','.yaml','.yml') },
  @{ s='B4-identity'; m='server-v2'; p=@("$root\server-v2\feige-identity"); e=@('.java','.sql','.xml','.properties','.yaml','.yml') },
  @{ s='B5-platform'; m='server-v2'; p=@("$root\server-v2\feige-platform"); e=@('.java','.sql','.xml','.properties','.yaml','.yml') },
  @{ s='B6-web-main'; m='server-v2'; p=@("$root\server-v2\feige-web\src\main"); e=@('.java','.sql','.xml','.properties','.yaml','.yml') },
  @{ s='B7-web-test'; m='server-v2'; p=@("$root\server-v2\feige-web\src\test"); e=@('.java','.xml','.properties','.yaml','.yml') },
  @{ s='B8a-infra-core'; m='server-v2'; p=@("$root\server-v2\feige-infrastructure"); e=@('.java','.sql','.xml','.properties','.yaml','.yml') },
  @{ s='B10-bootstrap'; m='server-v2'; p=@("$root\server-v2\feige-bootstrap"); e=@('.java','.xml','.properties','.yaml','.yml','.conf') }
)

foreach ($s in $spec) {
  $rows = EmitRows $s.s $s.m $s.p $s.e
  $file = Join-Path $inv ($s.s + '.txt')
  [IO.File]::WriteAllLines($file, $rows, (New-Object Text.UTF8Encoding $false))
  Write-Output ("{0}`t{1} rows" -f $s.s, $rows.Count)
}

# infra split: main java core vs integrations
$infraMain = "$root\server-v2\feige-infrastructure\src\main\java\com\feige\v2\infrastructure"
$coreSub = @('persistence','db','jooq','outbox','transaction','idempotency','metrics','observability','logging','audit')
Write-Output '--- infra subdirs ---'
Get-ChildItem -LiteralPath $infraMain -Directory -Force | ForEach-Object { Write-Output $_.Name }
