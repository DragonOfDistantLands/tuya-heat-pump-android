# Read-only Tuya 3.4 local status query (session-key negotiation + DP_QUERY_NEW).
# Usage: powershell -File tuya-query.ps1 <path-to-device.local.json>
param([string]$ConfigPath)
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

$script:seq = 1
function New-Frame([int]$cmd, [byte[]]$encPayload, [byte[]]$hmacKey) {
  $ms = New-Object IO.MemoryStream
  foreach ($p in (ConvertTo-BE 0x000055AA), (ConvertTo-BE $script:seq), (ConvertTo-BE $cmd), (ConvertTo-BE ($encPayload.Length + 36))) { $ms.Write($p, 0, 4) }
  $ms.Write($encPayload, 0, $encPayload.Length)
  $h = Get-Hmac $hmacKey $ms.ToArray(); $ms.Write($h, 0, 32)
  $s = ConvertTo-BE 0x0000AA55; $ms.Write($s, 0, 4)
  $script:seq++
  $ms.ToArray()
}

$tcp = New-Object Net.Sockets.TcpClient
$tcp.Connect($cfg.ip, 6668); $tcp.ReceiveTimeout = 5000
$st = $tcp.GetStream()
$buf = New-Object byte[] 8192
$script:pending = New-Object Collections.Generic.List[byte]

function Read-Frame {
  while ($true) {
    if ($script:pending.Count -ge 16) {
      $arr = $script:pending.ToArray()
      $len = ConvertFrom-BE $arr 12
      if ($arr.Length -ge 16 + $len) {
        $cmd = ConvertFrom-BE $arr 8
        $body = $arr[16..(16 + $len - 37)]
        $script:pending.RemoveRange(0, 16 + $len)
        if ($body.Length % 16 -eq 4) { $body = $body[4..($body.Length - 1)] }  # strip return code
        return @{ cmd = $cmd; body = [byte[]]$body }
      }
    }
    $n = $st.Read($buf, 0, $buf.Length)
    if ($n -le 0) { throw "connection closed by device" }
    $script:pending.AddRange([byte[]]$buf[0..($n - 1)])
  }
}

# 1) session key negotiation start
$localNonce = [Text.Encoding]::ASCII.GetBytes('0123456789abcdef')
$f = New-Frame 3 (Protect-Bytes $localKey $localNonce) $localKey
$st.Write($f, 0, $f.Length)
$r = Read-Frame
$plain = Unprotect-Bytes $localKey $r.body
$remoteNonce = [byte[]]$plain[0..15]
$check = [byte[]]$plain[16..47]
$expect = Get-Hmac $localKey $localNonce
if ([Convert]::ToBase64String($check) -ne [Convert]::ToBase64String($expect)) { throw "key check failed: local_key is wrong" }
"OK: local_key accepted by the device (cmd $($r.cmd))"

# 2) negotiation finish
$f = New-Frame 5 (Protect-Bytes $localKey (Get-Hmac $localKey $remoteNonce)) $localKey
$st.Write($f, 0, $f.Length)
$x = New-Object byte[] 16; for ($i = 0; $i -lt 16; $i++) { $x[$i] = $localNonce[$i] -bxor $remoteNonce[$i] }
$sessKey = Protect-Bytes $localKey $x 'None'

# 3) DP_QUERY_NEW (read-only)
$f = New-Frame 0x10 (Protect-Bytes $sessKey ([Text.Encoding]::ASCII.GetBytes('{}'))) $sessKey
$st.Write($f, 0, $f.Length)
$end = (Get-Date).AddSeconds(6)
while ((Get-Date) -lt $end) {
  try { $r = Read-Frame } catch { break }
  if ($r.body.Length -eq 0) { continue }
  $p = Unprotect-Bytes $sessKey $r.body
  $t = [Text.Encoding]::UTF8.GetString($p)
  if ($t.StartsWith('3.4')) { $t = [Text.Encoding]::UTF8.GetString($p, 15, $p.Length - 15) }
  "cmd $($r.cmd): $t"
}
$tcp.Close()
