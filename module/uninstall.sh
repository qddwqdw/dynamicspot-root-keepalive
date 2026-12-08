#!/system/bin/sh

PID_FILE="/dev/.dynamicspot_watchdog.pid"
LOG_FILE="/data/adb/dynamicspot_watchdog.log"

if [ -f "$PID_FILE" ]; then
  OLD_PID=$(cat "$PID_FILE" 2>/dev/null)
  case "$OLD_PID" in
    ''|*[!0-9]*) ;;
    *) kill "$OLD_PID" 2>/dev/null || true ;;
  esac
  rm -f "$PID_FILE" 2>/dev/null || true
fi

rm -f "$LOG_FILE" 2>/dev/null || true
rm -rf /data/system/package_cache/* 2>/dev/null || true
