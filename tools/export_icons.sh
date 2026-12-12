#!/bin/bash
# 导出全部提示图标到 docs/icons：PNG 由 App 按实际画法生成，SVG 取自 Glass.kt 的路径，再拼一张总览。
# 用法：tools/export_icons.sh <设备序列号>（App 已安装；会重启一次 App）
set -e
D=$1; P=com.example.secretgarden; F=/sdcard/Android/data/$P/files; O="$(cd "$(dirname "$0")/.." && pwd)/docs/icons"
adb -s $D shell "am force-stop $P; rm -rf $F/icons_out; echo 1 > $F/icons; chmod 666 $F/icons; input keyevent KEYCODE_WAKEUP; am start -n $P/.platform.LaunchActivity" > /dev/null
for i in $(seq 1 40); do adb -s $D shell "ls $F/icons_out/done" 2>/dev/null | grep -q done && break; sleep 1; done
rm -rf "$O"; mkdir -p "$O"; T=$(mktemp -d); adb -s $D pull $F/icons_out "$T/" > /dev/null; adb -s $D shell "rm -rf $F/icons $F/icons_out"
/usr/bin/python3 "$(dirname "$0")/icon_sheet.py" "$T/icons_out" "$O"; rm -rf "$T"
