# tools

Small PowerShell scripts used while mapping the device. They need nothing but Windows PowerShell 5.1
and are **read-only**: none of them writes a value to the heat pump.

| Script | What it does |
|---|---|
| `tuya-query.ps1` | One Tuya 3.4 session over the LAN: key negotiation, then `DP_QUERY_NEW`. Prints every data point. |
| `tuya-logger.ps1` | Repeats that query every N seconds and appends the readings to a CSV file. |
| `tuya-cloud-query.ps1` | Same readings through Tuya OpenAPI: token, online state, shadow properties. |
| `tuya-cloud-get.ps1` | Signed `GET` on any OpenAPI path, e.g. the thing model of the product. |

All four take the path of a config file as their first argument. Copy `device.example.json` to
`device.local.json` (git-ignored) and fill it in:

```powershell
powershell -File tools\tuya-query.ps1 device.local.json
```

```powershell
powershell -File tools\tuya-logger.ps1 device.local.json log.csv 30 24
```

The device id and local key come from the Tuya IoT platform (Cloud → Devices) once the heat pump is
linked to a cloud project.
