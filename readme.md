# ExploreWithMe

Сервис поиска и публикации событий. Внешние контракты: [API событий](ewm-main-service-spec.json) и [API статистики](ewm-stats-service-spec.json). Все бизнес-запросы, в том числе `POST /hit` и `GET /stats`, проходят через Gateway на порту **8080**.

## Архитектура

```mermaid
flowchart LR
  Client -->|HTTP :8080| Gateway
  Gateway -->|lb://event-service| Event
  Gateway -->|lb://request-service| Request
  Gateway -->|lb://user-service| User
  Gateway -->|lb://stats-server| Stats
  Event -->|Feign: проверка автора| User
  Event -->|Feign: пакет счётчиков| Request
  Request -->|Feign: автор и правила события| Event
  Request -->|Feign: существование пользователя| User
  Event -->|StatsClient: hit / пакет просмотров| Stats
  Event --> EventDB[(events DB)]
  Request --> RequestDB[(requests DB)]
  User --> UserDB[(users DB)]
  Stats --> StatsDB[(stats DB)]
```

Все приложения регистрируются в Eureka; клиенты сначала находят Config Server через Eureka и загружают обязательную конфигурацию. `gateway-server` слушает 8080, Eureka — 8761. Остальные приложения получают свободные порты ОС (`server.port=0`). Config Server читает файлы из `infra/config-repo/{core,stats,gateway}`. В Compose прикладные сервисы и базы не публикуют порты на хост; Eureka доступна только на loopback.

| Модуль | Ответственность и собственные таблицы |
| --- | --- |
| `core/event-service` | События, категории, подборки: `events`, `categories`, `compilations`, `compilation_events` |
| `core/request-service` | Заявки и модерация участия: `participation_requests`, `event_request_locks` |
| `core/user-service` | Администрирование: `users` |
| `stats/stats-server` | Хранение обращений и агрегация просмотров |
| `core/service-contracts` | Только два неизменяемых HTTP DTO: `UserSummary`, `EventParticipation`; без Spring, JPA и бизнес-логики |
| `infra/*` | Eureka, Config Server, Spring Cloud Gateway |

Категории и подборки принадлежат событиям и сохраняют локальные JPA-связи. В `events` автор представлен `initiator_id` и снимком имени; в заявках — только `event_id` и `requester_id`. Доступа к чужим таблицам нет. Для простоты изоляции Compose поднимает отдельный PostgreSQL 16.1 для каждой базы. Работающей дополнительной функции рейтинга в исходном проекте не было: таблица `event_ratings` была неиспользуемой заготовкой, сервис рейтингов не создавался.

Промежуточный модульный монолит зафиксирован отдельным коммитом `e6150d4`. В нём временная общая модель позволила разорвать циклические Maven-зависимости без одновременного изменения поведения. В итоговой версии `main-service`, временный `domain-model` и прежний servlet `explore-gateway` удалены; сценарии тестов старого шлюза перенесены к действующим контроллерам.

## Маршруты и внутренние контракты

Gateway направляет `/admin/users/**` в user-service, `/users/{id}/requests/**` и `/users/{id}/events/{eventId}/requests` — в request-service, остальные пути событий/категорий/подборок — в event-service. Маршрут заявок расположен перед маршрутом событий. `/hit` допускает POST, `/stats` — GET. Префикс `/internal` через Gateway не маршрутизируется.

| Сервис | Внутренний endpoint | Назначение |
| --- | --- | --- |
| user | `GET /internal/users/{userId}` | Проверка существования, ID и имя |
| event | `GET /internal/events/{eventId}` | ID автора, состояние, лимит, модерация; только локальное чтение, без обратного запроса в request |
| request | `GET /internal/requests/counts?eventIds=1,2` | Пакет подтверждённых заявок, отсутствующий ключ означает 0 |
| request | `DELETE /internal/requests/by-events?eventIds=1,2` | Идемпотентная очистка заявок событий |
| request | `DELETE /internal/requests/by-user/{userId}` | Идемпотентная очистка заявок пользователя |
| event | `DELETE /internal/events/by-initiator/{userId}` | Сначала очистка заявок событий через request, затем локальное удаление событий |

Feign использует имена сервисов, а не фиксированные URL. `StatsClient` сохраняет discovery из первого этапа. Для одного списка событий выполняется один пакетный запрос счётчиков и один запрос статистики; запросов пользователя на каждый элемент нет. События всех подборок страницы объединяются перед обогащением. Unit-тесты проверяют количество вызовов и наборы ID.

## Транзакции и отказы

Каждый `@Transactional` охватывает только одну базу. Сервис заявок сериализует изменения одного события через собственную строку `event_request_locks`: `INSERT ... ON CONFLICT DO NOTHING`, затем `SELECT ... FOR UPDATE`. Проверка количества мест и запись заявки выполняются под этой блокировкой; она работает и при нескольких экземплярах request-service. Уникальный индекс `(event_id, requester_id)` остаётся последней защитой от дублей. Все ID и статусы при модерации проверяются до изменений.

Удаление пользователя выполняется последовательно: его заявки → события автора и их заявки → пользователь. Удалённое соседним сервисом не откатывается при последующей ошибке; повторный DELETE повторяет идемпотентную очистку. Нет распределённой транзакции, tombstone или outbox. При конкурентном удалении и создании возможна гонка между проверкой удалённого объекта и локальной записью. HTTP-снимок правил события также не защищает от параллельного изменения лимита в другой базе. Эти ограничения требуют отдельного протокола жизненного цикла при расширении системы.

