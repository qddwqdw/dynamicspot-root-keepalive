# 应用端补丁与接入说明（Patch Notes）

为遵循开源合规原则，本仓库不附带第三方原版 APK 或其反编译源码，仅记录 `app-patch/src/com/jamworks/dynamicspot/` 下三个新增类的清单声明与切入点设计。

---

## 1. 新增组件与编译说明

将以下 3 个源码编译至 DEX（建议针对 Android API 28+ 目标编译，例如使用 `javac --release 8` + `d8 --min-api 28`）：
- `com.jamworks.dynamicspot.RootManager`
- `com.jamworks.dynamicspot.RootKeepAliveService`
- `com.jamworks.dynamicspot.RootBootReceiver`

> 注：`RootKeepAliveService` 中通知小图标可通过资源常量或名称查找匹配应用自身图标资源；保活通知使用独立渠道 ID `dynamicspot_root_keepalive`，便于通知监听侧精准过滤。

---

## 2. `AndroidManifest.xml` 改动点

1. **权限补充**：
   - 增加 `<uses-permission android:name="android.permission.FOREGROUND_SERVICE_SPECIAL_USE"/>`（适配 Android 14+ `targetSdk` 要求）。
2. **`<application>` 属性**：
   - 如制作 `/system/priv-app` 常驻版，添加 `android:persistent="true"`。
   - **Android 11 FBE 安全提示**：不要给 `<application>` 添加 `android:directBootAware="true"`，以免设备未解锁前提前触发 `MyApp.onCreate()` 访问未就绪的凭据加密存储（CE SharedPreferences）。
3. **注册新增组件**：
   - `<service android:name="com.jamworks.dynamicspot.RootKeepAliveService" android:enabled="true" android:exported="false" android:stopWithTask="false" android:foregroundServiceType="specialUse">` 及其 `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" .../>`。
   - `<receiver android:name="com.jamworks.dynamicspot.RootBootReceiver" android:enabled="true" android:exported="true" android:directBootAware="false">` 监听 `BOOT_COMPLETED`、`MY_PACKAGE_REPLACED` 与 `com.jamworks.dynamicspot.ACTION_ROOT_KEEPALIVE_TICK`（避免监听 `LOCKED_BOOT_COMPLETED`）。

---

## 3. 主要调用切入点（Hooks）

| 目标组件 / 方法 | 接入的调用 | 作用 |
| :--- | :--- | :--- |
| `MyApp.onCreate()` | `RootManager.onAppCreate(this)` | 进程冷启后自动触发首轮提权与保活心跳 |
| 引导页 / 主页 `onCreate()` | `RootManager.initRootAndGrantAllAsync(this, true)` | 首次进入时申请 `su` 并自动直授通知/无障碍/白名单/AppOps |
| 通知读取授权按钮 / 跳转辅助 | `RootManager.handleNotificationAccessClick(activity, reqCode)` | Root 存在时直接命令行授权，失败再回退原始跳转（`aOrig`） |
| 无障碍授权按钮 / 跳转辅助 | `RootManager.handleAccessibilityClick(activity, reqCode)` | Root 存在时直接写入 `enabled_accessibility_services` 并重绑，失败再回退（`bOrig`） |
| 忽略电池优化请求 | `RootManager.handleBatteryOptimizationClick(activity, reqCode)` | 优先通过 `deviceidle whitelist` 与 `appops` 放行，失败回退系统弹窗 |
| 主开关切换监听 | ON -> `handleSettingsHomeSwitchOn` / `applyProcessKeepAliveAsync`<br>OFF -> `RootKeepAliveService.stop(ctx)` | 打开时自动启用全部权限与守护；关闭时干净停止保活服务与闹钟 |
| 离线复活弹窗提示 | `RootManager.handleSettingsHomeReviveDialog(this)` | 优先尝试后台 Root 恢复，失败再回退原始弹窗（`R_orig`） |
| 通知服务 `x(StatusBarNotification, boolean)` | `RootManager.isKeepAliveNotification(sbn)` | 过滤保活通知，防止灵动岛反复弹出自身守护通知 |
| 无障碍 / 通知服务生命周期 | `onCreate` / `onServiceConnected` / `onListenerConnected` -> `applyProcessKeepAliveAsync`<br>`onDestroy` / `onUnbind` / `onListenerDisconnected` -> `onServiceDisconnectedOrDestroyed` | 连接时加固优先级与启动守护，断开时立即调度闹钟并自愈 |
