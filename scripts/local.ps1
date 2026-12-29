#Requires -Version 7.4
param(
    [ValidateSet('build','platform','agent','mock','smoke','status','ready','stop','stop-platform','stop-agent','mcp','stop-mcp','web','admin','up')]
    [string]$Action = 'status',
    [ValidateSet('dev','test')][string]$Database = 'dev',
    [ValidateSet('local','mock','cloud')][string]$Provider = 'local',
    [ValidateRange(1,300)][int]$WaitSeconds = 60,
    [switch]$EnableDeveloperCenter
)

$ErrorActionPreference = 'Stop'
$root = Split-Path $PSScriptRoot -Parent
$state = Join-Path $root '.local'
$secretFile = Join-Path $state 'secrets.xml'
$knownJavaHome = 'D:\bakend\sdk\jdk-21\jdk-21.0.11+10'
$ports = [ordered]@{ mock = @(8099); mcp = @(8091); platform = @(8080,8082); agent = @(8081); admin = @(5173); web = @(5174) }
$components = if ($Provider -eq 'mock') { @('mock','platform','agent','admin','web') } elseif ($Provider -eq 'cloud') { @('platform','mcp','agent','admin','web') } else { @('platform','agent','admin','web') }

function Test-MatrixJavaHome([string]$Candidate) {
    if (!$Candidate) { return $false }
    $java = Join-Path $Candidate 'bin/java.exe'
    if (!(Test-Path -LiteralPath $java -PathType Leaf) -or
        !(Test-Path -LiteralPath (Join-Path $Candidate 'bin/javac.exe') -PathType Leaf)) { return $false }
    $settings = & $java -XshowSettings:properties -version 2>&1 | Out-String
    return $LASTEXITCODE -eq 0 -and $settings -match '(?m)^\s*java\.specification\.version\s*=\s*21\s*$'
}

function Get-MatrixJavaHome {
    if ($env:MATRIX_JAVA_HOME) {
        if (!(Test-MatrixJavaHome $env:MATRIX_JAVA_HOME)) { throw 'MATRIX_JAVA_HOME must point to a Windows JDK 21 installation.' }
        return (Resolve-Path -LiteralPath $env:MATRIX_JAVA_HOME).Path
    }
    $command = Get-Command java.exe -CommandType Application -ErrorAction SilentlyContinue
    $pathHome = if ($command) { Split-Path (Split-Path $command.Source -Parent) -Parent }
    foreach ($candidate in @($env:JAVA_HOME, $knownJavaHome, $pathHome)) {
        if (Test-MatrixJavaHome $candidate) { return (Resolve-Path -LiteralPath $candidate).Path }
    }
    throw 'Windows JDK 21 was not found. Set MATRIX_JAVA_HOME to the JDK installation directory.'
}

function Invoke-MatrixBuild {
    $previousJava = $env:JAVA_HOME
    $previousChatTimeout = $env:VITE_CHAT_TIMEOUT_MS
    try {
        $env:JAVA_HOME = Get-MatrixJavaHome
        foreach ($module in 'platform','agent','mcp-server') {
            Push-Location (Join-Path $root "llm-matrix-$module")
            try {
                & mvn.cmd --batch-mode --no-transfer-progress verify
                if ($LASTEXITCODE) { throw "Maven build failed for $module." }
            } finally { Pop-Location }
        }
        foreach ($module in 'platform','agent') {
            $env:VITE_CHAT_TIMEOUT_MS = if ($module -eq 'agent' -and $Provider -eq 'local') { '180000' }
            Push-Location (Join-Path $root "llm-matrix-$module-frontend")
            try {
                & npm.cmd ci --no-audit --no-fund
                if ($LASTEXITCODE) { throw "npm ci failed for $module frontend." }
                & npm.cmd test
                if ($LASTEXITCODE) { throw "Frontend tests failed for $module." }
                & npm.cmd run build
                if ($LASTEXITCODE) { throw "Vite build failed for $module frontend." }
            } finally { Pop-Location }
        }
    } finally {
        $env:JAVA_HOME = $previousJava
        $env:VITE_CHAT_TIMEOUT_MS = $previousChatTimeout
    }
}

function Test-MatrixListening([int]$Port) {
    $listeners = [Net.NetworkInformation.IPGlobalProperties]::GetIPGlobalProperties().GetActiveTcpListeners()
    return $Port -in $listeners.Port
}

function Test-MatrixHttp([string]$Url) {
    try {
        $response = Invoke-WebRequest -Uri $Url -TimeoutSec 2 -NoProxy
        return $response.StatusCode -eq 200
    } catch { return $false }
}

