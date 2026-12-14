# Backend Zeta

Backend Zeta расширяет возможности WireMock: позволяет управлять сценариями и файлами заглушек, а также просматривать журнал запросов через HTTP API.
Frontend использует этот API. Сами запросы к заглушкам по-прежнему обрабатывает WireMock.

Backend написан на Java 11 и подключается к WireMock 3.13.2 через штатный механизм расширений. 
Он запускается вместе с WireMock, поэтому отдельный сервер для Zeta не нужен.
При запуске через Docker расширение подключается автоматически.

## Штатная сборка и запуск

Из корня репозитория выполните `make dev-up` или `make demo-up`. Адреса, команды остановки и примеры запросов приведены в [инструкции запуска](../README.md#локальный-запуск).

`make build` собирает React через Vite, затем Maven собирает модули catalog и extension с целевой версией Java 11. Итоговый `backend/extension/target/zeta-wiremock-extension.jar` содержит Catalog, фабрику `ZetaCatalogExtensionFactory` для ServiceLoader и ресурсы `zeta/ui/`. В dev UI обслуживает Vite, поэтому образ dev не включает собранный UI. При штатной сборке действует `-Dmaven.test.skip=true`. Старые тесты требуют адаптации.

## Данные

Проекты хранятся непосредственно под `ZETA_CATALOG_ROOT`. Для заглушки `cart` в сценарии `retail/checkout` проекта `shop` пара файлов выглядит так

```text
shop/scenarios/retail/checkout/mappings/cart.json
__files/shop/retail/checkout/__files/cart.body
```

В mapping указывается локальное имя `cart.body`. Каталог `shop/library/` обязателен для проекта. Корень Catalog монтируется с правом записи, тот же глобальный `__files/` доступен WireMock только для чтения. Native mappings находятся на tmpfs. Используйте отдельный корень на Linux-файловой системе и одного владельца записи. Внешние изменения выполняйте при остановленном окружении.

## Ограничения

Zeta рассчитана на отдельный экземпляр WireMock. При активации сценария она заменяет все загруженные заглушки и сохраняет журнал запросов. Поэтому не стоит использовать этот экземпляр WireMock для заглушек, которыми Zeta не управляет.

Максимальный размер одного файла по умолчанию — 2 МиБ.

## Журнал и маскирование данных

При просмотре журнала Zeta автоматически скрывает часть чувствительных данных: токены, пароли, заголовки авторизации и другие подобные значения. Вместо них отображается `[REDACTED]`.   
Маскирование не влияет на обработку запросов WireMock — оно применяется только при отображении данных в журнале.   
При этом Zeta не гарантирует полного скрытия конфиденциальной информации. Например, содержимое mappings и ответы заглушек не проходят такое же маскирование. Поэтому не стоит хранить в них реальные пароли, токены и другие секреты.

## Защита HTTP API

Zeta ограничивает доступ к своему HTTP API со стороны браузера. Для этого используется переменная `ZETA_ALLOWED_ORIGINS`, в которой указываются разрешённые адреса, например:

```yaml
ZETA_ALLOWED_ORIGINS: "https://dev.example.test"
```

Для изменения данных через обычные HTTP-клиенты, включая Zeta Assistant, используется заголовок `X-Zeta-Request: 1`. При чтении данных он не требуется.

Эти проверки защищают от нежелательных запросов, но не заменяют полноценную авторизацию. Поэтому доступ к WireMock и его встроенному Admin API необходимо дополнительно ограничивать на уровне сервера или сети.

## Подключение к существующему dev-хосту

Zeta можно добавить на сервер, где уже работают приложение, Docker Compose и Nginx.

В примере используются:   
/srv/dev/docker — каталог с Docker Compose проекта;    
https://dev.example.test — адрес dev-хоста;   
nginx-<номер_хоста> — пример имени существующего сервиса Nginx. Замените его фактическим именем своего сервиса.

Замените эти значения своими. Nginx, приложение и WireMock должны иметь доступ друг к другу через общую Docker-сеть.

### Шаг 1. Подготовить файлы

Соберите Zeta командой make build и скопируйте полученный JAR на dev-хост.   
Подготовьте следующую структуру каталогов:

```text
/srv/dev/docker/
├── docker-compose.yml
└── zeta/
    ├── compose.yml
    ├── zeta-wiremock-extension.jar
    └── catalog/
        └── __files/
```

Создайте каталоги Catalog до запуска:

```bash
mkdir -p /srv/dev/docker/zeta/catalog/__files
```

### Шаг 2. Создать Docker Compose для Zeta

Создайте файл zeta/compose.yml со следующим содержимым:
```yaml
services:
  wiremock:
    image: wiremock/wiremock:3.13.2
    environment:
      ZETA_CATALOG_ROOT: /opt/zeta/catalog
      ZETA_ALLOWED_ORIGINS: "https://dev.example.test"
    volumes:
      - ./zeta-wiremock-extension.jar:/var/wiremock/extensions/zeta-wiremock-extension.jar:ro
      - ./catalog:/opt/zeta/catalog
      - ./catalog/__files:/home/wiremock/__files:ro
    tmpfs:
      - /home/wiremock/mappings
    command:
      - --max-request-journal-entries=300
      - --max-template-cache-entries=0
    restart: always
```

Укажите адрес вашего dev-хоста в ZETA_ALLOWED_ORIGINS

Перед запуском проверьте через `docker compose config`, что пути JAR и обоих каталогов разрешились относительно `/srv/dev/docker/zeta/`.

### Шаг 3. Подключить Zeta к основному Docker Compose

Во всех следующих примерах замените `<номер_хоста>` на обозначение своего dev-хоста до выполнения команд.

Добавьте в существующий docker-compose.yml новый сервис:

```yaml
services:
  zeta-wiremock-<номер_хоста>:
    extends:
      file: ./zeta/compose.yml
      service: wiremock
```
Замените <номер_хоста> номером или другим уникальным обозначением своего dev-хоста. Используйте полученное имя сервиса также в настройках Nginx, командах запуска и адресе WireMock для приложения.

Остальные сервисы и настройки оставьте без изменений.

### Шаг 4. Настроить Nginx

В существующий HTTPS-блок server добавьте:

```nginx
location ^~ /__zeta/ {
    proxy_pass http://zeta-wiremock-<номер_хоста>:8080/__admin/zeta/;
    proxy_set_header Host $host;
}
```

Теперь веб-интерфейс Zeta и её API будут доступны через адрес вашего dev-хоста с префиксом /__zeta/.

### Шаг 5. Запустить Zeta

Перейдите в каталог основного Docker Compose и выполните:

```bash
cd /srv/dev/docker
docker compose config
docker compose up -d --no-deps zeta-wiremock-<номер_хоста>
docker compose exec nginx-<номер_хоста> nginx -s reload
```

Последняя команда перезагружает конфигурацию Nginx. Если ваш сервис Nginx называется иначе, замените `nginx-<номер_хоста>` его именем.   
После запуска откройте: https://dev.example.test/__zeta/

### Шаг 6. Направить запросы приложения в WireMock

Чтобы приложение использовало заглушки Zeta вместо реальных внешних сервисов, настройте для соответствующих запросов адрес WireMock:

```text
http://zeta-wiremock-<номер_хоста>:8080
```

### Следующий шаг — Zeta Assistant (необязательно)

После установки Zeta уже готова к работе через веб-интерфейс.

Если хотите поручать поиск и изменение заглушек AI-агенту, можно дополнительно установить Zeta Assistant — отдельный MCP-плагин для ZCode. Инструкция по его установке находится в репозитории плагина.

Разработка интерфейса: [frontend README](../frontend/README.md).
