# 简记

个人 Android 记账应用，支持多账本、收支记录、搜索筛选、Excel 导入导出和月度统计。

## 安装

最新版安装包位于 [dist/简记-v1.4.1.apk](dist/简记-v1.4.1.apk)，校验文件位于 [dist/简记-v1.4.1.apk.sha256](dist/简记-v1.4.1.apk.sha256)。

## 开发

Android 界面源文件为 `android-app.html`，原生容器位于 `android/`。使用 JDK 17 和 Android SDK 34，在 `android/` 下运行 `./gradlew :app:assembleRelease --no-daemon` 构建发布包。发布签名材料需由维护者在本机配置。

详细说明见 [运行说明](运行说明.md)、[设计方案](设计方案.md) 和 [多端同步技术方案](多端同步技术方案.md)。1.4.1 的调整见 [版本更新说明](版本更新-v1.4.1.md)，更早的 1.4.0 变更见 [版本更新-v1.4.0.md](版本更新-v1.4.0.md) 和 [CHANGELOG](CHANGELOG.md)。`app/` 保存早期桌面交互示例。
