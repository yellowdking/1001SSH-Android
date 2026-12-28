# 1001SSH Android

**1001SSH** 的 Android 配套客户端（`minSdk 29` / Android 10+，包名 `com.ssh1001.app`），采用统一「如玉似冰」浅灰阶主题，与桌面端 [1001SSH](https://github.com/yellowdking/1001SSH) 共用同一核心引擎并支持多端同步。

![Release](https://img.shields.io/github/v/release/yellowdking/1001SSH-Android?style=flat-square&color=10b981)
![Platform](https://img.shields.io/badge/Platform-Android%2010%2B-38bdf8?style=flat-square)

## 功能概览

- **本地保险库与加密同步**：设备硬件密钥绑定存储、密码锁定与自动锁定、WebDAV 加密自动同步与快照恢复。
- **多端同步**：支持与桌面端 [1001SSH](https://github.com/yellowdking/1001SSH) 配对推送、离线收件箱及扫码/房间码直传，支持自建中继：
  ```bash
  docker run --rm -v synctool_data:/data bbplin/synctool:latest init --public-host <公网IP>
  docker run -d --name synctool-relay --restart unless-stopped -p 54843:54843 -e SYNCTOOL_SPOOL_EPHEMERAL_WRAP=true -v synctool_data:/data bbplin/synctool:latest
  ```
- **SSH、终端与隧道**：多标签终端、tmux 自动续接、多会话广播输入、本地/远程/动态端口转发隧道、Ed25519 / RSA 密钥生成与一键部署、跳板机与 SOCKS5/HTTP 代理、粘贴安全拦截、关键字高亮与智能补齐。
- **SFTP 与跨机直传**：目录浏览、上传/下载、服务器间流式直传、在线文本编辑（<= 256 KB）、远程压缩/解压与权限设置。
- **运维与批处理**：实时主机监控栏、运维面板（端口/进程/容器与 Compose 更新）、会话反向代理加速、批量命令执行、主机延迟测速与 6 组运维预设模板。

## 下载与安装

前往 **[Releases](https://github.com/yellowdking/1001SSH-Android/releases/latest)** 下载最新版 APK（`1001SSH-Android-v<版本>-release.apk`）。

## 本地开发与构建

```bash
# 1. 编译 Go 核心 AAR（需安装 Android NDK 与 gomobile）
(cd go-bridge && gomobile bind -target=android/arm64,android/amd64 -androidapi 29 -javapkg=com.ssh1001.core -ldflags="-s -w" -o ../app/libs/ssh1001core.aar ./ssh1001core)

# 2. 运行单元测试、Lint 与构建 APK
gradle testDebugUnitTest lintDebug assembleDebug assembleRelease
```
