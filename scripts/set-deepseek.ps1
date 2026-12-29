$ErrorActionPreference = 'Stop'
$store = Join-Path $PSScriptRoot '../.local/secrets.xml'
$s = Import-Clixml -LiteralPath $store
Write-Host 'LLM Matrix: DeepSeek API key. Press Enter to skip cloud tests.'
$key = Read-Host 'DeepSeek API key only (hidden)' -AsSecureString
if (!$key.Length) { exit 2 }
$plain = [Net.NetworkCredential]::new('', $key).Password.Trim()
if (!$plain.StartsWith('sk-')) { Write-Host 'Expected an sk- API key.'; Start-Sleep 3; exit 3 }
try {
    $models = Invoke-RestMethod 'https://api.deepseek.com/models' -Headers @{Authorization="Bearer $plain"} -TimeoutSec 12
} catch { Write-Host 'Verification failed. Key not saved.'; Start-Sleep 4; exit 4 }
$s.DEEPSEEK_API_KEY = ConvertTo-SecureString $plain -AsPlainText -Force
$s | Export-Clixml -LiteralPath $store
Write-Host 'Verified and saved.'
