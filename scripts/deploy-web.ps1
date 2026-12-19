# Builds the web app and publishes it to Netlify. Needs "npx netlify login" once.
# The API deploys itself: Render follows the main branch after GitHub's checks pass.
$ErrorActionPreference = 'Stop'
# Filled in when StockPilot's Render service and Netlify site are created (milestone 9).
$env:VITE_API_ORIGIN = ''
$site = ''
if (-not $site -or -not $env:VITE_API_ORIGIN) { throw 'StockPilot has no Netlify site yet.' }
$frontend = Join-Path $PSScriptRoot '..\frontend'
$out = Join-Path ([IO.Path]::GetTempPath()) 'stockpilot-web'

Push-Location $frontend
try {
    npm run build
    if ($LASTEXITCODE) { throw 'The build failed.' }
    if (Test-Path $out) { Remove-Item -Recurse -Force $out }
    Copy-Item -Recurse dist $out
}
finally { Pop-Location }

# Run outside the repository, so Netlify publishes these files as they are instead of building again.
Push-Location $out
try {
    npx --yes netlify-cli deploy --prod --dir . --site $site
    if ($LASTEXITCODE) { throw 'The upload failed.' }
}
finally { Pop-Location }
