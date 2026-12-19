# Creates StockPilot's own database user and two databases on your local PostgreSQL,
# then writes backend/.env. It does not touch any other database.
#
# Run from the stockpilot folder:
#   powershell -ExecutionPolicy Bypass -File scripts\setup-local-db.ps1
param(
    [int]$Port = 5432,
    [string]$AdminUser = 'postgres',
    [string]$PsqlPath,
    [string]$EnvFile
)
$ErrorActionPreference = 'Stop'

if (-not $EnvFile) { $EnvFile = Join-Path (Split-Path $PSScriptRoot -Parent) 'backend\.env' }
if (Test-Path $EnvFile) { Write-Host "$EnvFile already exists, so nothing was changed."; exit 0 }

if (-not $PsqlPath) {
    $PsqlPath = Get-ChildItem 'C:\Program Files\PostgreSQL\*\bin\psql.exe' -ErrorAction SilentlyContinue |
        Sort-Object { [int]$_.Directory.Parent.Name } -Descending | Select-Object -First 1 -ExpandProperty FullName
}
if (-not $PsqlPath) { throw 'psql.exe was not found. Install PostgreSQL first.' }

$secure = Read-Host "Password for PostgreSQL user '$AdminUser' (typing is hidden)" -AsSecureString
$env:PGPASSWORD = (New-Object Net.NetworkCredential('', $secure)).Password

# 32 random hex characters: safe in SQL, URLs and .env files without escaping.
$bytes = New-Object byte[] 16
$rng = [Security.Cryptography.RandomNumberGenerator]::Create()
$rng.GetBytes($bytes)
$rng.Dispose()
$appPassword = -join ($bytes | ForEach-Object { $_.ToString('x2') })

$sql = @"
SELECT 'CREATE ROLE stockpilot' WHERE NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'stockpilot') \gexec
ALTER ROLE stockpilot LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE PASSWORD '$appPassword';
SELECT 'CREATE DATABASE stockpilot_dev OWNER stockpilot' WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'stockpilot_dev') \gexec
SELECT 'CREATE DATABASE stockpilot_test OWNER stockpilot' WHERE NOT EXISTS (SELECT 1 FROM pg_database WHERE datname = 'stockpilot_test') \gexec
"@

try {
    $sql | & $PsqlPath -h localhost -p $Port -U $AdminUser -d postgres -w -q -v ON_ERROR_STOP=1
    if ($LASTEXITCODE -ne 0) { throw 'Database setup failed. Check the password and try again.' }
}
finally {
    Remove-Item Env:\PGPASSWORD -ErrorAction SilentlyContinue
}

$lines = @(
    "DB_URL=jdbc:postgresql://localhost:$Port/stockpilot_dev"
    'DB_USERNAME=stockpilot'
    "DB_PASSWORD=$appPassword"
    "TEST_DB_URL=jdbc:postgresql://localhost:$Port/stockpilot_test"
    'APP_WEB_ORIGIN=http://localhost:5190'
    'APP_DEV_MAILBOX=true'
)
[IO.File]::WriteAllLines($EnvFile, $lines)
Write-Host "Done. Databases are ready and settings were saved to $EnvFile"
