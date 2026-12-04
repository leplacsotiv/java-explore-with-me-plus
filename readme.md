# ExploreWithMe

Сервис поиска и публикации событий с рекомендательной системой. Действующий внешний контракт — [OpenAPI событий, пользователей и заявок](ewm-main-service-spec.json). HTTP-запросы проходят через Spring Cloud Gateway на порту **8080**. Третий этап заменяет прежнюю статистику обращений: `stats-server`, HTTP-клиент статистики, `/hit`, `/stats` и поле `views` удалены. Вместо них используются действия пользователей, рейтинг и персональные рекомендации.

Приложения написаны на Java 21. Основные технологии: Spring Boot, Spring Cloud, OpenFeign, Resilience4j, PostgreSQL, Kafka, Avro, gRPC и Protobuf.

## Архитектура

```mermaid
flowchart LR
  Client[HTTP клиент] -->|:8080| Gateway
  Gateway -->|lb://event-service| Event[event-service]
  Gateway -->|lb://request-service| Request[request-service]
  Gateway -->|lb://user-service| User[user-service]
  Event -->|Feign: пользователь| User
  Event -->|Feign: счётчики и участие| Request
  Request -->|Feign: правила события| Event
  Request -->|Feign: пользователь| User
  Event -->|gRPC: VIEW, LIKE| Collector
  Request -->|gRPC: REGISTER после commit| Collector
  Collector -->|Avro| Actions[Kafka: stats.user-actions.v1]
  Actions -->|group: ewm-aggregator-v1| Aggregator
  Actions -->|group: analyzer-actions| Analyzer
  Aggregator -->|Avro| Similarity[Kafka: stats.events-similarity.v1]
  Similarity -->|group: analyzer-similarity| Analyzer
  Event -->|gRPC: рейтинги и рекомендации| Analyzer
  Event --> EventDB[(events DB)]
  Request --> RequestDB[(requests DB)]
  User --> UserDB[(users DB)]
  Analyzer --> AnalyzerDB[(analyzer DB)]
```

Приложения регистрируются в Eureka; конфигурацию получают из Config Server, предварительно обнаруженного через Eureka. Конфигурационные файлы находятся в `infra/config-repo/{core,stats,gateway}`. Gateway слушает 8080, Eureka — 8761, остальные HTTP-приложения используют `server.port=0`.

Collector и Analyzer отдельно запускают gRPC-серверы с `grpc.server.port=0`. Интеграция gRPC starter с Eureka публикует фактический gRPC-порт в metadata **`gRPC_port`**. Клиенты используют `discovery:///collector` и `discovery:///analyzer`, а не HTTP-порт из регистрации приложения. Внутри Compose gRPC работает в режиме plaintext; это не конфигурация для открытой сети.

| Модуль | Ответственность и данные |
| --- | --- |
| `core/event-service` | События, категории, подборки: `events`, `categories`, `compilations`, `compilation_events` |
| `core/request-service` | Заявки и модерация: `participation_requests`, `event_request_locks` |
| `core/user-service` | Пользователи: `users` |
| `stats/collector` | Приём действий по gRPC, проверка и публикация в Kafka; собственной БД нет |
| `stats/aggregator` | Инкрементальное сходство событий; состояние в памяти восстанавливается из Kafka |
| `stats/analyzer` | История максимальных весов и сходство: `user_interactions`, `event_similarities`; рейтинги и рекомендации |
| `stats/stats-client` | Интерфейсы `CollectorClient` и `AnalyzerClient`, их gRPC-адаптеры, discovery и deadlines |
| `stats/stats-proto`, `stats/stats-avro`, `stats/stats-common` | Схемы, сгенерированные типы, веса действий, Kafka-контракты и сериализация |
| `core/service-contracts` | Неизменяемые HTTP DTO `UserSummary`, `EventParticipation`; без JPA и бизнес-логики |
| `infra/*` | Eureka, Config Server, Spring Cloud Gateway |

У каждого доменного сервиса своя БД. Категории и подборки сохраняют локальные JPA-связи с событиями. Автор события — `initiator_id` и снимок имени; заявка содержит только `event_id` и `requester_id`. Analyzer хранит свои идентификаторы без внешних ключей в базы core. Ни один сервис не читает чужие таблицы.

