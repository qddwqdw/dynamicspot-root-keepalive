#!/system/bin/sh

PATH="/system/bin:/system/xbin:/vendor/bin:$PATH"

PKG="com.jamworks.dynamicspot"
ACC_FULL="com.jamworks.dynamicspot/com.jamworks.dynamicspot.OverlayServiceSpot"
ACC_SHORT="com.jamworks.dynamicspot/.OverlayServiceSpot"
NOTIF_FULL="com.jamworks.dynamicspot/com.jamworks.dynamicspot.NotificationObserverSpot"
NOTIF_SHORT="com.jamworks.dynamicspot/.NotificationObserverSpot"
KA_SERVICE="com.jamworks.dynamicspot/com.jamworks.dynamicspot.RootKeepAliveService"

PID_FILE="/dev/.dynamicspot_watchdog.pid"
LOG_FILE="/data/adb/dynamicspot_watchdog.log"
TMP_SRV="/dev/.dynamicspot_srv.tmp"

log_msg() {
  if [ -f "$LOG_FILE" ]; then
    sz=$(wc -c < "$LOG_FILE" 2>/dev/null)
    case "$sz" in
      ''|*[!0-9]*) ;;
      *)
        if [ "$sz" -ge 65536 ]; then
          : > "$LOG_FILE"
        fi
        ;;
    esac
  fi
  ts=$(date '+%Y-%m-%d %H:%M:%S' 2>/dev/null)
  echo "[$ts] $1" >> "$LOG_FILE" 2>/dev/null || true
}

is_pkg_enabled() {
  pm list packages -e "$PKG" 2>/dev/null | tr -d '\r' | grep -Eq "^package:${PKG}$"
}

is_always_on() {
  for pref_file in \
    "/data/user/0/$PKG/shared_prefs/${PKG}_preferences.xml" \
    "/data/data/$PKG/shared_prefs/${PKG}_preferences.xml"; do
    if [ -f "$pref_file" ]; then
      if grep -q 'name="prefAlwaysOn" value="false"' "$pref_file" 2>/dev/null; then
        return 1
      fi
      return 0
    fi
  done
  return 0
}

get_pkg_pid() {
  pids=$(pidof "$PKG" 2>/dev/null)
  if [ -n "$pids" ]; then
    for first_p in $pids; do
      case "$first_p" in
        ''|*[!0-9]*) ;;
        *)
          echo "$first_p"
          return 0
          ;;
      esac
    done
  fi
  found_pid=""
  while read -r col_pid col_name _rest; do
    case "$col_pid" in
      ''|*[!0-9]*) continue ;;
    esac
    if [ "$col_name" = "$PKG" ]; then
      found_pid="$col_pid"
      break
    fi
  done <<EOF
$(ps -A -o PID,NAME 2>/dev/null)
EOF
  [ -n "$found_pid" ] && echo "$found_pid" && return 0
  return 1
}

ensure_notification_setting() {
  cmd notification allow_listener "$NOTIF_FULL" >/dev/null 2>&1 || true
  cur_nl=$(settings get secure enabled_notification_listeners 2>/dev/null | tr -d '\r\n')
  case ":$cur_nl:" in
    *":$NOTIF_FULL:"*|*":$NOTIF_SHORT:"*)
      ;;
    *)
      if [ -z "$cur_nl" ] || [ "$cur_nl" = "null" ]; then
        settings put secure enabled_notification_listeners "$NOTIF_FULL" >/dev/null 2>&1 || true
      else
        settings put secure enabled_notification_listeners "$cur_nl:$NOTIF_FULL" >/dev/null 2>&1 || true
      fi
      ;;
  esac
}