| Недоступность | Поведение через Gateway |
| --- | --- |
| stats-server | Публичные события доступны; `views=0`, неуспешный hit не сохраняется и не повторяется |
| request-service | Обычное чтение событий/подборок доступно с `confirmedRequests=0`; `onlyAvailable=true` возвращает 503, если требуется получить счётчики |
| user-service | Публичное чтение использует сохранённое имя автора; создание/изменение личного события и операции заявок, требующие пользователя, возвращают 503 |
| Только event-service из прикладных сервисов | Чтение событий, категорий, подборок и управление категориями работает; создание события без проверки пользователя запрещено |
| Нет Config Server при старте | Прикладное приложение не запускается с неполной конфигурацией |

Для сценария «только event-service» Gateway, Eureka, Config Server и база событий остаются запущены. Прямые маршруты к выключенным приложениям возвращают 5xx; точный статус зависит от наличия устаревшего адреса в кэше discovery. Внутренние обязательные Feign-вызовы преобразуются в 503, а реальное отсутствие объекта — в 404.

Feign: connect timeout 1 с, read timeout 2 с, автоматических повторов записи нет. Счётчики заявок защищены Resilience4j Circuit Breaker: окно 10 вызовов, минимум 5, порог ошибок 50%, пауза 10 с, 2 пробных вызова. При обычном чтении fallback равен 0; при фильтрации доступности — 503. Статистика использует ограниченные тайм-ауты StatsClient (2/3 с). Нули при деградации не гарантируют действительное отсутствие просмотров или заявок; существующий внешний DTO не имеет признака устаревания.

`onlyAvailable` и сортировка `VIEWS` требуют загрузить кандидатов, затем применить удалённый фильтр/порядок и только потом пагинацию. Это сохраняет смысл API, но ограничивает масштабирование; при больших объёмах нужен локальный read model или отдельный индекс. Снимок имени автора не обновляется автоматически; API переименования пользователя сейчас отсутствует.

## Сборка и запуск

Нужны JDK 21, Maven, Docker и Docker Compose v2. Команды выполняются из корня репозитория.

```sh
mvn --no-transfer-progress -Pcheck clean verify
COMPOSE_PROJECT_NAME=ewm-stage2 docker compose up -d --build --wait --wait-timeout 240
```

`./run-services.sh` выполняет обычную Maven-проверку и запуск Compose. Для Checkstyle и SpotBugs используйте профиль `check`, как в CI. Базы хранятся в отдельных именованных томах. Локальные значения имени пользователя/пароля: `events`, `requests`, `users`, `stats`; до первого старта можно задать `EVENT_DB_PASSWORD`, `REQUEST_DB_PASSWORD`, `USER_DB_PASSWORD`, `STATS_DB_PASSWORD`. Пароли существующей базы меняются в PostgreSQL.

Новые доменные базы создаются пустыми. Автоматического переноса данных из монолитной `ewm` нет; старые тома не удаляются и не подключаются к новым сервисам. Не используйте `down -v`. Для миграции реальных данных нужен отдельный согласованный экспорт пользователей, событий с именами авторов и заявок. При необходимости существующий том статистики можно явно подключить через `STATS_DB_VOLUME`, предварительно остановив его прежний контейнер.

Для отладки JAR на хосте сначала запустите Eureka, затем Config Server, затем сервисы и Gateway. Укажите `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` отдельно для каждой JVM. Значения по умолчанию: events на `localhost:6542`, requests на `6543`, users на `6544`, stats на `5432`; Compose эти порты на хост не публикует. Если рабочая директория не корень проекта, Config Server нужен абсолютный `EWM_CONFIG_REPO_PATH`. При проблеме локального SOCKS-прокси pgJDBC можно запустить конкретную JVM с `-Djava.net.useSystemProxies=false -DsocksProxyHost=`; глобальные настройки macOS менять не требуется.

## Проверки

Проверки создают данные и останавливают сервисы; используйте отдельный Compose-проект и свободные порты 8080/8761:

```sh
export COMPOSE_PROJECT_NAME=ewm-stage2-verify
docker compose up -d --build --wait --wait-timeout 240
python3 scripts/smoke-test.py
python3 scripts/resilience-test.py
```

Smoke проверяет Eureka, все конфигурации, маршруты, реальные Feign-вызовы, создание/публикацию события, модерацию, подборку, недоступность internal API снаружи, ровно один hit после одного просмотра и две конкурентные заявки на последнее место. Resilience-тест последовательно останавливает stats, request, user; в `finally` запускает их обратно и проверяет восстановление обязательных операций и статистики. Тест не удаляет тома.

Исходные коллекции Практикума берутся из `yandex-praktikum/java-explore-with-me-plus`, SHA `6e8adcf54d78446138132c2c96f5aff242d653b9`, каталог `postman`:

```sh
python3 scripts/prepare-postman.py /path/to/practicum/postman /tmp/ewm-postman
newman run /tmp/ewm-postman/ewm-main-service.json --delay-request 50
newman run /tmp/ewm-postman/ewm-stat-service.json --delay-request 50
```

Подготовка меняет только URL статистики с 9090 на 8080, включая setup-скрипты и структурированные URL. Исходные assertions сохранены. Временный relay не нужен. GitHub Actions выполняет полный Maven reactor с `check`, запуск Compose, smoke, обе коллекции и отказы/восстановление.

Остановить окружение, сохранив данные:

```sh
COMPOSE_PROJECT_NAME=ewm-stage2-verify docker compose stop
# Или удалить только контейнеры и сеть, сохранив именованные тома:
COMPOSE_PROJECT_NAME=ewm-stage2-verify docker compose down
```
