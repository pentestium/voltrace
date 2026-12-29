<p align="center">
  <img src="branding/logo.svg" width="120" alt="Voltrace logo">
</p>

# Voltrace

A per-app firewall and traffic analyzer for Android that needs no root.

Voltrace shows where each app on your phone connects, lets you block apps, countries and
domains, and records traffic as `.pcap` files for Wireshark. Everything runs on the phone:
there is no account, no server and no analytics.

> **Status: early.** The app builds and installs, but it has had very little testing on real
> devices. Expect bugs, especially in the packet forwarding.

## Screenshots

<p align="center">
  <img src="docs/screenshots/apps.png" width="250" alt="Apps tab with the protection switch and Watch and Block controls for each app">
  <img src="docs/screenshots/insights.png" width="250" alt="Insights tab with data per day and the top apps, countries and destinations">
  <img src="docs/screenshots/tools.png" width="250" alt="Tools tab with network recap, hidden camera check, internet check, speed test, alerts and troubleshooting">
  <img src="docs/screenshots/rules.png" width="250" alt="Rules tab with blocklists, app lock, blocked countries and blocked domains">
  <img src="docs/screenshots/captures.png" width="250" alt="Packet captures screen listing saved pcap files">
</p>

## What it does

**Firewall**
- Block an app's internet access completely, or just watch it.
- Block whole countries or individual domains (and everything under them).
- Subscribe to public blocklists of ad, tracker and malware servers, with an allow-list for
  the ones that break an app.

**Traffic analysis**
- Live list of every connection of the watched apps: host name, IP, port, protocol
  (TLS, HTTP, DNS, QUIC), bytes sent and received, and the destination country.
- Filter by app, status (open, closed, blocked, failed), country, or free text.
- Packet view per connection: direction, TCP flags, sequence numbers, length and a hex dump.
- Capture to standard `.pcap` files, for the whole session, one app, or one connection, and
  save them on the phone or send them straight to an SMB server.

**History and alerts**
- Connections are kept on the phone for 30 days, with per-day charts and top apps,
  countries and destinations.
- A notification the first time an app contacts a new country or a new host.

**Network tools**
- Wi-Fi device scan that names devices and what they are, camera-like device check, connection troubleshooting
  (ping, traceroute, port scan), internet check and speed test.

**File shares**
- SMB/CIFS client for Windows PCs, NAS boxes and Samba servers: saved server profiles, browse
  shares, download, upload, create folders and delete.

**Convenience**
- Quick Settings tile and home-screen widget to switch protection on or off.
- App lock: require fingerprint or the screen-lock PIN before rules can be changed.

## How it works

Android only lets an app see other apps' packets if it registers as a VPN. Voltrace sets up a
**local** VPN with `VpnService`: the apps you mark are routed into it, and a small userspace
TCP/UDP forwarder re-creates each connection as a normal socket. Along the way each flow is
attributed to its app, checked against your rules, logged and optionally written to a capture
file. No traffic is sent to a remote VPN server.

Apps you have not marked keep using the network directly and are not touched.

## Limits

- **IPv4 only.** Watched and blocked apps are forced onto IPv4.
- **No HTTPS decryption.** You see where traffic goes and how much, not its contents.
- **One VPN at a time.** Android allows a single active VPN, so Voltrace cannot run alongside
  a real VPN app.
- **Rules cover marked apps only.** Country, domain and blocklist rules apply to apps marked
  Watch, because only those are routed through Voltrace.
- **Name-based rules can be dodged.** An app that uses its own encrypted DNS and hides the
  site name can get past domain rules and blocklists. Country rules still apply.
- **Country is approximate.** It reflects where an address is registered.
- **Device recognition is best-effort.** Devices are identified from what they announce
  (Bonjour, UPnP, NetBIOS) and from their open ports. Android 11+ does not let apps read
  hardware (MAC) addresses, so a device that announces nothing stays unidentified. The camera
  check is a heuristic, not proof.

## Requirements

- Android 10 (API 29) or newer.

## Download

Prebuilt APKs are on the repository's **Releases** page, one per Android version (they are
the same app; pick the one matching your phone, or `android16` if unsure). Android will ask
you to allow installing from an unknown source.

Builds from version 1.1 on are signed with the project's release key. The earlier 1.0 test
build used a different key, so uninstall 1.0 before installing a newer version; that clears
its rules and history.

## Security notes

