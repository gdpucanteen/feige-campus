# 修复 Java 源文件：
# 1. 开头缺少 'p'（ackage → package）
# 2. 开头有 UTF-8 BOM（EF BB BF）
$sourceDir = 'C:\Users\Admin\Desktop\feige-campus\server'
$javaFiles = Get-ChildItem -Path $sourceDir -Filter '*.java' -Recurse
$fixedP = 0
$fixedBom = 0

foreach ($file in $javaFiles) {
    $bytes = [System.IO.File]::ReadAllBytes($file.FullName)
    $modified = $false

    if ($bytes.Length -eq 0) { continue }

    # 检查 BOM (EF BB BF)
    if ($bytes.Length -ge 3 -and $bytes[0] -eq 0xEF -and $bytes[1] -eq 0xBB -and $bytes[2] -eq 0xBF) {
        $bytes = $bytes[3..($bytes.Length - 1)]
        $modified = $true
        $fixedBom++
        Write-Output "REMOVED_BOM: $($file.FullName)"
    }

    # 检查开头是否为 'ackage'（缺少 'p'）
    if ($bytes.Length -ge 6 -and $bytes[0] -eq 0x61 -and $bytes[1] -eq 0x63 -and $bytes[2] -eq 0x6B -and $bytes[3] -eq 0x61 -and $bytes[4] -eq 0x67 -and $bytes[5] -eq 0x65) {
        # 在开头添加 'p' (0x70)
        $newBytes = New-Object byte[] ($bytes.Length + 1)
        $newBytes[0] = 0x70
        [Array]::Copy($bytes, 0, $newBytes, 1, $bytes.Length)
        $bytes = $newBytes
        $modified = $true
        $fixedP++
        Write-Output "ADDED_P: $($file.FullName)"
    }

    if ($modified) {
        [System.IO.File]::WriteAllBytes($file.FullName, $bytes)
    }
}

Write-Output "===SUMMARY==="
Write-Output "Total files: $($javaFiles.Count)"
Write-Output "Added 'p': $fixedP"
Write-Output "Removed BOM: $fixedBom"
