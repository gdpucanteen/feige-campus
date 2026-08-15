$p = 'C:\Users\Admin\Desktop\feige-campus\server\feige-service\src\test\java\com\feige\service\FinalUncoveredServicesTest.java'
$bytes = [System.IO.File]::ReadAllBytes($p)
$content = [System.Text.Encoding]::UTF8.GetString($bytes)
$lines = $content -split "`r`n"
$utf8NoBom = New-Object System.Text.UTF8Encoding $false

# Replace all @DisplayName lines with English equivalents
$replacements = @{
    63 = '@DisplayName("Final Uncovered Service Tests")'
    69 = '    @DisplayName("AITokenServiceImpl Tests")'
    82 = '        @DisplayName("getAITokenByUserId-null returns null")'
    88 = '        @DisplayName("getAITokenByUserId-not exists auto create")'
    99 = '        @DisplayName("getAITokenByUserId-normal returns token")'
    111 = '        @DisplayName("getAITokenByUserId-concurrent duplicate requery")'
    125 = '        @DisplayName("consumeToken-success returns true")'
    132 = '        @DisplayName("consumeToken-insufficient throws")'
    139 = '        @DisplayName("rechargeToken-normal success")'
    152 = '        @DisplayName("rechargeToken-not exists auto create")'
    162 = '        @DisplayName("getStats-normal returns data")'
    173 = '        @DisplayName("getStats-exception returns error")'
    182 = '        @DisplayName("consumeToken-zero amount")'
    192 = '    @DisplayName("ExamineQuestionServiceImpl Tests")'
    204 = '        @DisplayName("getQuestions-count less than 1 corrected to 1")'
    213 = '        @DisplayName("getQuestions-count greater than 50 corrected to 50")'
    222 = '        @DisplayName("getQuestions-normal hides correct answer")'
    239 = '        @DisplayName("submitAnswers-all correct passed")'
    256 = '        @DisplayName("submitAnswers-null answer marked wrong")'
    275 = '        @DisplayName("submitAnswers-question not found skip")'
    288 = '        @DisplayName("submitAnswers-question inactive skip")'
    304 = '        @DisplayName("submitAnswers-case insensitive match")'
    320 = '        @DisplayName("adminCreate-normal")'
    332 = '        @DisplayName("adminUpdate-normal")'
    342 = '        @DisplayName("adminDelete-normal")'
    349 = '        @DisplayName("adminPage-normal")'
    360 = '    @DisplayName("RiderBalanceRecordServiceImpl Tests")'
    372 = '        @DisplayName("save-normal")'
    382 = '        @DisplayName("pageByUser-normal")'
    393 = '        @DisplayName("pageByUser-empty")'
    404 = '        @DisplayName("save-null record")'
    411 = '        @DisplayName("pageByUser-page 2")'
    422 = '        @DisplayName("save-full fields")'
    437 = '        @DisplayName("pageByUser-large page")'
    446 = '        @DisplayName("save-negative amount")'
    456 = '        @DisplayName("pageByUser-empty userId")'
    465 = '        @DisplayName("save-multiple records")'
    476 = '        @DisplayName("pageByUser-total records")'
    489 = '    @DisplayName("PaymentCompensationServiceImpl Tests")'
    502 = '        @DisplayName("recordCompensation-normal")'
    510 = '        @DisplayName("recordCompensation-zero amount")'
    518 = '        @DisplayName("findPending-normal")'
    531 = '        @DisplayName("findPending-empty")'
    542 = '        @DisplayName("markCompensated-normal")'
    549 = '        @DisplayName("incrementRetryCount-normal")'
    556 = '        @DisplayName("recordCompensation-null failReason")'
    564 = '        @DisplayName("findPending-limit 1")'
    575 = '        @DisplayName("markCompensated-null id")'
    582 = '        @DisplayName("recordCompensation-full fields")'
    596 = '        @DisplayName("incrementRetryCount-multiple")'
    609 = '    @DisplayName("UserRatingServiceImpl Tests")'
    621 = '        @DisplayName("getByObjectAndUser-normal")'
    630 = '        @DisplayName("getByObjectAndUser-not found")'
    637 = '        @DisplayName("save-normal")'
    647 = '        @DisplayName("getScoreAggregate-normal")'
    659 = '        @DisplayName("getScoreAggregate-empty")'
    666 = '        @DisplayName("listByObject-normal")'
    677 = '        @DisplayName("getById-normal")'
    686 = '        @DisplayName("getById-not found")'
    693 = '        @DisplayName("incrementLikeCount-normal")'
    700 = '        @DisplayName("decrementLikeCount-normal")'
    707 = '        @DisplayName("listByObject-empty")'
    717 = '    @DisplayName("SearchServiceImpl Tests")'
    734 = '        @DisplayName("searchContent-ES unavailable fallback MySQL")'
    746 = '        @DisplayName("searchContent-ES available returns ES result")'
    760 = '        @DisplayName("searchContent-ES exception fallback MySQL")'
    773 = '        @DisplayName("suggest-cache hit")'
    782 = '        @DisplayName("suggest-cache miss ES available")'
    794 = '        @DisplayName("suggest-ES unavailable fallback MySQL")'
    809 = '        @DisplayName("hotKeywords-cache hit")'
    817 = '        @DisplayName("hotKeywords-cache miss MySQL")'
    831 = '        @DisplayName("globalSearch-normal")'
    850 = '        @DisplayName("getHotContents-normal")'
    862 = '        @DisplayName("searchUserContent-normal")'
    870 = '        @DisplayName("searchHistory-normal")'
}

foreach ($lineNum in $replacements.Keys) {
    $idx = $lineNum - 1
    if ($idx -lt $lines.Count) {
        $lines[$idx] = $replacements[$lineNum]
    }
}

$newContent = $lines -join "`r`n"
[System.IO.File]::WriteAllText($p, $newContent, $utf8NoBom)
Write-Host "Done - replaced $($replacements.Count) DisplayName annotations"