grant_base_permissions() {
  dumpsys deviceidle whitelist +"$PKG" >/dev/null 2>&1 || true
  cmd deviceidle whitelist +"$PKG" >/dev/null 2>&1 || true
  am set-standby-bucket "$PKG" active >/dev/null 2>&1 || true
  cmd activity set-inactive "$PKG" false >/dev/null 2>&1 || true

  for op in \
    RUN_IN_BACKGROUND \
    RUN_ANY_IN_BACKGROUND \
    WAKE_LOCK \
    START_FOREGROUND \
    SYSTEM_ALERT_WINDOW \
    WRITE_SETTINGS \
    GET_USAGE_STATS \
    MANAGE_EXTERNAL_STORAGE; do
    appops set "$PKG" "$op" allow >/dev/null 2>&1 || true
  done
  appops set "$PKG" AUTO_REVOKE_PERMISSIONS_IF_UNUSED ignore >/dev/null 2>&1 || true

  for perm in \
    android.permission.WRITE_SECURE_SETTINGS \
    android.permission.RECORD_AUDIO \
    android.permission.READ_CONTACTS \
    android.permission.CAMERA \
    android.permission.READ_EXTERNAL_STORAGE \
    android.permission.WRITE_EXTERNAL_STORAGE \
    android.permission.POST_NOTIFICATIONS \
    android.permission.BLUETOOTH_CONNECT; do
    pm grant "$PKG" "$perm" >/dev/null 2>&1 || true
  done

  ensure_notification_setting
}

check_services() {
  ACC_UP=0
  NOTIF_UP=0
  KA_UP=0
  dumpsys activity services "$PKG" > "$TMP_SRV" 2>/dev/null || return 1
  cur_svc=""
  while IFS= read -r line; do
    case "$line" in
      *"* ServiceRecord{"*)
        case "$line" in
          *OverlayServiceSpot*) cur_svc="acc" ;;
          *NotificationObserverSpot*) cur_svc="notif" ;;
          *RootKeepAliveService*) cur_svc="ka" ;;
          *) cur_svc="" ;;
        esac
        ;;
      *"Restarting services:"*|*"Connection bindings"*|*"Recent activities"*|"")
        cur_svc=""
        ;;
      *"app=ProcessRecord{"*)
        case "$cur_svc" in
          acc) ACC_UP=1 ;;
          notif) NOTIF_UP=1 ;;
          ka) KA_UP=1 ;;
        esac
        ;;
    esac
  done < "$TMP_SRV"
  rm -f "$TMP_SRV" 2>/dev/null || true
  return 0
}

is_acc_enabled_in_settings() {
  acc_en=$(settings get secure accessibility_enabled 2>/dev/null | tr -d '\r\n')
  [ "$acc_en" = "1" ] || return 1
  cur_acc=$(settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\r\n')
  case ":$cur_acc:" in
    *":$ACC_FULL:"*|*":$ACC_SHORT:"*) return 0 ;;
    *) return 1 ;;
  esac
}

rebind_accessibility() {
  cur_acc=$(settings get secure enabled_accessibility_services 2>/dev/null | tr -d '\r\n')
  without=""
  old_ifs="$IFS"
  IFS=":"
  for item in $cur_acc; do
    case "$item" in
      ""|"null"|"$ACC_FULL"|"$ACC_SHORT")
        ;;
      *)
        if [ -z "$without" ]; then
          without="$item"
        else
          without="$without:$item"
        fi
        ;;
    esac
  done
  IFS="$old_ifs"

  if [ -n "$without" ]; then
    settings put secure enabled_accessibility_services "$without" >/dev/null 2>&1 || true
  else
    settings put secure enabled_accessibility_services "" >/dev/null 2>&1 || true
  fi
  sleep 1
  if [ -n "$without" ]; then
    settings put secure enabled_accessibility_services "$without:$ACC_FULL" >/dev/null 2>&1 || true
  else
    settings put secure enabled_accessibility_services "$ACC_FULL" >/dev/null 2>&1 || true
  fi
  settings put secure accessibility_enabled 1 >/dev/null 2>&1 || true
}

rebind_notification() {
  cmd notification disallow_listener "$NOTIF_FULL" >/dev/null 2>&1 || true
  sleep 1
  ensure_notification_setting
}

ensure_keepalive_service() {
  if [ "$KA_UP" -eq 0 ]; then
    am start-foreground-service -n "$KA_SERVICE" >/dev/null 2>&1 || \
      am startservice -n "$KA_SERVICE" >/dev/null 2>&1 || true
  fi
}

