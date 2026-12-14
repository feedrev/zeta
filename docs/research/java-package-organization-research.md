# Организация Java-пакетов Zeta после перехода на Catalog

**Рекомендация — минимальная реорганизация.** Оставить пакеты модуля Catalog и ядра Runtime. В Extension объединить обработчики HTTP и маршруты в `local.zeta.api`, отдельно держать фильтр запросов и правила источников в `local.zeta.api.guard`. Различать маршруты Catalog, Runtime и журнала по именам и зависимостям. При таком варианте меняют пакет 18 типов Extension, ни одному типу или методу не нужна более широкая видимость. Основной выигрыш — возможность скрыть вспомогательные классы HTTP и сделать явной границу между фильтрацией и маршрутизацией.

Исследование дополняет [технический аудит](post-catalog-technical-audit.md). Изучены `AGENTS.md`, [архитектура](../architecture.md) (§§ 2–5, 7–8, 11), production-исходники обоих Maven-модулей и связи регистрации ServiceLoader. Срез Git `9fc4891`. Метод — статическая проверка объявлений, импортов, обращений внутри пакета, конструкторов и мест вызова. Сборка и тесты не запускались. Оценки трудоёмкости относительные, учитывают механические перемещения и необходимость менять контракты.

## 1. Целевая карта

Префикс всех пакетов — `local.zeta.`. Для однозначности перечислены **нынешние** имена всех типов верхнего уровня, включая перечисления и исключения. Предложения по переименованию приведены отдельно. Вложенные типы остаются с владельцами, в том числе Catalog.CatalogOperation, CatalogFiles.DirectoryInitializer, CatalogMutationException.Outcome, ScenarioBundle.Stub, ScenarioTreeEntry.Kind, StubFileChanges.Move и WorkspaceFileWriter.ReplacementOutcome.

### backend/catalog — 30 типов

| Пакет | Назначение | Типы |
|---|---|---|
| catalog | Вход в модуль, исход изменения | Catalog, CatalogMutationException |
| catalog | Логические адреса | ProjectAddress, ScenarioGroupAddress, ScenarioAddress, StubAddress |
| catalog | Дерево и комплект сценария | ScenarioTree, ScenarioTreeEntry, ScenarioBundleReader, ScenarioBundle |
| catalog | Заглушки и предварительная проверка записи | StubWorkspace, StubStructure, StubTreeInventory, MappingSavePreview |
| catalog | Раскладка, публикация и откат | CatalogPaths, CatalogFiles, StubFileChanges |
| catalog.mapping | Правила сохранённого JSON | CatalogMapping, CatalogMappingException |
| workspace | Работа с файлами и путями | SecureFileAccess, WorkspaceDeletion, WorkspacePaths, WorkspaceReader, WorkspaceFileWriter, WorkspaceText |
| workspace | Среда, бюджет чтения и ошибки | WorkspaceEnvironment, ScenarioMappingBudget, WorkspaceErrorCode, WorkspaceException, WorkspaceWriteException |

### backend/extension — 43 типа

| Пакет | Назначение | Типы |
|---|---|---|
| api | Чтение, документы, изменения структуры Catalog | CatalogReadRoutes, CatalogDocumentRoutes, CatalogStructureRoutes, CatalogFileRoutes, CatalogTrees |
| api | Управление Runtime | CatalogRuntimeRoutes |
| api | Журнал HTTP | CatalogJournalRoutes, CatalogJournalJson |
| api | Разбор входных данных и адресов | CatalogRequests, CatalogRequestBody, CatalogAddresses, InvalidRequestException |
| api | Ответы, ошибки, сериализация исхода | ApiResponses, CatalogResponses, CatalogError, CatalogResultJson |
| api.guard | Фильтрация до маршрутизации | ZetaRequestGuard, AllowedOrigins |
| runtime | Координация, активное состояние и отказы | ZetaService, CatalogStructure, ScenarioState, ScenarioErrorCode, ScenarioException, ScenarioFailurePhase |
| runtime | Атрибуция и чтение журнала | ZetaJournal, JournalAttributionSnapshot, JournalMatch, InvalidJournalInputException, JournalEntryNotFoundException |
| runtime.sanitization | Подготовка данных журнала к выдаче | JournalDataSanitizer, JournalBodySanitizer, JournalFormSanitizer, JournalSanitizationRules, JournalXmlSanitizer |
| wiremock | Создание, регистрация и события | ZetaCatalogExtensionFactory, ZetaExtension |
| wiremock.mapping | Native-подготовка и операции с правилами | WireMockMappingPreparer, WireMockMappingAdapter, PreparedMapping, PreparedScenario, MappingException |
| ui | Выдача статического UI | ZetaUiRoutes, ZetaUiHandler |

