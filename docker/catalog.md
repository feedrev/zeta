# Технический запуск Catalog

Для обычной работы используйте [штатный запуск](../README.md#локальный-запуск). Техническое окружение 4.8 работает отдельно. Конфигурация использует WireMock 3.13.2 и фабрику Catalog через ServiceLoader. Для dev и demo действуют отдельные проекты Compose, корни и loopback-порты.

| Вариант | Корень в репозитории | WireMock |
| --- | --- | --- |
| dev | `.local/catalog-dev` | `127.0.0.1:18083` |
| demo | `.local/catalog-demo` | `127.0.0.1:18084` |

Для dev используйте `variant=dev`, для demo укажите `variant=demo`. Команды выполняются из корня репозитория.

```bash
variant=dev
bash docker/init-catalog.sh "$variant"
docker compose --env-file "docker/catalog.$variant.env" -p "zeta-catalog-$variant" \
  -f docker/compose.yml -f docker/compose.catalog.yml config
```

Для запуска в этой же команде Compose замените `config` на `up -d --build`, для остановки используйте `down`. Доступен штатный native Admin WireMock. Предметный HTTP API доступен по `/__admin/zeta/api`. Этот образ использует стадию `runtime-dev` без встроенного Web UI.

Один процесс владеет RW-доступом к корню Catalog. WireMock читает тот же `__files` через RO bind по стандартному пути. При старте фабрика проверяет совпадение каталогов и доступ на чтение. Режимы доступа задаёт Compose. RO bind ограничивает запись через путь WireMock. Компоненты общей JVM работают с правами одного процесса.

Внешнее редактирование Catalog выполняйте при остановленном контейнере. Корень Catalog и глобальный `__files` должны оставаться по исходным адресам с теми же inode всё время работы. Дерево Catalog должно находиться на одной поддерживаемой файловой системе без вложенных mounts. Native Admin и файловая раздача предназначены для доверенного окружения разработки.