## Внешний API и сигналы

| Запрос | Поведение |
| --- | --- |
| `GET /events` | Опубликованные события, фильтры, `EVENT_DATE` или `RATING`; просмотр списка не создаёт VIEW |
| `GET /events/{id}` | Положительный `X-EWM-USER-ID`, проверка существования пользователя, затем VIEW для опубликованного события |
| `POST /users/{userId}/requests?eventId=...` | Создание заявки; REGISTER отправляется только после успешного коммита, в том числе для заявки PENDING |
| `PUT /events/{eventId}/like` | Положительный `X-EWM-USER-ID`; проверка посещения, отправка LIKE; успешный ответ 200 без тела |
| `GET /events/recommendations?maxResults=10` | Положительный `X-EWM-USER-ID`; список `EventShortDto` в порядке Analyzer; `maxResults` от 1 до 1000 |

`X-EWM-USER-ID` — учебный способ передать идентификатор, а не механизм аутентификации. Несуществующий пользователь возвращает 404; недоступность обязательной проверки — 503. Неопубликованное или отсутствующее событие не создаёт VIEW.

**Критерий посещения для LIKE:** заявка пользователя имеет статус `CONFIRMED`, и `eventDate` уже наступила. Это явное допущение: модель не содержит отметки входа, факта посещения или времени окончания. Просмотр страницы, PENDING, REJECTED и CANCELED права на лайк не дают. Непосещение возвращает 400; невозможность проверить заявку или записать лайк — 503. Повторный лайк может создать повторное сообщение, но максимальный вес взаимодействия не увеличится сверх 1.0.

В `EventFullDto` и `EventShortDto` поле **`rating` имеет тип double**. Это сумма максимальных весов взаимодействий пользователей, полученная через `GetInteractionsCount`, а не число сырых сообщений и не предсказанная персональная оценка. Один пользователь с VIEW, REGISTER и LIKE даёт рейтингу 1.0, а не 2.2. Значение обновляется асинхронно: ответ на VIEW или LIKE не означает, что Analyzer уже обработал сообщение.

Рекомендации исключают события, с которыми пользователь взаимодействовал. Event-service дополнительно удаляет из результата отсутствующие и неопубликованные события, сохраняя ранжирование; поэтому ответ может быть короче `maxResults`. Отображаемый `rating` берётся отдельно от персонального prediction. Пользователь без истории получает пустой список; ошибка Analyzer возвращает 503 и не маскируется под cold start.

Рейтинги и подтверждённые заявки обогащают списки пакетно, без сетевого вызова на каждую строку. События всех подборок страницы объединяются перед обогащением. Пакеты рейтингов ограничиваются размером 1000 ID. Созданное событие имеет начальный рейтинг 0.

## gRPC, Protobuf и Kafka

Контракты находятся в [stats-proto](stats/stats-proto/src/main/protobuf). Java-типы генерируются в пакет `ru.practicum.ewm.stats.proto`.

| gRPC-сервис | Метод | Ответ |
| --- | --- | --- |
| `stats.service.collector.UserActionController` | `CollectUserAction(UserActionProto)` | unary `google.protobuf.Empty` |
| `stats.service.dashboard.RecommendationsController` | `GetRecommendationsForUser(UserPredictionsRequestProto)` | stream `RecommendedEventProto`: предсказанные оценки |
| тот же | `GetSimilarEvents(SimilarEventsRequestProto)` | stream `RecommendedEventProto`: сходство невиденных событий |
| тот же | `GetInteractionsCount(InteractionsCountRequestProto)` | stream `RecommendedEventProto`: суммы максимальных весов |

Core работает с интерфейсами `CollectorClient` и `AnalyzerClient`, обычными DTO и результатами без типов gRPC. `AnalyzerClient` возвращает `Optional.empty()` при недоступности; пустая коллекция внутри `Optional` означает успешный ответ без данных. `CollectorClient` возвращает `false`, если публикация не подтверждена. Автоконфигурация позволяет заменить gRPC-адаптеры другой реализацией интерфейсов.

