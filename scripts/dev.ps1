# Starts StockPilot for local development in two windows, then opens it in the browser.
# Close either window to stop that part.
#
#   powershell -ExecutionPolicy Bypass -File scripts\dev.ps1
$root = Split-Path $PSScriptRoot -Parent

if (-not (Test-Path (Join-Path $root 'backend\.env'))) {
    Write-Host 'backend\.env is missing. Run scripts\setup-local-db.ps1 first.'
    exit 1
}

Start-Process powershell -WorkingDirectory (Join-Path $root 'backend') -ArgumentList @(
    '-NoExit', '-Command', '$Host.UI.RawUI.WindowTitle = ''StockPilot API''; .\mvnw.cmd spring-boot:run')
Start-Process powershell -WorkingDirectory (Join-Path $root 'frontend') -ArgumentList @(
    '-NoExit', '-Command', '$Host.UI.RawUI.WindowTitle = ''StockPilot web''; npm run dev')

Write-Host 'Waiting for the API to start...'
for ($i = 0; $i -lt 90; $i++) {
    try {
        Invoke-WebRequest 'http://localhost:8090/health' -UseBasicParsing -TimeoutSec 2 | Out-Null
        Start-Process 'http://localhost:5190'
        Write-Host 'StockPilot is running at http://localhost:5190'
        exit 0
    }
    catch { Start-Sleep -Seconds 2 }
}
Write-Host 'The API did not start within 3 minutes. Check the "StockPilot API" window for errors.'
