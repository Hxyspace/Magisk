# Hxyspace/Magisk 分支说明

本仓库固定基于上游 Magisk v30.7，在 `main` 分支维护。`v30.7-pinned` 是使用本仓库签名的基线，定制版从 `v30.7.1` 起内置轻量授权管理器。[下载 v30.7.1 完整 APK](https://github.com/Hxyspace/Magisk/releases/tag/v30.7.1)

## 自动 root 授权

用本分支的 APK 修补 boot 时，轻量管理器会随镜像打包。它没有桌面图标，可以独立处理 `su` 请求。

- 主用户（用户 0）的普通应用（UID 10000–19999）首次请求 root 时会自动获得授权，无需用户确认。Magisk 按 UID 保存永久允许策略，后续请求直接使用该策略。
- 从当前源码构建的版本也会自动批准 ADB Shell（UID 2000）的 `su` 请求，前提是 Magisk 的全局 Root 权限允许 ADB。已发布的 v30.7.1 APK 仍只自动授权主用户的普通应用。
- 已有的显式拒绝规则继续生效。

## 使用完整管理器

需要管理模块或调整授权时，可以直接安装上面 Release 中同签名的完整 APK，也可以通过 ADB 打开轻量管理器的升级页，下载同一版本并确认安装。

```sh
adb shell am start --user 0 -a android.intent.action.MAIN \
  -c android.intent.category.INFO -n com.topjohnwu.magisk/.bootstub.UpgradeActivity
```

覆盖安装后，Magisk 保留已有授权记录，新的授权请求按完整管理器的设置处理。