function Get-MatrixReadiness([string]$Name) {
    $port = $ports[$Name][0]
    switch ($Name) {
        'mcp' { return (Test-MatrixListening $port) }
        'mock' { return (Test-MatrixListening $port) }
        'platform' {
            return (Test-MatrixHttp "http://127.0.0.1:$port/health") -and
                (Test-MatrixHttp 'http://127.0.0.1:8082/api/admin/documents?page=1&size=1')
        }
        'agent' { return (Test-MatrixHttp "http://127.0.0.1:$port/health") }
        default { return (Test-MatrixHttp "http://127.0.0.1:$port/") }
    }
}

function Write-MatrixStatus([string]$Name, [bool]$Ready) {
    $value = if ($Ready) { 'ready' } else { 'unavailable' }
    Write-Host "$Name ($($ports[$Name] -join ', ')): $value"
}

function Wait-MatrixReady([string]$Name, [Diagnostics.Process]$Process) {
    $clock = [Diagnostics.Stopwatch]::StartNew()
    do {
        if ($Process -and $Process.HasExited) { throw "$Name exited. See .local/$Name.err and .local/$Name.out." }
        if (Get-MatrixReadiness $Name) {
            Write-MatrixStatus $Name $true
            return
        }
        Start-Sleep -Milliseconds 500
    } while ($clock.Elapsed.TotalSeconds -lt $WaitSeconds)
    throw "$Name did not become ready within $WaitSeconds seconds. See .local/$Name.err and .local/$Name.out."
}

function Get-MatrixProcess([string]$Name) {
    $file = Join-Path $state "$Name.pid"
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { return }
    $record = (Get-Content -LiteralPath $file -Raw).Trim()
    if ($record -notmatch '^(\d{1,10}) (\d{1,19})$') { return }
    $pidValue = 0
    $startTicks = 0L
    if (![int]::TryParse($Matches[1], [ref]$pidValue) -or ![long]::TryParse($Matches[2], [ref]$startTicks)) { return }
    $process = Get-Process -Id $pidValue -ErrorAction SilentlyContinue
    if (!$process) { return }

    try {
        if ($process.StartTime.ToUniversalTime().Ticks -eq $startTicks) { return $process }
    } catch [InvalidOperationException] {
        # The process can exit after resolving its PID.
        if (!$process.HasExited) { throw }
    }
}

function Stop-MatrixChild([string]$Name) {
    $file = Join-Path $state "$Name.pid"
    if (!(Test-Path -LiteralPath $file -PathType Leaf)) { return }
    $process = Get-MatrixProcess $Name
    if ($process -and !$process.HasExited) {
        Stop-Process -InputObject $process
        if (!$process.WaitForExit(5000)) { throw "$Name is still running (PID $($process.Id))." }
        Write-Host "$Name stopped."
    }
    Remove-Item -LiteralPath $file
}

function Assert-MatrixPortsFree([string]$Name) {
    foreach ($port in $ports[$Name]) {
        if (Test-MatrixListening $port) {
            throw "Port $port for $Name is already in use. Stop the existing instance before starting another."
        }
    }
}

function Start-MatrixChild([string]$Name, [string]$Program, [string[]]$Arguments, [string]$Dir, [hashtable]$Environment = @{}) {
    Assert-MatrixPortsFree $Name
    New-Item -ItemType Directory -Path $state -Force | Out-Null
    $launch = @{
        FilePath = $Program
        ArgumentList = $Arguments
        WorkingDirectory = $Dir
        WindowStyle = 'Hidden'
        RedirectStandardOutput = Join-Path $state "$Name.out"
        RedirectStandardError = Join-Path $state "$Name.err"
        Environment = $Environment
        PassThru = $true
    }
    $process = Start-Process @launch
    $pidFile = Join-Path $state "$Name.pid"
    try {
        "$($process.Id) $($process.StartTime.ToUniversalTime().Ticks)" | Set-Content -LiteralPath $pidFile
        Wait-MatrixReady $Name $process
        Write-Host "$Name PID $($process.Id) http://127.0.0.1:$($ports[$Name][0])"
    } catch {
        if (!$process.HasExited) { Stop-Process -InputObject $process }
        if (Test-Path -LiteralPath $pidFile) { Remove-Item -LiteralPath $pidFile }
        throw
    }
}

function Get-MatrixStore {
    if (!(Test-Path -LiteralPath $secretFile -PathType Leaf)) {
        throw 'Local credentials are missing. Run scripts/provision.ps1 in PowerShell as the current Windows user.'
    }
    Import-Clixml -LiteralPath $secretFile
}

function Get-MatrixSecret($Store, [string]$Name) {
    if (!$Store[$Name]) { throw "Missing local credential $Name. Check scripts/provision.ps1." }
    [Net.NetworkCredential]::new('', $Store[$Name]).Password
}