## 2. Catalog — где проходит граница инкапсуляции

Зависимость Maven остаётся `extension → catalog`. Внутри модуля `catalog → catalog.mapping → workspace`, также `catalog → workspace`. Обратного импорта из workspace в catalog нет. Пакет Java определяет доступ для соседей. Подпакет такого доступа у родителя не получает. Для Catalog это существенно даже у публичных типов с закрытым для внешних клиентов созданием.

| Область и возможный пакет | Что пересечёт границу | Практическая оценка |
|---|---|---|
| Адреса, `catalog.address` | `ProjectAddress.isValidKey` используется при перечислении и проверке заглушек. Правило резервирует `CatalogFiles.TEMPORARY_PREFIX`. У `ScenarioAddress.location()` есть клиент CatalogPaths, `ScenarioGroupAddress.childPath` вызывают Catalog и ScenarioTree. Возникнут зависимости в обе стороны, если вынести только четыре типа. | Высокая цена для навигационного выигрыша. Придётся открыть используемые снаружи методы, перенести владение префиксом или открыть внутренности CatalogFiles. Сменятся полные имена публичных параметров Java API. Оставить адреса рядом с Catalog. |
| Проекты, `catalog.project` | Создание, проверка, переименование и удаление находятся в `Catalog:83–199`. `CatalogPaths:21–50` использует нормализацию, константы и projectPath фасада. ScenarioTree обращается к requireProject. | Сейчас отдельного исполнителя проектов нет. Выделение пакета потребует сначала изменить распределение кода и открыть доступ к путям, проверкам и откату. Цена высокая. При развитии операций проекта достаточно соседнего класса в catalog, как предложено в аудите. |
| Сценарии и заглушки, `catalog.scenario` и `catalog.stub` | `ScenarioTree:56–67,235–269` использует StubWorkspace.readStoredMapping и StubTreeInventory.read. `StubWorkspace:39–52,96–116` требует ScenarioTree.resolveScenario. `ScenarioBundleReader:16–23,77–88` соединяет обе стороны. | Получится цикл scenario ↔ stub. Потребуются публичные внутренние классы, их конструкторы и методы. Отдельно придётся решать, кто создаёт ScenarioBundle, ScenarioTreeEntry и MappingSavePreview с package-private конструкторами. Цена и риск высокие, особенно если станет возможен обход синхронизированного Catalog. Оставить вместе. |
| Файлы Catalog, `catalog.storage` | CatalogPaths знает адреса, имена ветвей ScenarioTree и корни Catalog. CatalogFiles и StubFileChanges связаны с CatalogMutationException, публикацией, компенсацией и служебными именами. Объекты дерева вызывают их напрямую. | Вынос создаёт обратные ссылки к модели Catalog и открывает низкоуровневые операции частичного перемещения. Цена высокая. Оставить рядом с владельцем операции. Удаление недостижимых методов по У1 основного аудита независимо от этого решения. |
| Mappings, `catalog.mapping` | CatalogMapping и его исключение работают с сохранённым JSON. WireMockMappingPreparer в другом модуле использует эти правила перед native-разбором. MappingSavePreview создаёт сам Catalog, объект сообщает имена и ключ для подготовки. | Существующая граница полезна. Перенос preview откроет его конструктор и поменяет тип результата фасада ради совпадения имени. Сохранить размещение и доступ. |