`GrpcCollectorClient` и `GrpcAnalyzerClient` используют deadline 2 секунды, настраиваемый через `stats.grpc.deadline-ms`. Blocking streaming-ответ полностью читается внутри этого deadline; при ошибке частичный результат отбрасывается. Для похожих событий есть gRPC-метод; отдельный REST-маршрут не добавлен.

Топики Analyzer задаются свойствами `analyzer.kafka.actions-topic` и `analyzer.kafka.similarity-topic` в Config Server. Проверки входящих данных выполняет `AnalyzerIngestionService` через `AnalyzerValidation`, а репозиторий отвечает за SQL и транзакции. Kafka ACK отправляется после успешного сохранения и завершения транзакции.

Collector преобразует Protobuf в Avro (`ru.practicum.ewm.stats.avro`); Kafka timestamp хранится с точностью до миллисекунд. Ответ об успехе возвращается после подтверждения Kafka, а не после пересчёта рекомендаций. При истечении deadline сообщение всё ещё могло попасть в Kafka: повторный вызов не даёт гарантии отсутствия дублей. В similarity-сообщении поле Avro `timestamp` сохраняет время исходного действия; Kafka timestamp относится к публикации записи. Это позволяет повторно публиковать старую историю без отрицательного Kafka timestamp и без переноса старого времени действия в расчёт retention новой записи.

| Топик | Ключ | Потребители |
| --- | --- | --- |
| `stats.user-actions.v1` | `eventId`, Long | Aggregator (`ewm-aggregator-v1`) и Analyzer (`analyzer-actions`) |
| `stats.events-similarity.v1` | строка `eventA:eventB`, где `eventA < eventB` | Analyzer (`analyzer-similarity`) |

У Aggregator и Analyzer разные consumer groups: оба получают полную последовательность действий независимо. Учебная конфигурация использует по одной партиции и replication factor 1. Наращивать число партиций без изменения алгоритма и протокола восстановления нельзя.

Веса централизованы в `ActionWeights`: VIEW = 0.4, REGISTER = 0.8, LIKE = 1.0. Для каждой пары пользователь–событие сохраняется максимум. Aggregator вычисляет:

```text
similarity(A, B) = sum_u min(weight(u, A), weight(u, B)) / sqrt(S_A * S_B)
S_A = sum_u weight(u, A)
prediction = sum(similarity * userWeight) / sum(similarity)
```

При изменении `S_A` пересчитываются затронутые сходства даже без изменения их числителя. Analyzer использует недавние взаимодействия для выбора кандидатов, ближайших известных соседей для prediction и устойчивый порядок по ID при равных оценках.

Aggregator при назначении партиции очищает память и перечитывает действия с offset 0. У action-топика отключено удаление по времени и объёму (`retention.ms=-1`, `retention.bytes=-1`); диск при этом не бесконечен. Если начало журнала уже не 0, восстановление останавливается с ошибкой. Сходства могут публиковаться повторно при replay. Заголовок с offset исходного действия позволяет Analyzer не заменить новую запись старым пересчётом.

Aggregator подтверждает входной offset после публикации всей подготовленной пачки сходств. При сбое публикации сохраняет пачку для повтора. Analyzer подтверждает offset после транзакции своей БД. Максимумы весов и уникальность пар делают повторную доставку безопасной для вычислений. Общей транзакции Kafka + PostgreSQL и end-to-end exactly-once здесь нет. Ошибка данных или БД останавливает соответствующий consumer Analyzer, а не пропускает сообщение; состояние отражается в health.

## Внутренние HTTP-контракты

Gateway направляет `/admin/users/**` в user-service, `/users/{id}/requests/**` и `/users/{id}/events/{eventId}/requests` — в request-service, остальные пути событий/категорий/подборок — в event-service. Маршрут заявок расположен перед маршрутом событий. `/internal` через Gateway не маршрутизируется; старых маршрутов `/hit` и `/stats` нет.

| Сервис | Endpoint | Назначение |
| --- | --- | --- |
| user | `GET /internal/users/{userId}` | Существование пользователя, ID и имя |
| event | `GET /internal/events/{eventId}` | Автор, состояние, лимит и модерация; только локальное чтение |
| request | `GET /internal/requests/counts?eventIds=1,2` | Пакет подтверждённых заявок; отсутствующий ключ означает 0 |
| request | `GET /internal/requests/attended?userId=1&eventId=2` | Boolean: есть ли CONFIRMED; дату проверяет event-service |
| request | `DELETE /internal/requests/by-events?eventIds=1,2` | Идемпотентная очистка заявок событий |
| request | `DELETE /internal/requests/by-user/{userId}` | Идемпотентная очистка заявок пользователя |
| event | `DELETE /internal/events/by-initiator/{userId}` | Сначала очистка заявок через request, затем удаление событий |

