$hostsPath = 'C:\Windows\System32\drivers\etc\hosts'
$content = Get-Content $hostsPath
$entries = @(
    '',
    '# Docker Hub IPv4 forcing (avoid IPv6 timeout)',
    '199.193.116.105 registry-1.docker.io',
    '199.59.149.202 auth.docker.io',
    '31.13.91.6 production.cloudflare.docker.com'
)
$needAdd = $entries | Where-Object { $_ -ne '' -and ($content -notcontains $_) }
if ($needAdd.Count -gt 0) {
    $newContent = $content + $needAdd
    Set-Content -Path $hostsPath -Value $newContent -Encoding ASCII -Force
    Write-Output "Added entries: $($needAdd -join ', ')"
} else {
    Write-Output 'All entries already exist'
}
Get-Content $hostsPath | Select-String 'docker'