### Почему оставить workspace

`workspace` — нижний уровень модуля. Он проверяет пути, открывает дескрипторы, читает и записывает с лимитами и сообщает о состоянии публикации. Он не выбирает проект и не координирует две ветви Catalog. Например, `WorkspaceFileWriter` сообщает исход замены отдельного файла, а `StubFileChanges` определяет порядок компенсации связанных перемещений.

Это уже используемая граница между модулями. `ZetaCatalogExtensionFactory` обращается к SecureFileAccess, `ZetaService` различает WorkspaceWriteException и WorkspaceErrorCode, HTTP преобразует WorkspaceException. Переезд в `catalog.storage` или `catalog.workspace` затронет эти импорты и клиентов публичных исключений, сохранив потребность в public. Объединение с catalog, напротив, откроет остальным классам прямой доступ к деталям чтения.

Оговорка — `ScenarioMappingBudget:3–37` знает две настройки сценария, включая forBodies. `WorkspaceReader` использует пакетные remainingBytes и checkSize, Catalog списывает объём через consume. Перемещение одного бюджета в catalog создаст зависимость workspace → catalog и потребует открыть проверку лимита. Оставить владельца рядом с чтением. При очередном изменении контракта точнее имя `ScenarioByteBudget`. Стоимость переименования средняя из-за публичных сигнатур. Не выделять универсальный механизм квот заранее.

## 3. Extension — HTTP

### Что сейчас скрывает деление на catalog и common

* В `api.catalog` попали GET состояния Runtime, активация, остановка и `/requests`. Только часть маршрутов непосредственно работает с Catalog. `CatalogReadRoutes:31–54` читает фасад и одновременно предоставляет пакетный get для CatalogRuntimeRoutes. `CatalogFileRoutes:15–18` служит адаптером AdminTask для изменений документов и структуры, собственных URL у него нет.
* В `api.common` класс CatalogRequestBody получает лимит документа из Catalog. CatalogAddresses переводит адреса в JSON и обратно. CatalogResultJson описывает состояние и результат операции. CatalogResponses учитывает стадии отказа Runtime и ошибки журнала. Это код конкретного API Zeta. Универсальный транспортный слой из этих классов не получается.
* `ApiResponses:9–18` предоставляет сборку JSON-ответа и отказ по origin. CatalogResponses вызывает его jsonResponseBuilder, а ApiResponses вызывает CatalogResponses.error. Раскладывание этой пары по разным пакетам создаст взаимную зависимость и потребует открыть пакетные методы.

### Предлагаемый перенос

**Объединить 8 типов api.catalog и 8 типов api.common в api.** Внешний вход из ZetaExtension — пять публичных классов регистрации, их конструкторы и register. CatalogFileRoutes, CatalogJournalJson, CatalogTrees, CatalogError и CatalogResultJson остаются package-private. После проверки внешних Java-клиентов можно сделать пакетными ещё пять типов — CatalogAddresses, CatalogRequestBody, CatalogRequests, CatalogResponses, InvalidRequestException. В production за пределами нового пакета эти пять не нужны. Сначала перенести, затем отдельно сужать доступ. Цена средняя из-за смены полных имён, статических импортов и возможных внешних потребителей. HTTP-пути, статусы и формат JSON сохраняются.

Компромисс объединения — регистраторам становятся видны внутренние конструкторы ошибок и методы разбора. Сохранить private у деталей каждого обработчика. Общие решения об исходах по-прежнему принадлежат CatalogResponses и CatalogError. Не дублировать их по маршрутам. По сравнению с исходной схемой сокращается доступ из остальных пакетов Extension.