function Get-MatrixMaKey {
    # Dedicated DPAPI file also upgrades an existing 001 installation without rewriting its secrets.
    $file = Join-Path $state 'ma-platform-key.xml'
    if (!(Test-Path -LiteralPath $file)) {
        $value = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
        ConvertTo-SecureString $value -AsPlainText -Force | Export-Clixml -NoClobber -LiteralPath $file
    }
    [Net.NetworkCredential]::new('', (Import-Clixml -LiteralPath $file)).Password
}

function Get-MatrixPlatformEnvironment($Store) {
    $docsIp = $env:MA_DOCS_PUBLIC_IP
    $pinFile = Join-Path $state 'ma-docs-ip.txt'
    if (!$docsIp -and (Test-Path -LiteralPath $pinFile)) {
        $docsIp = (Get-Content -LiteralPath $pinFile -Raw).Trim()
    }
    $environment = @{
        SERVER_ADDRESS = '127.0.0.1'
        SERVER_PORT = '8080'
        ADMIN_ADDRESS = '127.0.0.1'
        ADMIN_PORT = '8082'
        MATRIX_DEVELOPER_ENABLED = $EnableDeveloperCenter.IsPresent.ToString().ToLowerInvariant()
        ADMIN_ORIGIN = 'http://127.0.0.1:8082,http://127.0.0.1:5173,http://localhost:8082,http://localhost:5173'
        DB_USER = "matrix_$($Database)_app"
        DB_URL = "jdbc:postgresql://127.0.0.1:5432/llm_matrix_$Database"
        DB_PASSWORD = Get-MatrixSecret $Store "$($Database.ToUpperInvariant())_PASSWORD"
        PLATFORM_API_KEY = Get-MatrixSecret $Store PLATFORM_API_KEY
        MA_PLATFORM_API_KEY = Get-MatrixMaKey
        PRIVATE_API_KEY = Get-MatrixSecret $Store PRIVATE_API_KEY
        MA_DOCS_PUBLIC_IP = $docsIp
        MATRIX_ALLOW_SAMPLES = ($Database -eq 'test').ToString().ToLowerInvariant()
        MATRIX_PUBLIC_LOCAL = $null
        DEEPSEEK_BASE_URL = $null
        DEEPSEEK_MODEL = $null
        DEEPSEEK_API_KEY = $null
    }
    switch ($Provider) {
        'local' {
            $environment.MATRIX_PUBLIC_LOCAL = 'true'
            $environment.OLLAMA_PRIVATE_MODEL = if ($env:OLLAMA_PRIVATE_MODEL) { $env:OLLAMA_PRIVATE_MODEL } else { 'qwen3:1.7b' }
            $environment.MODEL_READ_TIMEOUT_MS = '120000'
        }
        'mock' {
            $environment.DEEPSEEK_BASE_URL = 'http://127.0.0.1:8099'
            $environment.DEEPSEEK_API_KEY = 'synthetic-provider-key'
        }
        'cloud' {
            $key = if ($Store.DEEPSEEK_API_KEY) { (Get-MatrixSecret $Store DEEPSEEK_API_KEY).Trim() } else { $env:DEEPSEEK_API_KEY }
            if ($key -notlike 'sk-*') { throw 'Configure a verified cloud key with scripts/set-deepseek.ps1.' }
            $environment.DEEPSEEK_BASE_URL = 'https://api.deepseek.com'
            $environment.DEEPSEEK_MODEL = $env:DEEPSEEK_MODEL
            $environment.DEEPSEEK_API_KEY = $key
        }
    }
    return $environment
}

function Get-MatrixAgentEnvironment($Store) {
    $environment = @{
        SERVER_ADDRESS = '127.0.0.1'
        SERVER_PORT = '8081'
        MATRIX_DSH_HOME = if ($Provider -eq 'cloud' -and $env:MATRIX_DISABLE_DSH -ne '1') { Join-Path $root 'llm-matrix-harness' } else { $null }
        GENERAL_PLATFORM_API_KEY = if ($env:GENERAL_PLATFORM_API_KEY) { $env:GENERAL_PLATFORM_API_KEY }
            elseif (Test-Path (Join-Path $state "general-$Database.xml")) {
                [Net.NetworkCredential]::new('',(Import-Clixml (Join-Path $state "general-$Database.xml"))).Password
            } else { $null }
        PLATFORM_URL = 'http://127.0.0.1:8080'
        PLATFORM_API_KEY = Get-MatrixSecret $Store PLATFORM_API_KEY
        MA_PLATFORM_API_KEY = Get-MatrixMaKey
        DEEPSEEK_API_KEY = $null
        DEEPSEEK_BASE_URL = $null
        DEEPSEEK_MODEL = $null
        AGENT_EXTRACTIVE = $null
        AGENT_PUBLIC_ORIGIN = $null
        AGENT_TRUSTED_PROXY = $null
        AGENT_COOKIE_SECURE = $null
    }
    if ($Provider -eq 'local') {
        $environment.AGENT_EXTRACTIVE = 'true'
        $environment.AGENT_KNOWLEDGE_TIMEOUT_SECONDS = '30'
        $environment.AGENT_GENERATION_TIMEOUT_SECONDS = '125'
        $environment.AGENT_DEADLINE_SECONDS = '175'
    }
    return $environment
}

