#!/usr/bin/env bash
# Linux launcher: finds or downloads JDK 25, then hands over to setup/Launcher.java.
# Usage: ./start.sh          the first run asks a few questions, later runs just start the server
#        ./start.sh setup    ask the questions again
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")"
die() { echo "错误：$*" >&2; exit 1; }

[ "$(uname -s)" = Linux ] || die "start.sh 只支持 Linux。"
[ "$(id -u)" != 0 ] || echo "警告：正在以 root 运行，建议改用普通用户。" >&2

jdk25() { # a JRE is not enough, the launcher is compiled from source
  [ -x "$1" ] && "$1" --list-modules 2>/dev/null | grep '^jdk.compiler@25' >/dev/null
}
java=
for j in "${MOYU_JAVA:-}" "$PWD/runtime/jdk/bin/java" "${JAVA_HOME:-/nonexistent}/bin/java" "$(command -v java || true)"; do
  if [ -n "$j" ] && jdk25 "$j"; then java=$j; break; fi
done

if [ -z "$java" ]; then
  case "$(uname -m)" in
    x86_64|amd64) key=java-linux-x64 ;;
    aarch64|arm64) key=java-linux-arm64 ;;
    *) die "没有适合 $(uname -m) 的 Java 下载，请自行安装 JDK 25，并设置 MOYU_JAVA=/路径/bin/java。" ;;
  esac
  if ls /lib/ld-musl-* >/dev/null 2>&1; then die "Alpine 等 musl 系统请自行安装 JDK 25，并设置 MOYU_JAVA。"; fi
  IFS=$'\t' read -r _ file _ hash url < <(grep "^$key"$'\t' setup/files.tsv)
  echo "没有找到 JDK 25，正在下载到 runtime/（约 135 MB）"
  mkdir -p runtime
  if command -v curl >/dev/null; then curl -fL --retry 3 -o "$file.part" "$url"
  elif command -v wget >/dev/null; then wget -O "$file.part" "$url"
  else die "需要 curl 或 wget，请先安装其中一个。"; fi
  echo "$hash  $file.part" | sha256sum -c --quiet - || { rm -f "$file.part"; die "Java 下载文件校验失败，请重试。"; }
  rm -rf runtime/jdk.tmp runtime/jdk
  mkdir runtime/jdk.tmp
  tar -xzf "$file.part" -C runtime/jdk.tmp --strip-components=1
  mv runtime/jdk.tmp runtime/jdk
  rm -f "$file.part"
  java=$PWD/runtime/jdk/bin/java
  jdk25 "$java" || die "下载的 Java 无法运行。"
fi
exec "$java" -Xmx128m -Dstdout.encoding=UTF-8 -Dstderr.encoding=UTF-8 setup/Launcher.java "$@"
