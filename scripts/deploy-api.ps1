# Deploys the latest commit on GitHub's main branch to Render and waits for it to go live.
# Check that GitHub's checks passed first. Needs RENDER_API_KEY in .env.deploy.
$ErrorActionPreference = 'Stop'
# Filled in when StockPilot's Render service is created (milestone 9).
$service = ''
if (-not $service) { throw 'StockPilot has no Render service yet.' }
$line = Get-Content (Join-Path $PSScriptRoot '..\.env.deploy') | Where-Object { $_ -like 'RENDER_API_KEY=*' }
$headers = @{ Authorization = 'Bearer ' + $line.Substring('RENDER_API_KEY='.Length).Trim() }
$url = "https://api.render.com/v1/services/$service/deploys"

$deploy = Invoke-RestMethod -Method Post -Uri $url -Headers $headers -ContentType 'application/json' -Body '{}'
Write-Host "Deploying $($deploy.commit.id.Substring(0, 7))..."
do {
    Start-Sleep -Seconds 10
    # A dropped connection here doesn't stop the deploy, so keep asking.
    try { $status = (Invoke-RestMethod -Uri "$url/$($deploy.id)" -Headers $headers).status }
    catch { Write-Host "Couldn't check ($($_.Exception.Message)); trying again."; $status = 'in_progress' }
} while ($status -match 'created|queued|in_progress')
Write-Host "Result: $status"
if ($status -ne 'live') { exit 1 }
