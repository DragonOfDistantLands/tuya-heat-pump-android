# Read-only: sends GET requests to the given Tuya OpenAPI paths and prints the JSON replies.
# GET only; creates and changes nothing.
# Usage: powershell -File tools\tuya-cloud-get.ps1 device.local.json /v1.0/... [/v1.0/...]
param([string]$cfgPath, [Parameter(ValueFromRemainingArguments = $true)][string[]]$paths)
$ErrorActionPreference = 'Stop'
$cfg = Get-Content -Raw -Encoding UTF8 $cfgPath | ConvertFrom-Json
$base = $cfg.cloud_endpoint; $cid = $cfg.cloud_client_id; $sec = $cfg.cloud_secret

function Hex([byte[]]$b) { -join ($b | ForEach-Object { $_.ToString('x2') }) }
function Sha256Hex([string]$s) { Hex ([Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes($s))) }
function HmacUpper([string]$key, [string]$msg) {
    $h = New-Object Security.Cryptography.HMACSHA256 (, [Text.Encoding]::UTF8.GetBytes($key))
    (Hex $h.ComputeHash([Text.Encoding]::UTF8.GetBytes($msg))).ToUpper()
}
function Get-Tuya([string]$path, [string]$token) {
    # Tuya signs the request with query parameters sorted by name
    if ($path.Contains('?')) {
        $p0, $q = $path.Split('?', 2)
        $path = $p0 + '?' + (($q.Split('&') | Sort-Object { $_.Split('=')[0] } -CaseSensitive) -join '&')
    }
    $t = [string][DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $nonce = [guid]::NewGuid().ToString('N')
    $sts = "GET`n$(Sha256Hex '')`n`n$path"
    $h = @{ client_id = $cid; sign = (HmacUpper $sec ($cid + $token + $t + $nonce + $sts)); t = $t; nonce = $nonce; sign_method = 'HMAC-SHA256' }
    if ($token) { $h.access_token = $token }
    $r = Invoke-WebRequest -UseBasicParsing -Method GET -Uri ($base + $path) -Headers $h
    [Text.Encoding]::UTF8.GetString($r.RawContentStream.ToArray())
}
$at = (Get-Tuya '/v1.0/token?grant_type=1' '' | ConvertFrom-Json).result.access_token
foreach ($p in $paths) { "=== $p"; Get-Tuya $p $at; "" }
