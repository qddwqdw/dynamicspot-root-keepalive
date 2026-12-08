# dynamicSpot Root 授权与 Android 11+ 系统常驻守护方案

本项目是一套针对已获取 Root 权限设备（重点适配 **Android 11 / ColorOS / 低内存机型**）的增强实现与 **Magisk / KernelSU / APatch** 模块方案，解决灵动岛（`com.jamworks.dynamicspot` v2.01）在低配机上频繁被 `lmkd` 杀后台、无障碍与通知监听掉线后需手动重新启用的问题。

---

## 一、直接下载成品（开箱即用）

如果你不想自己编译，可以直接下载仓库内预构建好的模块刷入包：

- **成品模块包**：[`releases/dynamicSpot-2.01-root-persistent-module-android11.zip`](releases/dynamicSpot-2.01-root-persistent-module-android11.zip)（也可在 [GitHub Releases 页面](https://github.com/qddwqdw/dynamicspot-root-keepalive/releases/latest) 直接下载）
- **文件大小**：`6,757,251` 字节
- **SHA-256**：`d7151a6dd8a057fe0d26d3d8cf433bd774c0f4c47c149a0213b4047678a54360`
- **适用环境**：Android 9+（重点验证 **Android 11 / API 30**、ColorOS 11 / Realme UI 2.0、Magisk 20.4+ / 30.x、KernelSU、APatch）

### 成品刷入方法（Magisk / KernelSU / APatch）

1. **前置清理**：如果手机上此前安装过其他来源或不同签名的 dynamicSpot，请先**卸载**（避免签名冲突；若此前装的是同作者密钥的直装版 `200142`，可直接刷模块升级为 `200143` 保留配置）。
2. **刷入重启**：打开 Magisk（如 30.6）->「模块」->「从本地安装」，选择 `dynamicSpot-2.01-root-persistent-module-android11.zip`，刷入后**重启手机**。
3. **排除列表提示**：⚠️ **切勿**将 `com.jamworks.dynamicspot` 加入 Magisk Zygisk 排除列表（DenyList）。
4. **验证生效**：解锁进入桌面等待 5~10 秒即可自动完成 Root 授权与保活；可在 Root 终端执行以下命令检查状态：
   ```sh
   su -c "cat /data/adb/dynamicspot_watchdog.log"
   su -c "dumpsys activity processes | grep -A 3 dynamicspot"
   ```
   正常时可在输出中看到 `PERS` / `-800` 常驻优先级标识。
5. **异常恢复**：若极少数魔改 ROM 出现系统冲突，通过 Magisk 安全模式或 Recovery 删除 `/data/adb/modules/dynamicspot_root_persistent` 后重启即可完整恢复。

---

## 二、核心原理与架构

1. **应用端 Root 直授与保活辅助（`app-patch/src/`）**
   - `RootManager.java`：启动与点击权限开关时优先执行 `su -c id` 申请 Root，随后通过 Shell 直授：
     - 通知读取监听（`cmd notification allow_listener` + `enabled_notification_listeners`）
     - 无障碍服务（保留已有其他无障碍服务并追加自身，按需自动重绑触发系统连接）
     - Doze / 电池优化白名单（`dumpsys deviceidle whitelist`、`cmd deviceidle whitelist`、`am set-standby-bucket active`）
     - AppOps 后台放行与 `pm grant` 权限；Root 不可用时平滑回退原系统设置页。
   - `RootKeepAliveService.java`：低优先级静默前台保活通道（搭配 `NotificationObserverSpot` 渠道过滤，防止灵动岛反复弹窗自身通知）、60 秒守护心跳、`AlarmManager` 断连唤醒与 Android 11 / Android 14+ 兼容。
   - `RootBootReceiver.java`：监听 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED`、`ACTION_ROOT_KEEPALIVE_TICK`；显式关闭 `directBootAware`，防止 Android 11 FBE 解锁前启动触发崩溃。

2. **Magisk / KernelSU / APatch 系统常驻与进程外守护（`module/`）**
   - `/system/priv-app` + `android:persistent="true"`：让 Android 11 `ActivityManagerService` 将进程锁定在系统常驻 `-800` 优先级，大幅降低低配机 `lmkd` 查杀概率。
   - `privapp-permissions-com.jamworks.dynamicspot.xml`：预声明 `WRITE_SECURE_SETTINGS` 等特权权限白名单，避免 Android 11 强制校验阻断开机。
   - `dynamicspot-whitelist.xml`：配置系统级省电、流量与隐式广播白名单。
   - `service.sh`：脱离 App 进程独立运行的 `uid=0` 轻量 Shell 守护（纯 Toybox 内建命令，无需 `awk`），解锁后每 5 秒刷新 `oom_score_adj = -900`，每 15 秒通过 `dumpsys activity services` 检测无障碍/通知监听是否真正绑定；离线时自动补授权并静默重绑（同时放行 Android 11 `AUTO_REVOKE_PERMISSIONS_IF_UNUSED`）；尊重用户在 App 内手动关闭总开关（`prefAlwaysOn="false"`）。

---

## 三、仓库目录结构

```text
.
├── LICENSE
├── README.md
├── app-patch/
│   ├── PATCH_NOTES.md              # 清单修改与 Smali Hook 接入点说明
│   ├── src/com/jamworks/dynamicspot/
│   │   ├── RootBootReceiver.java
│   │   ├── RootKeepAliveService.java
│   │   └── RootManager.java
│   └── stubs/com/jamworks/dynamicspot/ # 仅用于独立编译 Java 的最小签名 Stub
├── module/
│   ├── META-INF/com/google/android/
│   ├── customize.sh                # 安装校验、提示与清理 package_cache
│   ├── module.prop
│   ├── service.sh                  # 进程外独立 Root 守护脚本
│   ├── uninstall.sh                # 卸载清理守护与缓存
│   └── system/
│       ├── etc/permissions/privapp-permissions-com.jamworks.dynamicspot.xml
│       ├── etc/sysconfig/dynamicspot-whitelist.xml
│       └── priv-app/DynamicSpot/
├── releases/
│   └── dynamicSpot-2.01-root-persistent-module-android11.zip
└── scripts/
    ├── build-root-classes.sh       # 编译 app-patch 为 Smali
    └── pack-module.sh              # 一键校验并打包 Magisk 模块 zip
```

---

## 四、从零构建方法（Build from Source）

### 环境依赖
- **JDK**：17 或 21（支持 `javac --release 8`）
- **Android SDK**：
  - `platforms/android-35/android.jar`（或 API 34/36）
  - `build-tools/35.0.0/` 中的 `d8`、`zipalign`、`apksigner`（⚠️ build-tools `34.0.0` 的 `d8` 在 JDK 21 下编译匿名内部类会触发 NPE，建议使用 `35.0.0+`）
- **Apktool**：`3.0.2+`（确保与目标 APK 资源编译兼容）
- **Python 3**（`build-root-classes.sh` 用于将 `classes.dex` 临时打包供 `apktool` 拆解为 Smali）

### 构建步骤

#### 第 1 步：反编译基础 APK
```sh
apktool d your-dynamicspot-2.01.apk -o apktool_out
```

#### 第 2 步：编译新增 Root 类为 Smali 并合入
运行本仓库提供的编译脚本：
```sh
sh scripts/build-root-classes.sh
```
脚本会结合 `app-patch/stubs/` 与 `app-patch/src/` 生成全部 `Root*.smali` 到 `build/root_smali/smali/com/jamworks/dynamicspot/`，将其复制到 `apktool_out/smali_classes2/com/jamworks/dynamicspot/`：
```sh
mkdir -p apktool_out/smali_classes2/com/jamworks/dynamicspot
cp build/root_smali/smali/com/jamworks/dynamicspot/*.smali \
   apktool_out/smali_classes2/com/jamworks/dynamicspot/
```

#### 第 3 步：接入清单与 Smali Hook
对照 [`app-patch/PATCH_NOTES.md`](app-patch/PATCH_NOTES.md) 修改 `apktool_out/AndroidManifest.xml` 与对应类中的 Hook：
- 注册 `RootKeepAliveService` 与 `RootBootReceiver`（保持 `android:directBootAware="false"`，不要监听 `LOCKED_BOOT_COMPLETED`）；
- 若构建 `/system/priv-app` 常驻版，在 `<application>` 添加 `android:persistent="true"`，并清理原有的异常包签名退出检测（如 `SettingsHome.E1()`）；
- 根据需要调整 `apktool_out/apktool.yml` 中的 `versionCode`。

#### 第 4 步：回编、4 字节对齐与 v1+v2+v3 签名（保障 Android 11 兼容）
```sh
apktool b apktool_out -o rebuilt-unsigned.apk

/opt/android-sdk/build-tools/35.0.0/zipalign -f -p 4 \
  rebuilt-unsigned.apk rebuilt-aligned.apk

# 如无签名密钥，可用 keytool 生成 RSA 2048 测试密钥
/opt/android-sdk/build-tools/35.0.0/apksigner sign \
  --ks ~/.android/debug.keystore \
  --ks-key-alias androiddebugkey \
  --ks-pass pass:android \
  --key-pass pass:android \
  --v1-signing-enabled true \
  --v2-signing-enabled true \
  --v3-signing-enabled true \
  --out DynamicSpot.apk \
  rebuilt-aligned.apk
```
确认关键兼容项：
```sh
/opt/android-sdk/build-tools/35.0.0/apksigner verify -v --print-certs DynamicSpot.apk
unzip -lv DynamicSpot.apk | grep resources.arsc   # 必须为 Stored (0%)
```

#### 第 5 步：打包 Magisk / KernelSU / APatch 模块
1. **方式 A（系统常驻一体包）**：将 `DynamicSpot.apk` 放到 `module/system/priv-app/DynamicSpot/DynamicSpot.apk`；
2. **方式 B（纯外置守护包）**：若不替换系统 APK，删除 `module/system/priv-app/` 与 `module/system/etc/permissions/`；
3. 运行打包脚本生成模块包 `dist/dynamicspot-root-module.zip`：
   ```sh
   sh scripts/pack-module.sh
   ```

---

## 版权与使用提示
- 本项目脚本、模块配置与原创 Java 辅助代码采用 [`LICENSE`](LICENSE)（MIT）开源；
- 如需公开发布二次构建产物，请自行评估第三方原版应用条款及合规风险，建议仅用于个人学习研究与已获授权设备维护。