Feign использует имена сервисов. Connect timeout — 1 с, read timeout — 2 с; автоматических повторов записи нет. Счётчики заявок защищены Resilience4j Circuit Breaker: окно 10 вызовов, минимум 5, порог ошибок 50%, пауза 10 с, два пробных вызова.

## Транзакции, отказы и ограничения

Каждый `@Transactional` охватывает одну БД. Request-service сериализует изменения одного события через строку `event_request_locks`: `INSERT ... ON CONFLICT DO NOTHING`, затем `SELECT ... FOR UPDATE`. Под блокировкой проверяются места и сохраняется заявка; это работает между экземплярами request-service. Уникальность `(event_id, requester_id)` дополнительно защищает от дублей. При модерации все ID и статусы проверяются до изменений.

REGISTER отправляется обработчиком `@TransactionalEventListener(AFTER_COMMIT)`. При rollback или ошибке коммита действие не отправляется. Ошибка Collector после коммита логируется, но не превращает сохранённую заявку в неуспешный HTTP-запрос. Outbox и фоновой повторной отправки нет: остановка процесса между коммитом и отправкой либо отказ Collector могут потерять сигнал. VIEW также отправляется по принципу best effort. Для LIKE ошибка не скрывается.

| Недоступность | Поведение |
| --- | --- |
| Analyzer | Чтение событий/подборок остаётся доступным с `rating=0`; персональные рекомендации возвращают 503 |
| Collector или Kafka | VIEW не мешает чтению; REGISTER после коммита может потеряться; LIKE возвращает 503, если Collector не подтвердил запись |
| request-service | Обычное чтение с `confirmedRequests=0`; `onlyAvailable=true` возвращает 503 при необходимости счётчиков; проверка права на LIKE — 503 |
| user-service | Списки событий и подборок читаются по снимку автора; карточка с VIEW, рекомендации, LIKE и обязательные пользовательские операции — 503 |
| Config Server при старте | Сервис не запускается с неполной обязательной конфигурацией |

Публичные списки, категории и подборки могут работать с одним event-service из прикладных сервисов, если запущены Gateway, Eureka, Config Server и база событий. Нули при деградации не доказывают отсутствие взаимодействий или заявок; внешний DTO не содержит отдельного признака деградации. Прямые маршруты к выключенному сервису могут вернуть разные 5xx в зависимости от кэша discovery.

Удаление пользователя выполняется последовательно: его заявки → события автора и их заявки → пользователь. Удалённое другим сервисом не откатывается при последующей ошибке; повторный DELETE повторяет идемпотентную очистку. Нет распределённой транзакции и tombstone. При конкурентном удалении/создании возможна гонка между проверкой удалённого объекта и локальной записью. Снимок правил события не защищает от параллельного изменения лимита в другой БД. Имя автора не обновляется автоматически; API переименования сейчас отсутствует.

История Analyzer не удаляется каскадно при удалении доменных объектов. Event-service фильтрует отсутствующие события из рекомендаций; полноценное удаление персональных данных потребует отдельного межсервисного протокола. `onlyAvailable` и сортировка `RATING` загружают кандидатов, применяют удалённые данные, затем пагинацию. Это корректно для учебного объёма, но требует локальной модели чтения или индекса для больших наборов. Один Kafka-брокер, одна партиция и полный replay Aggregator ограничивают отказоустойчивость и масштабирование.

## Сборка и запуск

Нужны JDK 21, Maven, Docker и Docker Compose v2. Выполняйте команды из корня репозитория:

```sh
mvn --no-transfer-progress -Pcheck clean verify
export COMPOSE_PROJECT_NAME=ewm-stage3
docker compose up -d --build --wait --wait-timeout 240
```

