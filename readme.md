# ExploreWithMe

Сервис поиска и публикации событий. REST-контракты описаны в [API событий](ewm-main-service-spec.json) и [API статистики](ewm-stats-service-spec.json).

## Архитектура первого этапа

```text
HTTP :8080 → gateway-server → lb://main-service → PostgreSQL ewm
                                  └─ StatsClient → stats-server → PostgreSQL stats

gateway-server, main-service, stats-server → Eureka :8761 → config-server
config-server → infra/config-repo
```

Eureka хранит адреса и фактические порты сервисов. Config Server, основной сервис и сервис статистики получают свободный HTTP-порт от ОС. В Compose шлюз публикует порт 8080, а панель и REST API Eureka доступны на loopback по порту 8761. Базы, Config Server и прикладные сервисы доступны внутри сети Compose.

## Сборка и запуск

Нужны JDK 21, Maven, Docker и Docker Compose v2. Запускайте команды из корня проекта.

```sh
./run-services.sh
```

Скрипт запускает `mvn clean verify`, собирает образы из исполняемых JAR и ждёт готовности всех контейнеров. PostgreSQL хранит данные в томах `ewm-db-data` и `stats-db-data`. Значения `ewm` и `stats` служат локальными учётными данными. Для новой базы можно задать `EWM_DB_PASSWORD` или `STATS_DB_PASSWORD` перед первым запуском. Пароль уже инициализированной базы меняется через PostgreSQL.

Остановить окружение с сохранением данных можно командой `docker compose stop`. `docker compose down` также сохраняет именованные тома.

Старый Compose мог хранить данные `stats-db` в автоматически созданном томе. Найдите его в поле `Mounts` команды `docker inspect stats-db`. Чтобы повторно подключить существующий том, остановите использующий его контейнер и передайте имя через `STATS_DB_VOLUME` при запуске нового Compose. Для подключения существующего `ewm-db-data` используйте то же имя проекта Compose.

## Проверка

```sh
curl -fsS -H 'Accept: application/json' http://localhost:8761/eureka/apps
curl -fsS http://localhost:8080/categories
curl -fsS http://localhost:8080/events
curl -fsS http://localhost:8080/compilations
python3 scripts/smoke-test.py
```

Smoke-тест проверяет регистрации в Eureka, доступность портов из сети Compose, ответы Config Server и маршруты Gateway. Он создаёт тестовые данные, публикует событие и проверяет один hit в PostgreSQL через `GET /stats?unique=false`. Для прогона на отдельной базе задайте новое имя проекта через `COMPOSE_PROJECT_NAME`. Шлюзу и Eureka нужны свободные порты 8080 и 8761.

## Запуск JAR на хосте

Для отладки можно использовать PostgreSQL на хосте и запустить JVM по порядку. Вместо значений по умолчанию для конкретной JVM можно задать `SPRING_DATASOURCE_URL`, `SPRING_DATASOURCE_USERNAME` и `SPRING_DATASOURCE_PASSWORD`. По умолчанию stats подключается к `localhost:5432/stats`, а main к `localhost:6542/ewm`.

После `mvn clean verify` откройте по терминалу на приложение и запускайте JAR из корня репозитория.

1. `java -jar infra/discovery-server/target/discovery-server-*.jar`. Дождитесь ответа `GET /eureka/apps` на порту 8761.
2. `java -jar infra/config-server/target/config-server-*.jar`. Возьмите порт из Eureka и проверьте `GET /main-service/default` на этом порту. Поле `propertySources` должно содержать `main-service.properties`.
3. `java -jar stats/stats-server/target/stats-server-*.jar`. Дождитесь регистрации `STATS-SERVER` и ответа `UP` от его `/actuator/health`.
4. `java -jar core/main-service/target/main-service-*.jar`. Дождитесь регистрации и готовности `MAIN-SERVICE`.
5. `java -jar infra/gateway-server/target/gateway-server-*.jar`. Проверьте запросы через порт 8080.

При запуске из другой директории передайте абсолютный путь к `infra/config-repo` в `EWM_CONFIG_REPO_PATH`. Для процессов на одном хосте Eureka публикует `localhost`, а в Compose — адрес контейнера. Если в JVM задан SOCKS-прокси с несовместимым для pgJDBC списком исключений, можно обойти его для отдельного процесса, указав `-Djava.net.useSystemProxies=false -DsocksProxyHost=` перед `-jar`. При недоступном Config Server прикладные сервисы завершают запуск с ошибкой.

[Схема данных основного сервиса](https://dbdiagram.io/d/ewm-6a6c6ff6c3a90dd98df8527e8).
