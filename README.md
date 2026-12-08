# GravitySSH Android

Android companion client for **GravitySSH** (`v2.5.4`, `minSdk 29`), featuring 4 built-in skins (`深空暗夜`, `白灰极简`, `液态玻璃`, `青花翠绿`), SSH/SFTP management, port-forwarding tunnels, Jump Host & SOCKS5/HTTP proxy tunneling, session reverse proxy & system update/script pull acceleration, VPS quick ops, batch execution & terminal broadcast, host monitoring, local vault encryption & snapshots, and multi-device sync with GravitySSH (Windows / macOS / iOS).

## Key Features
- **Local Vault & Snapshots**: Android Keystore encryption + optional Master Password & Biometric lock, with local encrypted vault snapshots and one-tap restore.
- **Multi-Device Sync**: Paired device push, offline inbox, QR code & 8-char room transfer over default or self-hosted relay.
- **SSH, Terminal & Tunnels**: Multi-tab xterm-256color VT100 terminal with `tmux` auto-attach, multi-tab terminal broadcast, SSH local/remote/dynamic port-forwarding tunnels, Ed25519 / RSA-4096 key generator & deployer, IPv6 + Jump Host & SOCKS5/HTTP proxy, Paste Guard, Keyword Highlighting, and Autocomplete.
- **SFTP & Cross-Server Transfer**: Directory browsing, upload/download, direct server-to-server streaming SFTP transfer, online text editor (<= 256 KB), compress/extract, permissions, and fast delete.
- **VPS Ops, Batch & Latency**: Real-time RTT/CPU/RAM/Disk/Net/Load/GPU strip, quick ops drawer (listening ports, top processes, Docker containers & logs), multi-host batch execution, one-tap host latency probe, and built-in Linux ops presets.

## Self-Hosted Sync Relay (Optional)
```bash
docker run --rm -v synctool_data:/data bbplin/synctool:latest init --public-host <公网IP>
docker run -d --name synctool-relay --restart unless-stopped -p 54843:54843 -e SYNCTOOL_SPOOL_EPHEMERAL_WRAP=true -v synctool_data:/data bbplin/synctool:latest
```

## Build & Release (`v2.5.4`)
```bash
(cd go-bridge && gomobile bind -target=android/arm64,android/amd64 -androidapi 29 -javapkg=com.gravityssh.core -ldflags="-s -w" -o ../app/libs/gravitycore.aar ./gravitycore)
gradle testDebugUnitTest lintDebug assembleDebug assembleRelease
# Release artifact: GravitySSH-Android-v2.5.4-release.apk
```