- **Turn on Always-on VPN.** In Android's settings, under VPN, enable *Always-on VPN* and
  *Block connections without VPN* for Voltrace. Without it, apps regain network access whenever
  Voltrace is not running, for example after the system stops it.
- **Captures are private.** `.pcap` files hold real traffic, so they are kept in the app's
  private storage and leave it only when you export one.
- **Secrets stay on the phone.** Saved SMB passwords are encrypted with a key in the Android
  Keystore, and nothing is included in backups or device transfers.
- **Cleartext is off.** The app refuses unencrypted HTTP, except for the look-ups it makes to
  devices on your own network during a scan, which only speak plain HTTP.
- **App lock is a convenience barrier.** It stops someone holding your unlocked phone from
  changing rules in the app; it does not protect against someone who can clear the app's data
  or uninstall it.

## Building

You need JDK 17 and the Android SDK (platform 36). The app targets Android 16 (API 36).

1. Create `local.properties` in the project root pointing at your SDK:
   ```
   sdk.dir=/path/to/Android/sdk
   ```
2. Build the debug APK:
   ```
   ./gradlew assembleDebug
   ```
3. The APK is written to `app/build/outputs/apk/debug/app-debug.apk`.

Opening the folder in Android Studio works too.

### One APK per Android version

`build-all.ps1` (Windows) and `build-all.sh` (Linux, macOS) build a signed release APK for
each Android version from 10 to 17 into `dist/`. The APKs are the same app; they differ only
in the Android version they declare as their target.

```
./build-all.sh              # all eight
./build-all.sh 15 16 17     # only these
VOLTRACE_VERSION=1.2 ./build-all.sh
```

```
.\build-all.ps1 -Only 15,16,17 -Version 1.2
```

Signing: give the script a properties file with `storeFile`, `storePassword`, `keyAlias` and
`keyPassword` (`-SigningProps` or `VOLTRACE_SIGNING_PROPS`), kept outside the repository.
Without one it falls back to the Android debug key, which is fine for testing only.

## Project layout

| Path | Contents |
|---|---|
| `app/src/main/java/com/voltrace/app/vpn/` | VPN service, packet forwarder, pcap writer, alerts |
| `app/src/main/java/com/voltrace/app/data/` | Rules, connection log, history database, blocklists, country lookup |
| `app/src/main/java/com/voltrace/app/tools/` | Network tools (scan, ping, ports, speed test) |
| `app/src/main/java/com/voltrace/app/ui/` | Jetpack Compose screens |
| `tools/GeoIpConvert.java` | Converts a country CSV into the bundled lookup table |
| `branding/` | Logo |

## Permissions

| Permission | Why |
|---|---|
| VPN (`BIND_VPN_SERVICE`) | See and filter the traffic of the apps you mark |
| `QUERY_ALL_PACKAGES` | List installed apps |
| `PACKAGE_USAGE_STATS` | Show data used per app this month (optional) |
| `POST_NOTIFICATIONS` | Status notification and alerts |
| `RECEIVE_BOOT_COMPLETED` | Switch protection back on after a reboot |
| `USE_BIOMETRIC` | App lock |
| `ACCESS_LOCAL_NETWORK` | Reach devices on your own network (asked for on Android 17+) |
| `INTERNET` | Forward traffic, download blocklists, run the tools |

## Third-party data and services

- **Country lookup:** [IP to Country Lite](https://db-ip.com) by DB-IP, licensed CC BY 4.0,
  bundled as `app/src/main/assets/geoip.bin`.
- **Font:** [Figtree](https://github.com/erikdkennedy/figtree), SIL Open Font License.
- **Blocklists:** downloaded at the user's request from their publishers (Peter Lowe's list,
  StevenBlack hosts, AdGuard DNS filter). They are not bundled and keep their own licences.
- **Speed test:** uses Cloudflare's public speed test endpoints.
- **SMB client:** [jcifs-ng](https://github.com/AgNO3/jcifs-ng) (LGPL-2.1) with
  [Bouncy Castle](https://www.bouncycastle.org) for its cryptography.

## Responsible use

The port scanner and network scan are meant for devices and networks you own or are allowed
to test.

## Licence

Voltrace is released under the [MIT License](LICENSE): anyone may use, copy, modify and
distribute it, including commercially, as long as the copyright notice is kept.

The bundled country table and font keep their own licences, listed under
[Third-party data and services](#third-party-data-and-services).
