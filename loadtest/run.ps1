# 부하 테스트 실행. 대상은 로컬 8090 포트로 고정이다. 운영 서버에는 돌리지 않는다.
# 예: .\loadtest\run.ps1 walk        .\loadtest\run.ps1 browse -Users 50 -Seconds 30
param(
    [Parameter(Mandatory)][ValidateSet('walk', 'browse')][string]$Scenario,
    [int]$Batches = 360,
    [ValidateRange(1, 2)][int]$Walkers = 1,
    [int]$Users = 30,
    [int]$Seconds = 30,
    [string]$JMeterHome = $(if ($env:JMETER_HOME) { $env:JMETER_HOME } else { "$HOME\apache-jmeter-5.6.3" })
)
$ErrorActionPreference = 'Stop'
$jmeter = Join-Path $JMeterHome 'bin\jmeter.bat'
if (-not (Test-Path $jmeter)) { throw "JMeter를 찾지 못했습니다: $jmeter" }
try { Invoke-RestMethod 'http://localhost:8090/api/alerts' -TimeoutSec 5 | Out-Null }
catch { throw '테스트 서버가 꺼져 있습니다. 먼저 실행하세요: docker compose -f loadtest/compose.yaml up -d --build' }

$out = Join-Path $PSScriptRoot ("results\{0}-{1}" -f $Scenario, (Get-Date -Format 'yyyyMMdd-HHmmss'))
New-Item -ItemType Directory -Force $out | Out-Null
& $jmeter -n -t "$PSScriptRoot\$Scenario.jmx" -l "$out\result.jtl" -j "$out\jmeter.log" -e -o "$out\report" `
    "-Jbatches=$Batches" "-Jwalkers=$Walkers" "-Jusers=$Users" "-Jseconds=$Seconds" | Out-Null
if ($LASTEXITCODE -ne 0) { throw "JMeter 실행 실패. 로그: $out\jmeter.log" }

$rows = Import-Csv "$out\result.jtl"
$rows | Where-Object label -notlike '준비*' | Group-Object label | ForEach-Object {
    $ms = @($_.Group | ForEach-Object { [int]$_.elapsed } | Sort-Object)
    [pscustomobject]@{
        '요청'      = $_.Name
        '횟수'      = $ms.Count
        '실패'      = @($_.Group | Where-Object success -ne 'true').Count
        '평균ms'    = [math]::Round(($ms | Measure-Object -Average).Average, 1)
        '95%ms'     = $ms[[math]::Ceiling($ms.Count * 0.95) - 1]
        '최대ms'    = $ms[-1]
    }
} | Format-Table -AutoSize

if ($Scenario -eq 'walk' -and $Batches -ge 40) {
    $saves = @($rows | Where-Object label -eq '위치 5개 저장')
    # 첫 10번은 서버가 막 데워지는 때라 뺀다
    $first = ($saves | Select-Object -Skip (10 * $Walkers) -First 10 | Measure-Object elapsed -Average).Average
    $last = ($saves | Select-Object -Last 10 | Measure-Object elapsed -Average).Average
    '위치 저장 한 번: 초반 {0:N0}ms -> 마지막 {1:N0}ms ({2:N1}배)' -f $first, $last, ($last / $first)
}
"보고서: $out\report\index.html"
