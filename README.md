# TetherGuard

**Root Hotspot & Tethering Router Manager for Android**

Turn a rooted Android phone into a controllable portable 4G/5G router with kernel-level speed caps (`tc htb` + `ifb0`), per-device data usage accounting (`iptables` / `ip6tables`), device categorization (**PC / Phone / Tablet / Other**), Quick Settings toggle, and an optional PIN-protected local/Tailscale Web Dashboard.

---

## Features

- **Kernel-Level Speed Shaping (`tc htb` + `ifb0`)**
  - **Global Device Limit:** Caps total upstream download bandwidth (the host phone + all shared clients combined) via `clsact` ingress redirection into `ifb0`.
  - **Wi-Fi Hotspot & USB Tethering Limits:** Separate shared ceilings on `ap0`/`wlan*` and `rndis0`/`ncm0` using `HTB` class trees.
  - **Per-Device Speed Limits:** Assign custom bandwidth limits to individual connected clients (`u32` IPv4 / `fw` IPv6 class filters) or block internet access with one tap.
  - **Precision Controls:** Logarithmic slider, quick presets (`5 / 10 / 20 / 50 Mbps`), and exact numeric input in either **`Mbps`** or **`KB/s`** (`1 Mbps = 125 KB/s`).
- **Automatic Client Discovery & Categorization**
  - Discovers connected Wi-Fi hotspot and USB tethered clients via `ip neigh`, DHCP/tethering leases, and built-in MAC OUI vendor lookup.
  - Categorizes clients into **PC**, **Phone**, **Tablet**, or **Other** with persistent custom names keyed by MAC address.
  - Detects locally administered (**Randomized MAC**) addresses and alerts the user for stable tracking.
- **Persistent Quota & Per-Device Usage Tracking**
  - Dedicated `TG_ACCT_FWD` chains (`iptables` + `ip6tables`) with SQLite delta accumulation that survives hotspot toggles and reboots.
  - Monthly billing-cycle quota bar (e.g., 80 GB with custom reset day) plus category breakdown including **This Device** traffic.
- **VPN Hotspot Sharing (Root Policy Routing)**
  - Routes Wi-Fi Hotspot (`ap0`/`wlan*`) and USB Tethering (`rndis0`/`ncm0`) client traffic through the phone's active VPN tunnel (`tun*`, `wg*`, `ppp*`, or Tailscale Exit Node) via policy routing table `66` (`pref 6590`/`6600`), `iptables` `MASQUERADE`, and `TCPMSS` clamping.
  - Automatic IPv6 leak protection when the active VPN is IPv4-only, plus an optional **VPN Kill Switch** that blocks tethered clients if the VPN drops.
  - Automatically distinguishes native root `tailscale0` management tunnels from internet VPN tunnels so SSH/Web UI stays reachable without misrouting hotspot traffic.
- **Embedded Remote Web Dashboard (Optional, Off by Default)**
  - Zero-dependency embedded HTTP server (`:8888`) with optional PIN protection (disabled by default for instant Tailscale access).
  - Enforces private LAN / Hotspot / Tailscale (`100.64.0.0/10`) client IP filtering — rejects public internet clients.
  - View modem telemetry (battery, temperature, LTE band, `RSRP`/`SINR`, RAM, uptime), live rates, monthly quota, device breakdown, toggle `TTL=65` and **VPN Hotspot Sharing / Kill Switch**, adjust sliders/exact limits, and block/unblock devices from another phone or PC browser.
- **Clean & Zero-Residue Kernel Management**
  - Single persistent `su` session (Magisk, KernelSU, APatch compatible).
  - Dedicated `TG_*` chains and `prio 100` ingress filters; stopping the monitor cleans all rules without touching Android's system firewall or `clsact` rules.
  - Optional Android 12+ BPF tether offload toggle (`tether_offload_disabled`) and `TTL=65` carrier hotspot-throttling bypass.

---

## Requirements

- **Android 10+** (`minSdk 29`)
- **Root access** (Magisk, KernelSU, or APatch)
- Kernel with `CONFIG_NET_SCH_HTB=y`, `CONFIG_IFB=y`, `CONFIG_NET_CLS_U32=y`, and `iptables` (standard on most MediaTek / Qualcomm Android 10–15 kernels)

---

## Build

```bash
./gradlew testDebugUnitTest assembleDebug
```

For a signed R8 release build, provide `keystore.properties` (excluded by `.gitignore`) and run:

```bash
./gradlew assembleRelease
```

---

## Architecture

- `model/` — Immutable domain models, speed/byte formatters (`Mbps` ↔ `KB/s`), and UI state
- `root/` — Persistent `su` shell, interface & neighbor discovery, MAC OUI classifier, and `tc htb` / `iptables` engine
- `data/` — Zero-dependency SQLite usage store, billing cycle math, and preferences store
- `service/` — Coordinator controller, foreground monitor service, `BootReceiver`, and Quick Settings tile
- `ui/` — Material 3 Jetpack Compose screens (`Overview`, `Devices`, `Settings`)
- `web/` — PIN-protected local/Tailscale HTTP dashboard (`assets/web/index.html`)

---

## License

[MIT](LICENSE)
