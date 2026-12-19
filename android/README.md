# 简记 Android APP

## 架构

- 原生 Android Java WebView 容器；
- APK 内置本地 HTML/CSS/JS 界面；
- JavaScript Bridge 负责 Excel 账单导入和导出；
- V1.4.1 使用 WebView `localStorage` 保存数据；
- 后续同步版迁移 Android SQLite 和 Windows PocketBase。

## 包信息

- 应用名称：简记
- 包名：`com.fanxin.jianji`
- 版本：`1.4.1`（versionCode 6）
- minimum SDK：24（Android 7.0）
- target SDK：34

## 构建

```bash
cd /Users/fanxin/Documents/ChatGPT/记账软件/android
./gradlew :app:assembleRelease --no-daemon
```

APK 输出：

```text
app/build/outputs/apk/release/app-release.apk
```

Gradle 会自动将根目录的 `android-app.html` 同步为 APK 资源。

## 校验

```bash
./gradlew :app:lintRelease --no-daemon
"$HOME/Library/Android/sdk/build-tools/34.0.0/apksigner" verify --verbose app/build/outputs/apk/release/app-release.apk
```

## 安装

```bash
adb install -r ../dist/简记-v1.4.1.apk
```

## 导出目录

Android 版账单导出文件保存在：

```text
Download/简记/
```

Android 10 及以上使用 MediaStore；Android 7～9 使用传统外部存储并请求权限。

## 导入

在“账本”页选择“选择 Excel 文件”，通过系统文件选择器选取 `.xlsx`。导入前会显示预览数量；确认后将有效记录添加到当前账本。支持日期、类型、金额、一级/二级分类、备注和人民币货币字段；同一文件重复导入会被跳过。

## 签名

签名材料和密码位于：

```text
keystore/jianji-release.jks
keystore.properties
```

两者均已忽略版本控制，必须妥善保存。后续升级包必须继续使用同一签名密钥。
