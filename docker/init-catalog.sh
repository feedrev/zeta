#!/usr/bin/env bash
set -euo pipefail

case "${1:-}" in
  dev|demo) ;;
  *) echo "Использование: bash docker/init-catalog.sh dev|demo" >&2; exit 1 ;;
esac

repo_root="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd -P)"
local_dir="$repo_root/.local"
catalog="$local_dir/catalog-$1"
responses="$catalog/__files"

for directory in "$local_dir" "$catalog" "$responses"; do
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

mkdir -p -- "$responses"
