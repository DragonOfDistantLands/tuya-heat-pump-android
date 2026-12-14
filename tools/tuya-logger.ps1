# Read-only logger: every N seconds reads the heat pump state over the LAN (Tuya 3.4, DP_QUERY_NEW)
# and appends it to a CSV file. Never sends a command to the device.
# First use: with the compressor off and the pump circulating, find the offset between the inlet and outlet water sensors.
# Usage: powershell -File tuya-logger.ps1 <device.local.json> <output.csv> [interval_s=30] [hours=26]
param([string]$ConfigPath, [string]$OutPath, [int]$IntervalSec = 30, [double]$Hours = 26)
$ErrorActionPreference = 'Stop'
$cfg = Get-Content -Raw -Encoding UTF8 $ConfigPath | ConvertFrom-Json
$localKey = [Text.Encoding]::ASCII.GetBytes($cfg.local_key)

function New-Aes([byte[]]$key, [string]$pad) {
  $a = [Security.Cryptography.Aes]::Create(); $a.Mode = 'ECB'; $a.Padding = $pad; $a.Key = $key; $a
}
function Protect-Bytes([byte[]]$key, [byte[]]$data, [string]$pad = 'PKCS7') {
  $e = (New-Aes $key $pad).CreateEncryptor(); $e.TransformFinalBlock($data, 0, $data.Length)
}
function Unprotect-Bytes([byte[]]$key, [byte[]]$data) {
  $d = (New-Aes $key 'PKCS7').CreateDecryptor(); $d.TransformFinalBlock($data, 0, $data.Length)
}
function Get-Hmac([byte[]]$key, [byte[]]$data) {
  (New-Object Security.Cryptography.HMACSHA256 (,$key)).ComputeHash($data)
}
function ConvertTo-BE([uint32]$v) { $b = [BitConverter]::GetBytes($v); [Array]::Reverse($b); $b }
function ConvertFrom-BE([byte[]]$b, [int]$o) { $t = $b[$o..($o+3)]; [Array]::Reverse($t); [BitConverter]::ToUInt32($t, 0) }

function New-Frame([int]$cmd, [byte[]]$encPayload, [byte[]]$hmacKey) {
  $ms = New-Object IO.MemoryStream
  foreach ($p in (ConvertTo-BE 0x000055AA), (ConvertTo-BE $script:seq), (ConvertTo-BE $cmd), (ConvertTo-BE ($encPayload.Length + 36))) { $ms.Write($p, 0, 4) }
  $ms.Write($encPayload, 0, $encPayload.Length)
  $h = Get-Hmac $hmacKey $ms.ToArray(); $ms.Write($h, 0, 32)
  $s = ConvertTo-BE 0x0000AA55; $ms.Write($s, 0, 4)
  $script:seq++
  $ms.ToArray()
}

function Read-Frame {
  while ($true) {
    if ($script:pending.Count -ge 16) {
      $arr = $script:pending.ToArray()
      $len = ConvertFrom-BE $arr 12
      if ($arr.Length -ge 16 + $len) {
        $cmd = ConvertFrom-BE $arr 8
        $body = $arr[16..(16 + $len - 37)]
        $script:pending.RemoveRange(0, 16 + $len)
        if ($body.Length % 16 -eq 4) { $body = $body[4..($body.Length - 1)] }
        return @{ cmd = $cmd; body = [byte[]]$body }
      }
    }
    $n = $script:st.Read($script:buf, 0, $script:buf.Length)
    if ($n -le 0) { throw "baglanti kapandi" }
    $script:pending.AddRange([byte[]]$script:buf[0..($n - 1)])
  }
}

