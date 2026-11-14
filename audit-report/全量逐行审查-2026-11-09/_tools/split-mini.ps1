$ErrorActionPreference='Stop'
$inv='C:\Users\Admin\Desktop\feige-campus\audit-report\全量逐行审查-2026-11-09\_inventory'
$lines = [IO.File]::ReadAllLines((Join-Path $inv 'W1-15.txt'))
$setA = @('admin-listings','admin-orders','browse-history','favorites','followed-sellers','follows','listing-publish','offers','secondhand-order','search','dm-new')
$a=@();$b=@()
foreach($l in $lines){
  if([string]::IsNullOrWhiteSpace($l)){continue}
  $hit=$false
  foreach($k in $setA){ if($l -match ('pages-trade/'+[regex]::Escape($k)+'/')){$hit=$true} }
  if($hit){$a+=$l}else{$b+=$l}
}
[IO.File]::WriteAllLines((Join-Path $inv 'W1-15a.txt'),$a,(New-Object Text.UTF8Encoding $false))
[IO.File]::WriteAllLines((Join-Path $inv 'W1-15b.txt'),$b,(New-Object Text.UTF8Encoding $false))
function SumL($arr){ $s=0; foreach($x in $arr){ $s += [int](($x -split '\|')[3]) }; $s }
Write-Output ('W1-15a: {0} files {1} lines' -f $a.Count,(SumL $a))
Write-Output ('W1-15b: {0} files {1} lines' -f $b.Count,(SumL $b))
