$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$lines = [System.IO.File]::ReadAllLines($f, (New-Object System.Text.UTF8Encoding($false)))
$target = -1
for ($i = 0; $i -lt $lines.Length; $i++) {
    if ($lines[$i] -match 'Class<\?>\[\] entities = \{' -and $lines[$i] -notmatch '^\s+Class') { $target = $i; break }
    if ($lines[$i].Trim() -match 'entities = \{' -and $lines[$i].Length -gt 80) { $target = $i; break }
}
if ($target -lt 0) { Write-Output "MISS"; exit 1 }
# rebuild this line: keep the entities declaration only (the rest was mangled comment)
$lines[$target] = "        Class<?>[] entities = {"
[System.IO.File]::WriteAllLines($f, $lines, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "OK line=$target"
