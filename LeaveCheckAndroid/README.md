# 带齐了吗 (LeaveCheck) · 原生 Android (Kotlin) 工程

本工程采用 **Kotlin + Material 3 + 原生 `LocationManager` + `WifiManager` + 前台常驻服务** 实现，**零 Google Play 服务 (GMS) 依赖**，可直接适配华为、荣耀、小米、OPPO、vivo 等全部国产安卓手机。

## 获取 APK 安装包的两种方式

### 方式一：零本地环境 · GitHub 云端自动打包（推荐）
1. 在 GitHub 新建一个仓库，将本压缩包解压后的全部文件上传至仓库根目录（注意包含 `.github/workflows/build-apk.yml`）。
2. 打开仓库顶部的 **Actions** 页面，等待约 2 分钟自动构建完成。
3. 在构建详情页底部的 **Artifacts** 中直接下载 `LeaveCheck-Android-APK`，解压后即可获得 `app-debug.apk` 安装到安卓手机。

### 方式二：使用 Android Studio 本地一键出包
1. 安装 [Android Studio](https://developer.android.com/studio)，选择 **Open** 打开本解压目录。
2. 等待 Gradle Sync 完成（若国内网络较慢，可取消 `settings.gradle.kts` 中阿里云镜像注释）。
3. 点击顶部菜单 **Build → Build Bundle(s) / APK(s) → Build APK(s)**，生成的安装包位于 `app/build/outputs/apk/debug/app-debug.apk`。

## 安卓手机后台保活建议
安装后首次启动请授予：
1. **位置权限 → 始终允许**（Android 读取当前 Wi-Fi SSID 与后台地理围栏必需）。
2. **通知权限 → 允许**（用于离场时弹出横幅提醒与锁屏提醒）。
3. **电池优化 → 无限制**（防止国产系统在锁屏后清理后台守护服务）。
