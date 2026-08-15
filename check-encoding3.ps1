$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
Write-Host "File size: $($bytes.Length)"

# Check if file has BOM
if ($bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF) {
    Write-Host "File has UTF-8 BOM"
} else {
    Write-Host "File has no BOM"
}

# Try to decode as UTF-8 and check for errors
$utf8 = [System.Text.Encoding]::UTF8
$utf8Decoder = $utf8.GetDecoder()
try {
    $content = $utf8.GetString($bytes)
    $lines = $content -split "`r`n"
    Write-Host "UTF-8 decode: $($lines.Count) lines"
    # Check for replacement chars
    $replCount = ($content.ToCharArray() | Where-Object { [int]$_ -eq 0xFFFD }).Count
    Write-Host "Replacement chars (U+FFFD): $replCount"
    if ($replCount -gt 0) {
        Write-Host "File is NOT valid UTF-8"
    }
} catch {
    Write-Host "UTF-8 decode failed: $_"
}

# Try GBK decode
$gbk = [System.Text.Encoding]::GetEncoding('GBK')
$gbkContent = $gbk.GetString($bytes)
$gbkLines = $gbkContent -split "`r`n"
Write-Host "GBK decode: $($gbkLines.Count) lines"
# Show line 68-69 in GBK
Write-Host "Line 68 (GBK): $($gbkLines[67])"
Write-Host "Line 69 (GBK): $($gbkLines[68])"
