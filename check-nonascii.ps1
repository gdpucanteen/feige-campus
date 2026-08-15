$bytes = [System.IO.File]::ReadAllBytes('C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java')
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
Write-Host "Total lines: $($lines.Count)"
# Check lines 710-720
for ($i = 710; $i -lt 720; $i++) {
    $line = $lines[$i]
    $nonAscii = ($line.ToCharArray() | Where-Object { [int]$_ -gt 127 }).Count
    Write-Host "Line $($i+1): nonAscii=$nonAscii | $line"
}
# Find all lines with non-ASCII chars
$nonAsciiLines = @()
for ($i = 0; $i -lt $lines.Count; $i++) {
    $line = $lines[$i]
    $hasNonAscii = $false
    foreach ($c in $line.ToCharArray()) {
        if ([int]$c -gt 127) { $hasNonAscii = $true; break }
    }
    if ($hasNonAscii) { $nonAsciiLines += ($i + 1) }
}
Write-Host "Lines with non-ASCII: $($nonAsciiLines -join ', ')"