# Connects once, reads the state, closes. Returns a DP number -> value dictionary.
function Read-Dps {
  $script:seq = 1
  $script:pending = New-Object Collections.Generic.List[byte]
  $script:buf = New-Object byte[] 8192
  $tcp = New-Object Net.Sockets.TcpClient
  try {
    $tcp.Connect($cfg.ip, 6668); $tcp.ReceiveTimeout = 4000
    $script:st = $tcp.GetStream()
    $localNonce = [Text.Encoding]::ASCII.GetBytes('0123456789abcdef')
    $f = New-Frame 3 (Protect-Bytes $localKey $localNonce) $localKey
    $script:st.Write($f, 0, $f.Length)
    $r = Read-Frame
    $plain = Unprotect-Bytes $localKey $r.body
    $remoteNonce = [byte[]]$plain[0..15]
    $f = New-Frame 5 (Protect-Bytes $localKey (Get-Hmac $localKey $remoteNonce)) $localKey
    $script:st.Write($f, 0, $f.Length)
    $x = New-Object byte[] 16; for ($i = 0; $i -lt 16; $i++) { $x[$i] = $localNonce[$i] -bxor $remoteNonce[$i] }
    $sessKey = Protect-Bytes $localKey $x 'None'
    $f = New-Frame 0x10 (Protect-Bytes $sessKey ([Text.Encoding]::ASCII.GetBytes('{}'))) $sessKey
    $script:st.Write($f, 0, $f.Length)
    $dps = @{}
    $end = (Get-Date).AddSeconds(6)
    while ((Get-Date) -lt $end) {
      try { $r = Read-Frame } catch { break }
      if ($r.body.Length -eq 0) { continue }
      $p = Unprotect-Bytes $sessKey $r.body
      $t = [Text.Encoding]::UTF8.GetString($p)
      if ($t.StartsWith('3.4')) { $t = [Text.Encoding]::UTF8.GetString($p, 15, $p.Length - 15) }
      try { $j = $t | ConvertFrom-Json } catch { continue }
      $src = if ($j.dps) { $j.dps } elseif ($j.data -and $j.data.dps) { $j.data.dps } else { $null }
      if ($src) { foreach ($pr in $src.PSObject.Properties) { $dps[$pr.Name] = $pr.Value } }
      if ($dps.ContainsKey('106') -and $dps.ContainsKey('107') -and $dps.ContainsKey('121') -and $dps.ContainsKey('116')) { break }
    }
    return $dps
  } finally { $tcp.Close() }
}

$cols = 'zaman','guc','mod','kompresor_hz','pompa','debi','giris','cikis','depo','dis','buz_cozme','volt','amper'
$dpOf = @{ guc='1'; mod='109'; kompresor_hz='121'; pompa='116'; debi='127'; giris='106'; cikis='107'; depo='108'; dis='118'; buz_cozme='115'; volt='128'; amper='129' }
if (-not (Test-Path $OutPath)) { ($cols -join ',') | Out-File -FilePath $OutPath -Encoding utf8 }
$stopAt = (Get-Date).AddHours($Hours)
"kayit basladi: $(Get-Date -Format s) -> $OutPath (her $IntervalSec sn, $Hours saat)"
while ((Get-Date) -lt $stopAt) {
  $t0 = Get-Date
  try {
    $d = Read-Dps
    $row = @((Get-Date -Format 'yyyy-MM-dd HH:mm:ss'))
    foreach ($c in $cols[1..($cols.Count - 1)]) { $k = $dpOf[$c]; $row += $(if ($d.ContainsKey($k)) { "$($d[$k])" } else { '' }) }
    ($row -join ',') | Out-File -FilePath $OutPath -Encoding utf8 -Append
  } catch {
    "$(Get-Date -Format 'yyyy-MM-dd HH:mm:ss'),HATA $($_.Exception.Message -replace ',',';')" | Out-File -FilePath $OutPath -Encoding utf8 -Append
  }
  $wait = $IntervalSec - ((Get-Date) - $t0).TotalSeconds
  if ($wait -gt 0) { Start-Sleep -Milliseconds ([int]($wait * 1000)) }
}
"kayit bitti: $(Get-Date -Format s)"
