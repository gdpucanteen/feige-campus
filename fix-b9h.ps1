$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$lines = New-Object System.Collections.Generic.List[string]
$raw = [System.IO.File]::ReadAllLines($f, (New-Object System.Text.UTF8Encoding($false)))
$idx = -1
for ($i = 0; $i -lt $raw.Length; $i++) {
    if ($raw[$i] -match 'catch \(Exception ignored\) \{') { $idx = $i; break }
}
if ($idx -lt 0) { Write-Output "MISS"; exit 1 }
for ($i = 0; $i -lt $raw.Length; $i++) {
    if ($i -eq $idx) {
        $lines.Add($raw[$i])
        $lines.Add("                // already registered or not registrable: ignore")
        $lines.Add("            }")
        $lines.Add("        }")
        $lines.Add("    }")
        # skip the mangled/duplicate lines that followed catch in the file
        while ($i + 1 -lt $raw.Length -and $raw[$i+1].Trim() -ne '}' -and $raw[$i+1].Trim() -ne '@Test') { $i++ }
    } else {
        $lines.Add($raw[$i])
    }
}
[System.IO.File]::WriteAllLines($f, $lines.ToArray(), (New-Object System.Text.UTF8Encoding($false)))
Write-Output "OK idx=$idx"
