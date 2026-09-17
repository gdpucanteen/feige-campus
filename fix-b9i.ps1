$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$raw = New-Object System.Collections.Generic.List[string]
$src = [System.IO.File]::ReadAllLines($f, (New-Object System.Text.UTF8Encoding($false)))
# find the block: comment line + "            }" + "        }" + "    }" + possible stray "        }" + "    }"
$i = 0
while ($i -lt $src.Length) {
    if ($src[$i] -match 'already registered or not registrable') {
        # keep this line, then expect 3 closing braces; drop any extra brace-only lines until a blank line or @Test/comment
        $raw.Add($src[$i])
        $j = $i + 1
        $kept = 0
        while ($j -lt $src.Length) {
            if ($src[$j].Trim() -eq '}') {
                if ($kept -lt 3) { $raw.Add($src[$j]); $kept++ }
                $j++
            } else { break }
        }
        $i = $j
        continue
    }
    $raw.Add($src[$i])
    $i++
}
[System.IO.File]::WriteAllLines($f, $raw.ToArray(), (New-Object System.Text.UTF8Encoding($false)))
Write-Output "OK"
