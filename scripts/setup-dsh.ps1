#Requires -Version 7.4
[CmdletBinding()]
param([switch]$VerifyOnly)
$ErrorActionPreference='Stop'
$root=Split-Path $PSScriptRoot -Parent
$homeDir=Join-Path $root 'llm-matrix-harness'
Push-Location $homeDir
try {
    if (!$VerifyOnly) {
        & npm.cmd ci --ignore-scripts --include=optional --no-audit --no-fund --registry=https://registry.npmjs.org
        if ($LASTEXITCODE) {throw 'dsh dependency verification failed'}
    }
    $node=Join-Path $homeDir 'node_modules/node-win-x64/bin/node.exe'
    if ((& $node --version) -ne 'v26.15.1') {throw 'Pinned local Node runtime missing'}
    & $node --permission --allow-fs-read=. probe.mjs
    if ($LASTEXITCODE) {throw 'dsh permission check failed'}
    $frames=@(
        '{"question":"synthetic test","allowed":["get_weather"]}'
        '{"role":"assistant","tool_calls":[{"id":"c1","type":"function","function":{"name":"get_weather","arguments":"{\"city\":\"Tokyo\"}"}}]}'
        '{"error":"unavailable"}'
        '{"role":"assistant","content":"unavailable"}'
    )
    $out=@($frames | & $node --permission --allow-fs-read=. worker.mjs | ForEach-Object {ConvertFrom-Json $_})
    if ($LASTEXITCODE -or ($out.kind -join ',') -ne 'ready,model,tool,model,done' -or
        $out[2].name -ne 'get_weather' -or $out[2].id -ne 'c1' -or $out[3].observed[0] -ne 'c1' -or $out[4].rounds -ne 2) {
        throw 'Official dsh loop check failed'
    }
    foreach ($case in @('{"question":"synthetic","allowed":["shell"]}', '{"question":"synthetic","allowed":[]}')) {
        $rejected=@($case | & $node --permission --allow-fs-read=. worker.mjs | ForEach-Object { ConvertFrom-Json $_ })
        if ($LASTEXITCODE -ne 1 -or $rejected[-1].kind -ne 'failed' -or $rejected.kind -contains 'done') {
            throw 'Worker allowed an unknown tool or accepted a broken channel'
        }
    }
    Write-Host "Official dsh $($out[0].version) offline tool cycle passed"
    exit 0
} finally {Pop-Location}