**Переместить ZetaRequestGuard и AllowedOrigins вместе в api.guard.** Фильтр зарегистрирован фабрикой отдельно и выполняется до маршрутов (`ZetaRequestGuard:23–38`). Направление `wiremock → api.guard → api`. AllowedOrigins остаётся пакетным, у ZetaRequestGuard сохраняются публичные конструктор и методы WireMock. В api оставить доступным уже публичный ApiResponses.requestOriginDenied, а jsonResponseBuilder — пакетным. Обратная зависимость api от guard не нужна. Цена малая, но придётся обновить импорт фабрики и затронутые тестовые импорты, включая ZetaRequestGuardTest и ScenarioActivationApiTest. Фильтр не должен менять порядок регистрации и условия пропуска запросов.

### Цикл регистрации и зависимостей обработчиков

`wiremock/ZetaExtension:37–96,109–117` создаёт сервис и журнал, регистрирует маршруты и принимает события. Сейчас `wiremock → api.catalog → wiremock`. После переноса останется `wiremock → api → wiremock`. Это отдельная проблема, простое перемещение пакетов её не устраняет.

Для документов и Runtime почти все методы Extension делегируют уже созданному ZetaService. При последующей работе с этими маршрутами разумно передать существующий экземпляр напрямую, как сейчас передаются Catalog и CatalogStructure. Видимость методов сервиса достаточна, затраты невелики. Обратная зависимость журнала останется. Здесь `journalDetail` дополняет исторический адрес текущим sourceAvailable через чтение Catalog, список требует Admin, очистка идёт через сервис. Не переносить эту координацию в HTTP и не передавать туда Admin ради устранения последнего импорта. Полное устранение цикла отложить до изменения ответственности за чтение журнала. Новая обёртка исключительно для разрыва цикла не оправдана.

## 4. Runtime, исполнение и WireMock

| Граница | Обоснование и решение |
|---|---|
| CatalogStructure ↔ ZetaService | `CatalogStructure:21–44,114–138` определяет, какая операция затрагивает активный адрес, когда нужна проверка до остановки и когда нужна повторная активация. `ZetaService:94–105` создаёт этот объект и выполняет пакетный changeCatalogStructure под мониторами сервиса и Catalog. Разнос по application и runtime потребует открыть конструктор и точку выполнения произвольной мутации с предикатом. Это расширит возможность обойти правила выбора операции. Сохранить оба в runtime. |
| Координация ↔ исполнение | `ZetaService:49–91,182–259` владеет порядком подготовки, установки, публикации состояния, записи документа и обработки частичных отказов. ScenarioState хранит активный адрес, UUID и необходимость очистки. Отдельный пакет execution вынудит открыть состояние или проектировать новый протокол переходов. Высокая цена при единственном владельце. Сохранить пакетный ScenarioState и точку синхронизации, упростить результаты отдельно по У4 аудита. |
| Runtime → wiremock.mapping | WireMockMappingPreparer проверяет native-представление, PreparedScenario и PreparedMapping переносят подготовленные объекты, WireMockMappingAdapter выполняет операции WireMock. Подпакет зависит от Catalog и WireMock, обходится без ZetaService и маршрутов. Сохранить. Объединение с родительским wiremock смешает зависимость от адаптера с зависимостью от регистратора, который сам создаёт Runtime. |
| Runtime и журнал | `ZetaJournal:23–39` получает ScenarioState пакетным publishWithSources. При вынесении в runtime.journal пришлось бы открывать состояние и методы публикации либо менять вход на готовый снимок. Выгода отдельной навигации пока мала относительно риска нарушить связь ревизии и UUID. Оставить рядом с состоянием. |
| runtime → runtime.sanitization | JournalDataSanitizer — публичный вход, остальные четыре типа скрыты. Маскирование не управляет состоянием. Сохранить этот удачный пример одностороннего пакета. |
| wiremock → ui | Статическая выдача UI изолирована от JSON API. ZetaUiRoutes и ZetaUiHandler оставить вместе. Фабрику и ZetaExtension оставить в wiremock с прежними именами, чтобы не затронуть ServiceLoader и жизненный цикл. |

### Имена при следующей правке

