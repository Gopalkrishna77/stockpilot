# Builds the web app and publishes it to Netlify. Needs "npx netlify login" once.
# The API deploys itself: Render follows the main branch after GitHub's checks pass.
$ErrorActionPreference = 'Stop'
$env:VITE_API_ORIGIN = 'https://stockpilot-api-t05n.onrender.com'
$site = 'be633435-1b7b-46c1-bb3d-9c9ac4606282' # stockpilot-demo.netlify.app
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
