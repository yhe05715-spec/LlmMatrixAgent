#Requires -Version 7.4
param([ValidateSet('test','dev')][string]$Database='test')
$ErrorActionPreference='Stop'
$path=Join-Path $PSScriptRoot "../.local/general-$Database.xml"
if(Test-Path $path){throw 'Local credential already exists'}
$headers=@{'X-Matrix-UI'='admin';Origin='http://127.0.0.1:5173'}
$base='http://127.0.0.1:8082/api/admin/applications'
$app=Invoke-RestMethod $base -Headers $headers | ForEach-Object { $_ } | Where-Object code -eq general-assistant
if(!$app.id){throw 'Start the matching local platform with migration V7 first'}
$issued=Invoke-RestMethod "$base/$($app.id)/credentials" -Headers $headers -Method Post -ContentType application/json -Body '{"label":"Local general agent"}'
ConvertTo-SecureString -AsPlainText -Force -String $issued.secret | Export-Clixml -LiteralPath $path -NoClobber