| Сейчас | Предложение и цена |
|---|---|
| CatalogRuntimeRoutes, CatalogJournalRoutes, CatalogJournalJson | RuntimeRoutes, JournalRoutes, JournalJson. Префикс Catalog у этих HTTP-ресурсов вводит в заблуждение. Удобно совместить с переносом, добавочная цена малая. Для CatalogReadRoutes, CatalogDocumentRoutes и CatalogStructureRoutes префикс точен. |
| CatalogFileRoutes, CatalogTrees | FileOperationTasks и ScenarioTreeJson, если сохраняется текущий состав методов. Первый адаптирует операции к AdminTask, второй формирует дерево для ответа. Локальные изменения низкой стоимости. |
| CatalogRequests, CatalogRequestBody, CatalogResponses, ApiResponses | Возможны ApiRequests, RequestBody, OperationResponses и HttpResponses соответственно. Сначала уточнить разделение последних двух при работе с У4. Переименование всей группы за один раз затруднит проверку статических импортов. CatalogAddresses оставить. |
| ZetaService, CatalogStructure | Точнее RuntimeCoordinator и CatalogStructureOperations. Второй представляет действия с учётом Runtime, а не модель дерева. Оба класса публичные, цена средняя. Сохранить имена до изменения вызывающего кода. |
| StubFileChanges, StubTreeInventory, StubWorkspace | CatalogFileChanges отражает использование для проектов и групп, StubInventory — плоские пары, StubStorage — чтение и запись файлов заглушки. Пакетные типы, низкая стоимость. Для первых двух сохраняется рекомендация основного аудита. |

## 5. Сравнение вариантов и порядок работ

| Критерий | А. Минимальный, рекомендован | Б. Разделение по областям |
|---|---|---|
| Catalog | Три существующих пакета. Публичные адреса и закрытая реализация рядом. | catalog.address, catalog.project, catalog.scenario, catalog.stub, catalog.storage плюс существующие mapping и workspace. Выигрыш навигации по группам, но потребуются перенос правил имён и изменение взаимных вызовов дерева и заглушек. |
| HTTP | api и api.guard. Общие методы обработки запроса скрыты от остального приложения. | api.catalog, api.runtime, api.journal, api.http и api.guard. Легче найти маршруты области. Пакетный CatalogReadRoutes.get придётся открыть или переместить в общий HTTP-код. Адреса используются всеми тремя областями, для устранения обратных ссылок их JSON-представление также придётся оставить общим. |
| Исполнение | runtime сохраняет единственного владельца переходов и пакетную публикацию атрибуции. | application для координации, runtime для исполнения, runtime.journal для событий. Разделение станет полезным, если появится независимый потребитель исполнения. Сейчас понадобятся новые публичные точки изменения состояния или существенное изменение сигнатур. |
| Цена | Средняя, локализована в Extension. Нет расширения видимости. Остаточный цикл регистрации явно известен. | Высокая в обоих модулях. Меняются публичные имена Catalog и способ взаимодействия исполнителей. Перенос сам по себе не устраняет циклы. |

**Порядок будущих правок**

1. Перенести guard и правила источников вместе. Сверить регистрацию фабрики, обработку отказов и ссылки тестов.
2. Объединить оставшиеся HTTP-типы в api, обновить импорты и сохранить отдельную ссылку `::execute` в каждом месте регистрации WireMock. Сопоставить методы и URL с OpenAPI, проверить ответы при частичном успехе.
3. После проверки потребителей сузить видимость вспомогательных типов. Переименования и передачу сервиса в обработчики рассматривать отдельными изменениями.
4. Вернуться к пакетам Catalog при появлении реальной группы операций с собственными правилами и узким направлением зависимостей. Для будущих библиотеки ответов и поиска достаточно сохранить независимость Catalog от Extension и физические пути внутри модуля. Пустые пакеты и предварительные контракты не требуются.

Это план возможных последующих изменений. В рамках исследования создан только настоящий отчёт.