function Start-MatrixComponent([string]$Name) {
    switch ($Name) {
        { $_ -in 'web','admin' } {
            $app = if ($Name -eq 'web') { 'agent' } else { 'platform' }
            $dir = Join-Path $root "llm-matrix-$app-frontend"
            $vite = 'node_modules/vite/bin/vite.js'
            if (!(Test-Path -LiteralPath (Join-Path $dir $vite))) { throw "Dependencies are missing for $Name. Run matrix_build first." }
            $environment = @{ VITE_CHAT_TIMEOUT_MS = $null; DEEPSEEK_API_KEY = $null }
            if ($Name -eq 'web' -and $Provider -eq 'local') { $environment.VITE_CHAT_TIMEOUT_MS = '180000' }
            Start-MatrixChild $Name 'node.exe' @($vite) $dir $environment
        }
        'mcp' {
            $jar=Get-ChildItem -Path (Join-Path $root 'llm-matrix-mcp-server/target/llm-matrix-mcp-server-*.jar') | Select-Object -First 1
            if(!$jar){throw 'Build llm-matrix-mcp-server first'}
            Start-MatrixChild $Name (Join-Path (Get-MatrixJavaHome) 'bin/java.exe') @('-jar',('"' + $jar.FullName + '"')) $root @{DEEPSEEK_API_KEY=$null}
        }
        'mock' {
            Start-MatrixChild $Name 'python.exe' @('-B','tests/e2e/mock_chat_provider.py','--port','8099') $root @{ DEEPSEEK_API_KEY = $null }
        }
        default {
            $target = Join-Path $root "llm-matrix-$Name/llm-matrix-$Name-server/target"
            $jar = if (Test-Path -LiteralPath $target) {
                Get-ChildItem -LiteralPath $target -Filter "llm-matrix-$Name-server-*.jar" -File |
                    Where-Object Name -NotMatch '-(sources|javadoc|tests|plain)\.jar$' |
                    Sort-Object LastWriteTimeUtc -Descending | Select-Object -First 1
            }
            if (!$jar) { throw "The application JAR for $Name is missing. Run matrix_build first." }
            $store = Get-MatrixStore
            $java = Join-Path (Get-MatrixJavaHome) 'bin/java.exe'
            $environment = if ($Name -eq 'platform') { Get-MatrixPlatformEnvironment $store } else { Get-MatrixAgentEnvironment $store }
            Start-MatrixChild $Name $java @('-Xmx480m','-Dfile.encoding=UTF-8','-jar',('"' + $jar.FullName + '"')) $root $environment
        }
    }
}

if ($Provider -eq 'mock' -and $Database -ne 'test') { throw 'Mock provider requires the test database.' }
if ($Action -eq 'mock' -and $Provider -ne 'mock') { throw 'Use -Action mock -Database test -Provider mock.' }

switch ($Action) {
    'build' { Invoke-MatrixBuild }
    'status' {
        foreach ($name in $ports.Keys) { Write-MatrixStatus $name (Get-MatrixReadiness $name) }
    }
    'ready' {
        foreach ($name in $components) { Wait-MatrixReady $name (Get-MatrixProcess $name) }
    }
    'stop-mcp' { Stop-MatrixChild 'mcp' }
    'stop-agent' { Stop-MatrixChild 'agent' }
    'stop-platform' { Stop-MatrixChild 'platform' }
    'stop' {
        foreach ($name in 'web','admin','agent','platform','mcp','mock') { Stop-MatrixChild $name }
    }
    'up' {
        foreach ($name in $components) { Assert-MatrixPortsFree $name }
        $started = @()
        try {
            foreach ($name in $components) {
                Start-MatrixComponent $name
                $started = @($name) + $started
            }
        } catch {
            foreach ($name in $started) { Stop-MatrixChild $name }
            throw
        }
    }
    'smoke' {
        if ($Database -ne 'test') { throw 'Smoke requires the test database.' }
        $previous = $env:PLATFORM_API_KEY
        Push-Location $root
        try {
            $env:PLATFORM_API_KEY = Get-MatrixSecret (Get-MatrixStore) PLATFORM_API_KEY
            $kind = if ($Provider -eq 'mock') { 'mock' } else { 'real' }
            & python.exe -B tests/e2e/smoke.py --run-kind $kind
            if ($LASTEXITCODE) { throw 'Smoke test failed.' }
        } finally {
            $env:PLATFORM_API_KEY = $previous
            Pop-Location
        }
    }
    default { Start-MatrixComponent $Action }
}
