$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
$utf8NoBom = New-Object System.Text.UTF8Encoding $false

# Fix line 270: "List<Long> wrongIds" without assignment
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '^\s*List<Long>\s+wrongIds\s*$') {
        Write-Host "Fixing line $($i+1): $($lines[$i])"
        $lines[$i] = '            List<Long> wrongIds = (List<Long>) result.get("wrongIds");'
    }
}

# Also fix any remaining garbled @DisplayName lines
for ($i = 0; $i -lt $lines.Count; $i++) {
    if ($lines[$i] -match '@DisplayName.*[\u3000-\u9FFF]') {
        # Check if it has garbled chars (not readable Chinese)
        $hasGarbled = $false
        foreach ($c in $lines[$i].ToCharArray()) {
            $code = [int]$c
            if ($code -ge 0x4E00 -and $code -le 0x9FFF) {
                $hasGarbled = $true
                break
            }
        }
        if ($hasGarbled) {
            # Extract method name from the void line below
            $methodLine = $lines[$i + 1]
            if ($methodLine -match 'void\s+(\w+)\s*\(') {
                $methodName = $matches[1]
                $lines[$i] = "        @DisplayName(`"$methodName`")"
                Write-Host "Fixed DisplayName at line $($i+1) -> $methodName"
            } else {
                # Try to extract from class line
                if ($methodLine -match 'class\s+(\w+)') {
                    $className = $matches[1]
                    $lines[$i] = "    @DisplayName(`"$className Tests`")"
                    Write-Host "Fixed DisplayName at line $($i+1) -> $className Tests"
                } else {
                    Write-Host "WARNING: Could not fix line $($i+1): $($lines[$i])"
                }
            }
        }
    }
}

$newContent = $lines -join "`r`n"
[System.IO.File]::WriteAllText($p, $newContent, $utf8NoBom)
Write-Host "Done"