`run-services.sh` объединяет обычную Maven-проверку и запуск Compose; профиль `check` отдельно включает Checkstyle и SpotBugs. Для учебного Compose JVM ограничены heap 128 MiB, одним активным процессором и Serial GC; healthcheck выполняется раз в 10 секунд, тяжёлая Kafka CLI-проверка — раз в 20 секунд. Это уменьшает конкуренцию девяти JVM за ресурсы небольшой Docker VM; настройки не являются оценкой production-нагрузки. Compose поднимает четыре PostgreSQL 16.1 (`events`, `requests`, `users`, `analyzer`) и Apache Kafka 3.7.2 в KRaft-режиме. `kafka-init-topics` создаёт два обязательных топика до запуска обработчиков.

На хост опубликованы Gateway :8080 и Eureka на `127.0.0.1:8761`. Базы, gRPC и Kafka остаются в Compose-сети. Kafka рекламирует **`kafka:29092`**, это адрес для контейнеров, не для клиента на хосте. Например, список топиков можно получить так:

```sh
docker compose exec kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:29092 --list
```

Для запуска JAR вне Compose нужны доступные из JVM адреса БД и брокера. Значения по умолчанию для локальных БД: events :6542, requests :6543, users :6544, analyzer :6545; Compose не публикует эти порты автоматически. Config Server вне корня проекта требует абсолютного `EWM_CONFIG_REPO_PATH`. Настройки каждого сервиса можно переопределять переменными окружения.

Данные находятся в именованных томах. Учебные пароли по умолчанию совпадают с именами БД; перед первым запуском их можно заменить через `EVENT_DB_PASSWORD`, `REQUEST_DB_PASSWORD`, `USER_DB_PASSWORD`, `ANALYZER_DB_PASSWORD`. Изменение переменной не меняет пароль уже созданной БД.

Проект `ewm-stage3` создаёт отдельные тома; существующие тома предыдущего этапа не удаляются и автоматически не мигрируют. Не используйте `down -v`. Старые обращения к `/hit` не содержат необходимых userId и весов, поэтому не преобразуются автоматически в новую историю действий. Для переноса реальных доменных данных нужен отдельный согласованный экспорт и импорт.

## Проверки

```sh
# После Maven и запуска отдельного СВЕЖЕГО Compose-проекта:
export COMPOSE_PROJECT_NAME=ewm-stage3
scripts/run-practicum-tests.sh collection
python3 scripts/recommendation-test.py
python3 scripts/smoke-test.py
# Нужен newman 6.2.2:
scripts/run-practicum-tests.sh postman
python3 scripts/resilience-test.py
```

Smoke предназначен для проверки маршрутов, discovery, основных бизнес-операций и межсервисных вызовов. Recommendation-тест проверяет цепочку действий и рекомендаций. Resilience-тест останавливает зависимости и проверяет деградацию и восстановление. Эти проверки создают данные и временно меняют состояние сервисов; запускайте их в отдельном проверочном окружении. Для одновременного запуска разных Compose-проектов также нужно развести опубликованные порты, одного имени проекта недостаточно.

Официальные материалы финального этапа находятся в [репозитории тестов Практикума](https://git.sourcecraft.dev/practicum/tests-java-plus-graduation): коллекция `.github/workflows/stuff/postman/recommendations/ewm-main-service.json` и отдельные проверки рекомендательной системы. `run-practicum-tests.sh` использует финальный набор, а не удалённую HTTP-статистику предыдущего этапа. Полный официальный режим `ANALYZE` не пройден: воспроизведено расхождение его эталонного расчёта с требованием пересчитывать изменившийся знаменатель и различие числа similarity-сообщений. Подробности, фактический запуск и воспроизводимый пример — в [отчёте о совместимости](docs/official-tester-compatibility.md). CI проверяет официальный `COLLECTION`, финальный Postman и независимый сквозной расчёт; это не равнозначно прохождению полного `ANALYZE`. Состав и запуск автоматических проверок описываются в [GitHub Actions workflow](.github/workflows/api-tests.yml); итоговый статус нужно смотреть у конкретного коммита и запуска CI.

Остановить окружение с сохранением данных:

```sh
export COMPOSE_PROJECT_NAME=ewm-stage3
docker compose stop
# Либо удалить контейнеры и сеть, сохранив именованные тома:
docker compose down
```
