# Data point map — AHPH-MM10

Source: the product's Tuya *thing model*, cross-checked against live readings over the LAN. The unit
publishes 66 data points; the ones the app uses are described here.

`×0.1` means the device value is divided by ten (`400` → 40.0 °C). **rw** = writable, **ro** = read-only.

## Control (rw)

| DP | Code | Meaning | Range |
|---|---|---|---|
| 1 | `switch` | Power | bool |
| 109 | `work_mode` | Mode | `cool`, `heat`, `auto`, `hot_water`, `cool_hot_water`, `heat_hot_water`, `auto_dhw` |
| 102 | `cool_temp_set` | Cooling water set-point | 7–25 °C (×0.1) |
| 103 | `heat_temp_set` | Heating water set-point | 25–65 °C (×0.1) |
| 104 | `hot_water_temp_set` | Domestic hot water set-point | 25–60 °C (×0.1) |
| 105 | `auto_temp_set` | Set-point in auto mode | 7–60 °C (×0.1) |
| 164 | `idr_temp_set` | Room set-point | ×0.1, limits in DP 150/151 |
| 101 | `mute` | Silent mode | bool |
| 165 | `holiday_sw` | Holiday mode | bool |
| 158 | `auto_heat_temp_set_z1` | Zone 1 auto heating set-point | ×0.1 |
| 159 | `zone_select` | Zone selection | `"0"`–`"3"` |
| 160–163 | `*_z2` | Zone 2 settings | ×0.1 |

## Measurements (ro)

| DP | Code | Meaning | Unit |
|---|---|---|---|
| 181 | `tidr` | Room temperature | °C ×0.1 |
| 106 | `in_water_temp` | Water in (return) | °C ×0.1 |
| 107 | `out_water_temp` | Water out (flow) | °C ×0.1 |
| 108 | `tank_temp` | Hot-water tank | °C ×0.1 |
| 118 | `amb_temp` | Outdoor air | °C ×0.1 |
| 119 | `disc_temp` | Compressor discharge | °C ×0.1 |
| 120 | `back_temp` | Compressor suction | °C ×0.1 |
| 121 | `comp_freq` | Compressor frequency | Hz |
| 122 / 123 | `m_eev` / `a_eev` | Main / auxiliary expansion valve | steps (0–480) |
| 124 | `ac_fan` | AC fan | `close` / `low_spd` / `high_spd` |
| 125 / 126 | `dc_fan1` / `dc_fan2` | DC fans | rpm |
| 127 | `flow_rate` | Water flow | m³/h ×0.1 |
| 128 | `ac_vol` | Mains voltage | V |
| 129 | `ac_curr` | Mains current | A ×0.1 |
| 116 | `pump_sta` | Water pump running | bool |
| 117 | `valve` | Four-way valve | bool |
| 115 | `defrost` | Defrosting | bool |
| 114 | `freeze` | Anti-freeze protection | bool |
| 110 | `protect_flag` | A protection is active | bool |
| 130 | `fault_flag` | A fault is present | bool |
| 6 | `fault` | Fault codes | bitmap: E01–E16, P01–P14 |
| 131 | `mode_valid` | Modes this installation allows | `"0"`–`"7"` |
| 180 | `auto_run_tar_mode` | What auto mode is currently doing | `"0"` / `"1"` |

## Limits and installer settings (ro)

| DP | Meaning |
|---|---|
| 132–149 | Upper and lower set-point limits for zones 1 and 2 (cooling, heating, auto) |
| 136 / 137 | Hot-water limits |
| 150 / 151 | Room set-point limits |
| 152–157 | Thermostat type and zone operating mode |

## Derived values

The device reports no power, energy or efficiency figures. The app computes them from the raw points:

| Value | Formula |
|---|---|
| Electrical power (W) | `DP128 × DP129 / 10` |
| Heat output (kW) | `DP127/10 × 1.163 × (DP107 − DP106)/10` — flow in m³/h, 1.163 kWh/(m³·K) for water |
| COP | heat output ÷ electrical power, averaged over ten minutes on screen and over the period in the energy log |

## Notes from the field

- **DP 115 (defrost)** has not been seen `true` in any log collected so far, so defrost detection
  should not rely on that flag alone.
- Values the wall controller shows on its parameter pages but the Tuya interface does not carry:
  liquid-line temperature, low-side saturation temperature and water-pump output percentage.
