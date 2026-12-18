param([Parameter(Mandatory)][ValidateSet('up','down','rebuild','status')][string]$Action, [switch]$Broker)
$ErrorActionPreference='Stop'
$project = 'paylink-strict-27432'
$composeArgs = @('-p',$project,'-f','docker-compose.yml','-f','docker-compose.mocks.yml','-f','scripts/performance/docker-compose.strict.yml')
$state = Join-Path $PSScriptRoot '.env.strict'
if ($Action -eq 'up') {
    if (Test-Path -LiteralPath $state) { throw 'Existing strict environment found' }
    $existing = docker compose ls -a --filter "name=$project" --quiet
    if ($LASTEXITCODE -ne 0 -or $existing -or (docker volume ls -q --filter "name=$project")) { throw 'Use a new project' }
    @("POSTGRES_PASSWORD=$([guid]::NewGuid().ToString('N'))","TOPUPNET_MOCK_CALLBACK_SECRET=$([guid]::NewGuid().ToString('N'))") | Set-Content -Encoding ascii -LiteralPath $state
    if ($Broker) { Add-Content -Encoding ascii -LiteralPath $state -Value "PAYLINK_BROKER_PASSWORD=$([guid]::NewGuid().ToString('N'))" }
}
Get-Content -LiteralPath $state | ForEach-Object {
    if ($_ -notmatch '^(POSTGRES_PASSWORD|TOPUPNET_MOCK_CALLBACK_SECRET|PAYLINK_BROKER_PASSWORD)=([0-9a-f]{32})$') { throw 'Invalid fixture environment' }
    if ($Matches[1] -eq 'PAYLINK_BROKER_PASSWORD') { $composeArgs += @('-f','docker-compose.broker.yml') }
    [System.Environment]::SetEnvironmentVariable($Matches[1], $Matches[2], 'Process')
}
$env:POSTGRES_DB = 'strict_perf'
$env:POSTGRES_USER = 'strict_perf'
$env:PAYLINK_API_IMAGE = 'paylink-strict-api:27432'
$env:AQUACO_MOCK_IMAGE = 'paylink-strict-water:27432'
$env:TOPUPNET_MOCK_IMAGE = 'paylink-strict-mobile:27432'
$env:ELECTROCO_MOCK_IMAGE = 'paylink-strict-electric:27432'
$env:CARD_PROVIDER_MOCK_IMAGE = 'paylink-strict-card:27432'
switch ($Action) {
    'up' { docker compose @composeArgs up -d --build --wait --wait-timeout 240 }
    'status' { docker compose @composeArgs ps }
    'rebuild' { docker compose @composeArgs up -d --build --no-deps --wait --wait-timeout 240 api }
    'down' {
        docker compose @composeArgs down --volumes
        if ($LASTEXITCODE -eq 0) {
            Remove-Item -LiteralPath $state
            Get-ChildItem -LiteralPath $PSScriptRoot -File -Force | Where-Object {
                $_.Name -eq '.env.strict-users' -or $_.Name -match '^\.env\.quotes-[a-z0-9]+$'
            } | Remove-Item
        }
    }
}
exit $LASTEXITCODE
