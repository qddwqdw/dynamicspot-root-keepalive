#!/system/bin/sh

[ -z "$API" ] && API=$(getprop ro.build.version.sdk)
[ -n "$API" ] && [ "$API" -ge 28 ] || abort "! 仅支持 Android 9 (API 28) 及以上系统"

ui_print "****************************************"
ui_print "  dynamicSpot Root 系统常驻守护模块"
ui_print "  版本: v2.01 (versionCode 200143)"
ui_print "****************************************"
ui_print "- 正在挂载系统特权常驻应用 (/system/priv-app)..."
ui_print "- 正在写入 privapp-permissions 与 sysconfig 白名单..."
ui_print "- 正在部署进程外独立 Root 守护脚本 (service.sh)..."

EXISTING_PATH=$(pm path com.jamworks.dynamicspot 2>/dev/null | head -n 1)
if [ -n "$EXISTING_PATH" ]; then
  case "$EXISTING_PATH" in
    *:/data/app/*|/data/app/*)
      ui_print "- 检测到已安装用户版 dynamicSpot:"
      ui_print "  $EXISTING_PATH"
      ui_print "  * 若为您之前安装的同签名直装版 (200142)，重启后将自动升级并保留设置。"
      ui_print "  * 若为其他签名/原版安装包，请先卸载用户版再重启，否则旧签名版本会覆盖模块！"
      ;;
    *)
      ui_print "- 检测到现有安装: $EXISTING_PATH"
      ;;
  esac
fi

ui_print "- 正在清理包管理器缓存以便系统识别 persistent 常驻..."
rm -rf /data/system/package_cache/* 2>/dev/null || true

ui_print "- 正在设置模块文件权限..."
set_perm_recursive "$MODPATH" 0 0 0755 0644
set_perm "$MODPATH/service.sh" 0 0 0755
set_perm "$MODPATH/uninstall.sh" 0 0 0755

ui_print "- 模块安装完成，请重启设备生效。"
ui_print "- 提示：请勿将 dynamicSpot 加入 Magisk Zygisk 排除列表。"
