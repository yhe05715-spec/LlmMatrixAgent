param([string]$PgBin='D:\PostgreSQL\18\bin', [ValidateSet('verify','smoke','restore','catalog','ma')][string]$Mode='verify')
Set-Location (Split-Path $PSScriptRoot -Parent)
New-Item -ItemType Directory -Force .local | Out-Null
$ErrorActionPreference='Stop'
$root=Join-Path $env:TEMP ('matrix-pgcheck-'+[guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $root | Out-Null
$pg=$PgBin
$env:PGPASSWORD=[guid]::NewGuid().ToString('N')
$pw=Join-Path $root 'pw'
$data=Join-Path $root 'data'
try {
Set-Content -LiteralPath $pw -Value $env:PGPASSWORD -Encoding ascii
& "$pg\initdb.exe" -D $data -U postgres --auth=scram-sha-256 --encoding=UTF8 --locale=C --pwfile=$pw -N | Out-Null
Remove-Item -LiteralPath $pw
if ($LASTEXITCODE){throw 'initdb'}
& "$pg\pg_ctl.exe" -D $data -l "$root\check.log" -o "-p 55432 -h 127.0.0.1" -w start
if ($LASTEXITCODE){throw 'pg_ctl'}
try {
$env:PGHOST='127.0.0.1';$env:PGPORT='55432';$env:PGUSER='postgres'
& "$pg\createdb.exe" matrix_it_test
if ($LASTEXITCODE){throw "createdb"}
& "$pg\psql.exe" -X -w -d matrix_it_test -c 'CREATE EXTENSION vector'
if ($LASTEXITCODE){throw "vector extension"}
$env:MATRIX_INGEST_TEST_DB_URL='jdbc:postgresql://127.0.0.1:55432/matrix_it_test'
$env:MATRIX_INGEST_TEST_DB_USER='postgres'
$env:MATRIX_INGEST_TEST_DB_PASSWORD=$env:PGPASSWORD
if ($Mode -in 'smoke','catalog','ma') {
    $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
    if ($listeners | Where-Object { $_.Port -in 18080,18081,18082 }) {throw 'Smoke ports 18080-18082 must be free'}
    $env:AGENT_EXTRACTIVE='true'
    $env:DEEPSEEK_API_KEY=$null
    $env:DEEPSEEK_BASE_URL=$null
    $env:AGENT_COOKIE_SECURE='false'
    $env:MA_PLATFORM_API_KEY=[guid]::NewGuid().ToString('N')
    $env:PLATFORM_API_KEY=[guid]::NewGuid().ToString('N')
    $env:PRIVATE_API_KEY=[guid]::NewGuid().ToString('N')
    $env:PLATFORM_URL="http://127.0.0.1:18080"
    $env:ADMIN_ORIGIN="http://127.0.0.1:18082"
    $env:MATRIX_ALLOW_SAMPLES="true"
    $env:MATRIX_PUBLIC_LOCAL="true"
    $env:OLLAMA_PRIVATE_MODEL="qwen3:1.7b"
    $env:OLLAMA_URL='http://127.0.0.1:11434'
    $env:MODEL_READ_TIMEOUT_MS="120000"
    $env:AGENT_GENERATION_TIMEOUT_SECONDS="125"
    $env:AGENT_DEADLINE_SECONDS="175"
    $env:ADMIN_PORT="18082"
    $env:SERVER_ADDRESS="127.0.0.1"
    $env:ADMIN_ADDRESS="127.0.0.1"
    $env:DB_URL=$env:MATRIX_INGEST_TEST_DB_URL
    $env:DB_USER='postgres'
    $env:DB_PASSWORD=$env:PGPASSWORD
    $children=@()
    try {
    $modules = if ($Mode -eq 'catalog') { @('platform') } else { @('platform','agent') }
    foreach ($module in $modules) {
        $env:SERVER_PORT=if($module -eq 'agent'){'18081'}else{'18080'}
        $jar=Get-Item "llm-matrix-$module/llm-matrix-$module-server/target/*server-*.jar" |Select-Object -First 1
        $process=Start-Process -WindowStyle Hidden -FilePath "$env:JAVA_HOME/bin/java.exe" -ArgumentList @('-Xmx240m','-jar',('"'+$jar.FullName+'"')) -PassThru -RedirectStandardOutput ".local/it-$module.out" -RedirectStandardError ".local/it-$module.err"
        $children+=$process
        for ($i=0;$i -lt 60;$i++){
            Start-Sleep 1
            if($process.HasExited){throw "$module exited"}
            try {if((Invoke-WebRequest "http://127.0.0.1:$env:SERVER_PORT/health" -TimeoutSec 2 -NoProxy).StatusCode -eq 200){break}}catch{}
        }
        if($i -eq 60){throw 'Timeout'}
        $env:DB_PASSWORD=$null
        $env:PRIVATE_API_KEY=$null
        $env:PGPASSWORD=$null
        $env:MATRIX_INGEST_TEST_DB_PASSWORD=$null
    }
    if ($Mode -eq 'catalog') {
        python -B tests/e2e/catalog.py
        if ($LASTEXITCODE) {throw 'catalog smoke failed'}
        return
    }
    if ($Mode -eq 'ma') {
        $env:MATRIX_MA_ISOLATED='1'
        python -B evals/ma/run.py seed
        if ($LASTEXITCODE) {throw 'MA seed failed'}
        python -B evals/ma/run.py chat --output ".local/ma-local-$(Get-Date -Format yyyyMMddHHmmss).jsonl"
        if ($LASTEXITCODE) {throw 'MA evaluation failed'}
        return
    }
    python -B tests/e2e/smoke.py --run-kind real --app-url $env:PLATFORM_URL --admin-url $env:ADMIN_ORIGIN --visitor-url http://127.0.0.1:18081
    if($LASTEXITCODE){throw 'real smoke failed'}
    }finally{foreach($child in $children){if(!$child.HasExited){Stop-Process -InputObject $child}}}
} elseif ($Mode -eq 'restore') {
    $admin=$env:PGPASSWORD
    $secrets=Import-Clixml .local/secrets.xml
    $env:PGPASSWORD=[Net.NetworkCredential]::new('', $secrets.TEST_PASSWORD).Password
    $sql='SELECT count(*),count(active_version_id),sum(revision) FROM matrix.knowledge_document; SELECT count(*),min(vector_dims(embedding)) FROM matrix.knowledge_chunk;'
    $argsSource=@('-p','5432','-U','matrix_test_app','-d','llm_matrix_test')
    $before=& "$pg\psql.exe" -X -w @argsSource -Atc $sql
    & "$pg\pg_dump.exe" @argsSource -n matrix -Fc -f "$root\matrix.dump"
    if($LASTEXITCODE){throw 'dump'}
    $env:PGPASSWORD=$admin
    & "$pg\pg_restore.exe" --no-owner --no-acl -e -d matrix_it_test "$root\matrix.dump"
    if($LASTEXITCODE){throw 'restore'}
    $after=& "$pg\psql.exe" -X -w -d matrix_it_test -Atc $sql
    if (!$before -or (Compare-Object $before $after)){throw 'mismatch'}
    "Documents|active|revisions and chunks|dimension: $after"
} else {
    mvn -B -ntp -f llm-matrix-platform/pom.xml clean verify *> .local/it.log
    Get-Content .local/it.log -Tail 10
    if ($LASTEXITCODE){throw 'mvn'}
}
} finally {& "$pg\pg_ctl.exe" -D $data -m fast -w stop}
} finally {if((Resolve-Path $root).Path -eq $root -and (Split-Path $root -Parent) -eq $env:TEMP.TrimEnd('\') -and !(Test-Path "$data\postmaster.pid")){Remove-Item -LiteralPath $root -Recurse -Force}}
