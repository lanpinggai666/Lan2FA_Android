<div align="center">
  <img src="Assets/logo.svg" width="96" height="96" alt="Lan2FA Logo" />


# Lan2FA


  一种多端储存，加密，同步2FA（MFA）密钥的解决方案。支持Windows，Android，Browser多端同步，支持自部署同步服务。
  
[![最新版本](https://img.shields.io/github/v/release/lanpinggai666/Lan2FA_Android?include_prereleases&sort=semver&label=%E6%9C%80%E6%96%B0%E7%89%88%E6%9C%AC&color=2f80ed)](https://github.com/lanpinggai666/Lan2FA_Android/releases)
[![下载量](https://img.shields.io/github/downloads/lanpinggai666/Lan2FA_Android/total?label=%E4%B8%8B%E8%BD%BD%E9%87%8F&color=2ea44f)](https://github.com/lanpinggai666/Lan2FA_Android/releases)
[![平台](https://img.shields.io/badge/%E5%B9%B3%E5%8F%B0-Android%208%20%E4%BB%A5%E4%B8%8A%20-0078D4)](#-系统要求)
[![许可证](https://img.shields.io/badge/%E8%AE%B8%E5%8F%AF%E8%AF%81-MIT-A42E2B?logo=gnu&logoColor=white)](LICENSE)



[特性](#-特性/Features) · [构建与运行](#-构建与运行) · [注意事项](#-注意事项) · [交流与反馈](#-交流与反馈)
</div>

---

## 相关项目
- [Lan2FA_Web](https://github.com/lanpinggai666/Lan2FA_Web)
- [Lan2FA](https://github.com/lanpinggai666/Lan2FA)
- [Lan2FA_Extension](https://github.com/lanpinggai666/Lan2FA_Extension)
---

## 特性/Features

- 采用Material Design 3
- 支持多端同步
- 代码完全由Gemini 4 Neon 写成，无人工成分，可靠安全
- 支持添加多个账户，支持提前显示下一组验证码
- 支持应用锁，支持生物信息识别
- 多端同步服务可由自己搭建
- 其它特性等你发现～
---

## 注意事项

1. 本项目自带的同步服务（蓝屏钙的云同步服务），因各种原因，导致它不是那么可靠（我会尽力保障可靠性）。还可能跑路(bushi)，有条件的人推荐自己部署～
2. 本项目所附带的服务商logo，是其对应公司/组织/单位的注册商标。若您作为公司/组织/单位的授权代表，认为此行为不妥，请提交Issue，我会尽快解决。
---

## 构建与运行

### 环境要求
- **运行系统**：Android 8.0（API 26）及以上
- **开发工具**：Android Studio（支持 AGP 9.5+）或命令行环境
- **JDK**：JDK 25（项目已配置 `gradle/gradle-daemon-jvm.properties`，Android Studio 内置 JBR 25 可直接使用）
- **Android SDK**：Compile SDK 37、Target SDK 35、Build Tools `36.0.0`

### 本地命令行构建

1. 克隆仓库并配置 `local.properties`（指向本机 Android SDK 路径，例如 `sdk.dir=C\:\\Users\\<用户名>\\AppData\\Local\\Android\\Sdk`）：
   ```bash
   git clone https://github.com/lanpinggai666/Lan2FA_Android.git
   cd Lan2FA_Android
   ```

2. 运行全部 JUnit 单元测试（覆盖 HOTP/TOTP/Steam、`.lanp` v1 加解密、PKCE、双向合并与迁移码解析）：
   ```bash
   # Windows PowerShell
   .\gradlew.bat testDebugUnitTest --no-configuration-cache

   # macOS / Linux
   ./gradlew testDebugUnitTest --no-configuration-cache
   ```

3. 构建 Debug APK（可直接安装调试）：
   ```bash
   .\gradlew.bat assembleDebug --no-configuration-cache
   ```
   输出路径：`app/build/outputs/apk/debug/app-debug.apk`

4. 构建 Release APK（已启用 R8 代码混淆、资源压缩与日志剥离）：
   ```bash
   .\gradlew.bat assembleRelease --no-configuration-cache
   ```
   输出路径：`app/build/outputs/apk/release/app-release-unsigned.apk`（在 Android Studio 中可通过 **Build → Generate Signed App Bundle / APK** 直接签名打包，或使用 `zipalign` + `apksigner` 手动签名）。

### GitHub Actions 自动发布

仓库已配置 [`.github/workflows/release.yml`](.github/workflows/release.yml)，推送 `v*` 标签（如 `git tag v1.0.0 && git push origin v1.0.0`）或在 Actions 页面手动触发即可自动运行单元测试、编译 Release APK 并发布 GitHub Release（附带 `SHA256SUMS.txt`）。

如需在 CI 中自动完成正式签名，在仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secret 即可（未配置时自动输出未签名包）：
- `KEYSTORE_BASE64`：正式 `.jks` / `.keystore` 文件的 Base64 编码
- `KEYSTORE_PASSWORD`：Keystore 密码
- `KEY_ALIAS`：签名密钥别名
- `KEY_PASSWORD`：密钥密码



---

## 交流与反馈
欢迎提交Issue，PR。我会尽快督促哈基米解决～

## 开源许可

本项目基于 [MIT License](LICENSE) 开源；内置第三方二维码编解码库 [quirc](Lan2FA/ThirdParty/quirc/LICENSE)（ISC）与 [QR-Code-generator](Lan2FA/ThirdParty/qrcodegen/LICENSE.md)（MIT）。
