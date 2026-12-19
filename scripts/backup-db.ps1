# Saves a copy of the hosted database as a plain SQL file that any PostgreSQL 16 can restore:
#   psql -v ON_ERROR_STOP=1 -1 -d EMPTY_DATABASE -f FILE
# The file holds everything in the database, so keep it private. Reads its settings from .env.deploy.
param([string]$OutFile = (Join-Path $PSScriptRoot "..\backups\stockpilot-$(Get-Date -Format 'yyyy-MM-dd-HHmm').sql"))
$ErrorActionPreference = 'Stop'

$settings = @{}
Get-Content (Join-Path $PSScriptRoot '..\.env.deploy') | Where-Object { $_ -match '^[A-Z_]+=' } | ForEach-Object {
    $name, $value = $_ -split '=', 2
    $settings[$name] = $value.Trim().Trim("'")
}
if ($settings.PROD_DB_URL -notmatch '//([^/]+)/([^?]+)') { throw 'PROD_DB_URL is missing from .env.deploy.' }
$dbHost, $database = $Matches[1], $Matches[2]
$pgDump = Get-ChildItem 'C:\Program Files\PostgreSQL\16\bin\pg_dump.exe' | Select-Object -ExpandProperty FullName

$folder = Split-Path $OutFile -Parent
if (-not (Test-Path $folder)) { New-Item -ItemType Directory $folder | Out-Null }
$raw = "$OutFile.raw"
$env:PGPASSWORD = $settings.PROD_DB_PASSWORD
$env:PGSSLMODE = 'require'
try {
    & $pgDump -h $dbHost -U $settings.PROD_DB_USERNAME -d $database --no-owner --no-acl --encoding=UTF8 -f $raw
    if ($LASTEXITCODE) { throw 'pg_dump failed.' }
    # Neon adds a setting of its own to each column, which ordinary PostgreSQL refuses.
    $reader = New-Object IO.StreamReader($raw)
    $writer = New-Object IO.StreamWriter($OutFile, $false, (New-Object Text.UTF8Encoding($false)))
    $writer.NewLine = "`n"
    try {
        while ($null -ne ($text = $reader.ReadLine())) {
            if ($text -notmatch '^ALTER TABLE ONLY \S+ ALTER COLUMN \S+ SET \(pg_attver=\d+\);$') { $writer.WriteLine($text) }
        }
    }
    finally { $reader.Dispose(); $writer.Dispose() }
}
finally {
    Remove-Item Env:PGPASSWORD, Env:PGSSLMODE
    if (Test-Path $raw) { Remove-Item $raw }
}
Write-Host "Saved $OutFile"
