$f = "C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\ServiceGapBatch9Test.java"
$c = [System.IO.File]::ReadAllText($f)

$pairs = @(
    @('AIModerationClient.ModerationResult result = client.moderate("test content", "comment");',
      'com.feige.service.ai.ModerationResult result = client.moderate("test content", "comment");'),
    @('assertFalse(result.isApproved());',
      'assertEquals(com.feige.service.ai.ModerationResult.Decision.REJECTED, result.getDecision());'),
    @('party.setId("p1");',
      'party.setId(1);'),
    @('RiderBalanceRecordMapper rbrMapper = mock(RiderBalanceRecordMapper.class);',
      'RiderBalanceRecordService rbrService = mock(RiderBalanceRecordService.class);'),
    @('WalletServiceImpl svc = new WalletServiceImpl(errandRiderService, rbrMapper, userWalletService,',
      'WalletServiceImpl svc = new WalletServiceImpl(errandRiderService, rbrService, userWalletService,'),
    @('when(rbrMapper.insert(any())).thenReturn(1);',
      'when(rbrService.save(any(com.feige.service.domain.errand.entity.RiderBalanceRecord.class))).thenReturn(true);')
)
foreach ($p in $pairs) {
    if (-not $c.Contains($p[0])) { Write-Output ("NOT FOUND: " + $p[0].Substring(0, [Math]::Min(70, $p[0].Length))) ; continue }
    $c = $c.Replace($p[0], $p[1])
}
[System.IO.File]::WriteAllText($f, $c, (New-Object System.Text.UTF8Encoding($false)))
Write-Output "DONE"
