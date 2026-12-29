# Windows only. Run interactively; secrets are encrypted to the current Windows user.
$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$local = Join-Path $root '.local'
New-Item -ItemType Directory -Path $local -Force | Out-Null
$store = Join-Path $local 'secrets.xml'
$pg = if ($env:MATRIX_PG_BIN) { $env:MATRIX_PG_BIN } else { 'D:\PostgreSQL\18\bin' }
$psql = Join-Path $pg 'psql.exe'
function New-MatrixPassword {
    [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(28)).ToLowerInvariant()
}
function Protect-MatrixSecret([string]$Value) {
    ConvertTo-SecureString $Value -AsPlainText -Force
}
function Read-MatrixPlain($Value) {
    [Net.NetworkCredential]::new('', $Value).Password
}
$secret = if (Test-Path $store) { Import-Clixml $store } else {
    @{
        PLATFORM_API_KEY = Protect-MatrixSecret (New-MatrixPassword)
        PRIVATE_API_KEY = Protect-MatrixSecret (New-MatrixPassword)
        DEV_PASSWORD = Protect-MatrixSecret (New-MatrixPassword)
        TEST_PASSWORD = Protect-MatrixSecret (New-MatrixPassword)
    }
}
$secret | Export-Clixml -LiteralPath $store
$previous = $env:PGPASSWORD
try {
    Write-Host 'LLM Matrix / local PostgreSQL 18 / project roles for dev and test'
    $env:PGPASSWORD = Read-MatrixPlain (Read-Host 'Local postgres password (hidden)' -AsSecureString)
    $previousAdmin = $env:PGPASSWORD
    foreach ($suffix in 'dev','test') {
        $db = "llm_matrix_$suffix"
        $role = "matrix_${suffix}_app"
        $pw = Read-MatrixPlain $secret["$($suffix.ToUpperInvariant())_PASSWORD"]
        $connect = @('-X','-w','-h','127.0.0.1','-p','5432','-U','postgres','-d',$db,'-v','ON_ERROR_STOP=1')
        $exists = & $psql @connect -Atc "SELECT count(*) FROM pg_roles WHERE rolname='$role'"
        if ($LASTEXITCODE) { throw "Cannot connect to $db" }
        if ($exists -eq '0') {
            @"
BEGIN;
CREATE ROLE $role LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOREPLICATION PASSWORD '$pw';
GRANT CONNECT ON DATABASE $db TO $role;
CREATE SCHEMA matrix AUTHORIZATION $role;
ALTER ROLE $role IN DATABASE $db SET search_path = matrix, public;
COMMIT;
"@ | & $psql @connect
            if ($LASTEXITCODE) { throw "Failed provisioning $db" }
        }
        $env:PGPASSWORD = $pw
        & $psql -X -w -h 127.0.0.1 -p 5432 -U $role -d $db -v ON_ERROR_STOP=1 -c "SELECT current_database(),current_user,current_schema(),vector_dims(array_fill(1::real, ARRAY[1024])::vector);"
        if ($LASTEXITCODE) { throw "Check existing role ownership for $db" }
        $env:PGPASSWORD = $previousAdmin
    }
} finally { $env:PGPASSWORD = $previous }
Write-Host 'Provisioning completed.'
