#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
local_dir="$repo_root/.local"
case "${1:-}" in
  local-dev|local-demo) ;;
  *) echo "Использование: bash docker/init-catalog.sh local-dev|local-demo" >&2; exit 1 ;;
esac
base="$local_dir/${1#local-}"
catalog="$base/catalog"
responses="$catalog/__files"

for directory in "$local_dir" "$base" "$catalog" "$responses"; do
  if [[ -L "$directory" || ( -e "$directory" && ! -d "$directory" ) ]]; then
    echo "Требуется обычный каталог: $directory" >&2
    exit 1
  fi
done

if [[ -d "$catalog" && ! -d "$responses" ]]; then
  if [[ ! -r "$catalog" || ! -x "$catalog" ]]; then
    echo "Невозможно проверить содержимое каталога: $catalog" >&2
    exit 1
  fi
  shopt -s dotglob nullglob
  entries=("$catalog"/*)
  if (( ${#entries[@]} > 0 )); then
    echo "Каталог непустой, а глобальный __files отсутствует: $catalog" >&2
    exit 1
  fi
fi

if [[ "$1" == local-demo && ! -d "$catalog" ]]; then
  mkdir -p -- "$base"
  mkdir -- "$catalog"
  cp -R -- "$repo_root/docker/demo/." "$catalog/"
  mkdir -- "$catalog/shop/library"
else
  mkdir -p -- "$responses"
fi
