$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$lines = [System.IO.File]::ReadAllLines($f, (New-Object System.Text.UTF8Encoding($false)))
$idx = -1
for ($i = 0; $i -lt $lines.Length; $i++) {
    if ($lines[$i] -match 'catch \(Exception ignored\) \{') { $idx = $i; break }
}
if ($idx -lt 0) { Write-Output "MISS"; exit 1 }
$next = $lines[$idx+1]
# the mangled comment line must be replaced: it contains "//" plus a trailing "}"
$lines[$idx+1] = "                // already registered or not registrable: ignore"
# ensure a closing brace for catch exists right after
if (-not $lines[$idx+2].Trim().StartsWith('}')) {
    # append closing brace by inserting a line
    $newLines = New-Object System.Collections.Generic.List[string]
    for ($i = 0; $i -lt $lines.Length; $i++) {
        $newLines.Add($lines[$i])
        if ($i -eq $idx+1) { $newLines.Add("            }") }
    }
    $lines = $newLines.ToArray()
} elseif ($lines[$idx+2].Trim() -ne '}') {
    $lines[$idx+2] = "            }"
}
[System.IO.File]::WriteAllLines($f, $lines, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "OK idx=$idx next=[$next]"
