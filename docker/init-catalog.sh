#!/usr/bin/env bash
set -euo pipefail

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
local_dir="$repo_root/.local"
base="$local_dir"
case "${1:-}" in
  dev|demo) catalog="$base/catalog-$1" ;;
  local-dev|local-demo)
    base="$local_dir/${1#local-}"
    catalog="$base/catalog" ;;
  *) echo "Использование: bash docker/init-catalog.sh dev|demo|local-dev|local-demo" >&2; exit 1 ;;
esac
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
