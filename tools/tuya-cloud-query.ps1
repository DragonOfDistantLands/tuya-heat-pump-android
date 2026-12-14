# Read-only Tuya cloud query: gets a token, then reads the device online state and its DP values.
# Sends no command. Usage: powershell -File tools\tuya-cloud-query.ps1 device.local.json
param([string]$cfgPath)
$ErrorActionPreference = 'Stop'
$cfg = Get-Content -Raw -Encoding UTF8 $cfgPath | ConvertFrom-Json
$base = $cfg.cloud_endpoint; $cid = $cfg.cloud_client_id; $sec = $cfg.cloud_secret; $dev = $cfg.device_id

function Hex([byte[]]$b) { -join ($b | ForEach-Object { $_.ToString('x2') }) }
function Sha256Hex([string]$s) { Hex ([Security.Cryptography.SHA256]::Create().ComputeHash([Text.Encoding]::UTF8.GetBytes($s))) }
function HmacUpper([string]$key, [string]$msg) {
    $h = New-Object Security.Cryptography.HMACSHA256 (, [Text.Encoding]::UTF8.GetBytes($key))
    (Hex $h.ComputeHash([Text.Encoding]::UTF8.GetBytes($msg))).ToUpper()
}
function Call([string]$method, [string]$path, [string]$token) {
    $t = [string][DateTimeOffset]::UtcNow.ToUnixTimeMilliseconds()
    $nonce = [guid]::NewGuid().ToString('N')
    $sts = "$method`n$(Sha256Hex '')`n`n$path"
    $sign = HmacUpper $sec ($cid + $token + $t + $nonce + $sts)
    $h = @{ client_id = $cid; sign = $sign; t = $t; nonce = $nonce; sign_method = 'HMAC-SHA256' }
    if ($token) { $h.access_token = $token }
    Invoke-RestMethod -Method $method -Uri ($base + $path) -Headers $h
}

$tok = Call 'GET' '/v1.0/token?grant_type=1' ''
if (-not $tok.success) { "TOKEN ERROR: $($tok.code) $($tok.msg)"; exit 1 }
"OK: token received (valid for $($tok.result.expire_time) s)"
$at = $tok.result.access_token

$info = Call 'GET' "/v2.0/cloud/thing/$dev" $at
if ($info.success) { "device: online=$($info.result.is_online)" } else { "INFO ERROR: $($info.code) $($info.msg)" }

$sh = Call 'GET' "/v2.0/cloud/thing/$dev/shadow/properties" $at
if ($sh.success) {
    $sh.result.properties | ForEach-Object { "  dp $($_.dp_id) $($_.code) = $($_.value)" }
} else { "SHADOW ERROR: $($sh.code) $($sh.msg)" }
