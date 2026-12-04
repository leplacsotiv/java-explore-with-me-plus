# Карта требований рекомендательной системы

Основные источники — уроки Практикума «Этап 3-1. Введение в рекомендательные системы» и «Этап 3-2. Добавляем рекомендательный сервис».

| Требование | Реализация | Проверка |
| --- | --- | --- |
| Collector unary gRPC → Kafka Avro | stats/collector; stats/stats-proto; stats/stats-avro | Контракты, реальный broker и gRPC |
| Топики stats.user-actions.v1 и stats.events-similarity.v1 | Compose Kafka и init topics | Metadata и чтение сообщений |
| Максимальные веса VIEW=.4 REGISTER=.8 LIKE=1 | stats-common ActionWeights | Unit и сквозной набор |
| Инкрементальное сходство min/sqrt(sumA*sumB) | stats/aggregator | Сравнение с полным пересчётом |
| Пересчёт знаменателя, canonical pairs, duplicates | SimilarityCalculator | Детерминированные и случайные последовательности |
| Восстановление агрегатов | Полный replay одной партиции, постоянная история | Перезапуск Aggregator |
| Analyzer max weight и last interaction отдельно | stats/analyzer, собственная PostgreSQL | Повторы, слабые действия, restart |
| Три server-streaming RPC | RecommendationsController | gRPC, ranking, cold start |
| Рейтинг — сумма max weights | GetInteractionsCount, rating double | Batch и численная проверка |
| Случайные gRPC порты и Eureka | net.devh starter; gRPC_port metadata | Отличие от HTTP-порта, discovery:/// |
| Config Server discovery-first | Конфигурации всех новых приложений | Runtime Config API |
| VIEW только на карточке с X-EWM-USER-ID | event-service | HTTP → конечный рейтинг |
| Рекомендации и LIKE | event-service | Rank, cold start, запрет непосещённого |
| REGISTER только после успешной записи | request-service after-commit | Commit/rollback и Kafka |
| Старые HTTP stats удалены после миграции | stats-client, Gateway, Compose | Отсутствие старых потребителей |
| Неизменившиеся внешние операции сохранены | core и адаптация тестов | Maven/Postman |
| Отказы и восстановление | Тайм-ауты, честные статусы, bounded polling | Сквозные эксперименты |
| Полная сборка, статический анализ и CI | Maven check, GitHub Actions | Без пропуска тестов |

## Явные решения в местах, не определённых уроком

Идентификаторы int64/Avro long соответствуют существующим Long; score double. Protobuf messages находятся в stats.message, сервисы — в заданных stats.service.collector и stats.service.dashboard. Посещённость: подтверждённая заявка и наступившее время мероприятия; модель фактического check-in отсутствует. Повторный LIKE не увеличивает максимальный вес.

Aggregator имеет одного активного потребителя и одну партицию входа; история действий хранится без ограничения retention для восстановления in-memory state. Удаление истории требует отдельной процедуры восстановления, а не незаметного продолжения с неполным состоянием. Source offset в заголовке сообщений сходства защищает Analyzer от устаревшего replay. Это не гарантия exactly-once между Kafka и PostgreSQL.

REGISTER отправляется после локального commit; сбой процесса или Collector в этот момент может потерять сигнал. Успешная бизнес-заявка не откатывается из-за необязательной аналитики. Outbox не заявлен. Обязательные операции LIKE/получение рекомендаций при отказе зависимости возвращают ошибку, а необязательное отображение рейтинга может деградировать до нуля.

## Доказательства и известное расхождение

Полная Maven-сборка `-Pcheck clean verify` прошла: 205 тестов, 0 ошибок, 0 пропусков. Реальный сквозной набор из `scripts/recommendation-test.py` проверяет 6 коэффициентов, рейтинги, прогнозы, перезапуск и HTTP-сигналы. `scripts/smoke-test.py` сохраняет проверки бизнес-операций предыдущего этапа, включая конкурентное последнее место и распределённую очистку.

Официальный `ANALYZE` данной версии **не пройден**. Причина и пределы проверки изложены в [отдельном отчёте](official-tester-compatibility.md); этот результат нельзя заменять утверждением о полном прохождении всех официальных проверок. Фактический CI относится к конкретному SHA и публикуется в PR.
