#!/usr/bin/env bash
# Downloads the server pack into ./moyuwakuang-server and starts it.
set -euo pipefail

main() { # in a function, so that a truncated "curl | bash" download runs nothing
  local version=@VERSION@ sha256=@SHA256@
  local name=moyuwakuang-server-pack.tar.gz dir=moyuwakuang-server tmp
  local url=${MOYU_PACK_URL:-https://github.com/Aether-254/moyuwakuang-server/releases/download/$version/$name}

  if [ -e "$dir" ]; then
    echo "目录 $dir 已存在，未做任何改动。启动已有服务器请运行：cd $dir && ./start.sh" >&2
    exit 1
  fi
  tmp=$(mktemp -d "$PWD/.moyu-install.XXXXXX")
  trap "rm -rf '$tmp'" EXIT
  echo "正在下载开服包 $version（约 50 MB）"
  if command -v curl >/dev/null; then curl -fL --retry 3 -o "$tmp/$name" "$url"
  elif command -v wget >/dev/null; then wget -O "$tmp/$name" "$url"
  else echo "需要 curl 或 wget，请先安装其中一个。" >&2; exit 1; fi
  echo "$sha256  $tmp/$name" | sha256sum -c --quiet - || { echo "开服包校验失败，请重试。" >&2; exit 1; }
  mkdir "$tmp/pack"
  tar -xzf "$tmp/$name" -C "$tmp/pack"
  mv "$tmp/pack" "$dir"
  rm -rf "$tmp"
  trap - EXIT
  cd "$dir"
  # With "curl | bash" stdin is this script, so the questions must be read from the terminal.
  if [ ! -t 0 ] && (: </dev/tty) 2>/dev/null; then exec ./start.sh "$@" </dev/tty; fi
  exec ./start.sh "$@"
}
main "$@"