# Support sourcing for unit tests without running the daemon loop
if [ "${SERVICE_SOURCE_ONLY:-0}" = "1" ] || [ "$1" = "--source-only" ]; then
  return 0 2>/dev/null || exit 0
fi

# Single-instance guard
if [ -f "$PID_FILE" ]; then
  OLD_PID=$(cat "$PID_FILE" 2>/dev/null)
  case "$OLD_PID" in
    ''|*[!0-9]*) ;;
    *)
      if [ "$OLD_PID" != "$$" ] && [ -d "/proc/$OLD_PID" ]; then
        exit 0
      fi
      ;;
  esac
fi
echo "$$" > "$PID_FILE" 2>/dev/null || true

# Wait for full Android boot & user 0 unlock (FBE safety)
while [ "$(getprop sys.boot_completed 2>/dev/null)" != "1" ]; do
  sleep 2
done

while true; do
  if [ -d /sdcard/Android ] || [ -d "/data/user/0/$PKG" ]; then
    if settings get secure android_id >/dev/null 2>&1; then
      break
    fi
  fi
  sleep 2
done

sleep 3

PKG_PATH=$(pm path "$PKG" 2>/dev/null | tr -d '\r')
log_msg "守护进程启动 (pid=$$), APK路径: $PKG_PATH"

# Initial permission & service setup after boot unlock
if is_pkg_enabled && is_always_on; then
  grant_base_permissions
  check_services
  if [ "$ACC_UP" -eq 0 ] || ! is_acc_enabled_in_settings; then
    rebind_accessibility
  fi
  if [ "$NOTIF_UP" -eq 0 ]; then
    rebind_notification
  fi
  ensure_keepalive_service
  cur_p=$(get_pkg_pid)
  [ -n "$cur_p" ] && echo -900 > "/proc/$cur_p/oom_score_adj" 2>/dev/null || true
  LAST_PID="$cur_p"
else
  LAST_PID=""
fi

TICK=0
PERM_COUNTER=0
COOLDOWN=2

while true; do
  sleep 5

  if ! is_pkg_enabled; then
    sleep 10
    continue
  fi

  if ! is_always_on; then
    sleep 10
    continue
  fi

  CUR_PID=$(get_pkg_pid)
  if [ -n "$CUR_PID" ]; then
    echo -900 > "/proc/$CUR_PID/oom_score_adj" 2>/dev/null || true
  fi

  NEED_CHECK=0
  if [ -z "$CUR_PID" ] || [ "$CUR_PID" != "$LAST_PID" ]; then
    NEED_CHECK=1
  fi
  LAST_PID="$CUR_PID"

  TICK=$((TICK + 1))
  if [ "$TICK" -ge 3 ]; then
    NEED_CHECK=1
    TICK=0
  fi

  PERM_COUNTER=$((PERM_COUNTER + 1))
  if [ "$PERM_COUNTER" -ge 120 ]; then
    grant_base_permissions
    PERM_COUNTER=0
  fi

  if [ "$COOLDOWN" -gt 0 ]; then
    COOLDOWN=$((COOLDOWN - 1))
    if [ "$COOLDOWN" -gt 0 ]; then
      continue
    fi
  fi

  if [ "$NEED_CHECK" -eq 1 ]; then
    check_services
    if [ "$ACC_UP" -eq 0 ] || ! is_acc_enabled_in_settings; then
      log_msg "检测到无障碍/进程异常 (pid=$CUR_PID, acc=$ACC_UP, notif=$NOTIF_UP, ka=$KA_UP)，自动授权并重绑"
      grant_base_permissions
      rebind_accessibility
      ensure_keepalive_service
      COOLDOWN=2
    elif [ "$NOTIF_UP" -eq 0 ]; then
      log_msg "检测到通知监听服务断开，正在自动重绑"
      rebind_notification
      COOLDOWN=2
    elif [ "$KA_UP" -eq 0 ]; then
      ensure_keepalive_service
    fi
  fi
done
