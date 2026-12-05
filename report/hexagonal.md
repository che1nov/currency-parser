# Тема 7. Hexagonal Architecture

## Реализация

Приложение — монолитный парсер пяти валют: USD, EUR, CNY, GBP, JPY. Оно получает курсы за выбранный и предыдущий календарные дни, рассчитывает абсолютное и процентное изменение, сохраняет результат в H2 и возвращает его клиенту. Использованы Java 17, Spring Boot, RestTemplate, JDBC/H2, gRPC/protobuf, JUnit 5 и Mockito.

В [CollectRates](../src/main/java/ru/study/rates/domain/CollectRates.java) выделен чистый сценарий: проверка даты → получение двух снимков → проверка полноты данных → расчёт → публикация результата. Расчёты выполняются через `BigDecimal`; процент округляется до шести знаков. Ядро и его модели зависят только от JDK, без аннотаций Spring, HTTP, JSON и SQL.

| Порт | Адаптеры и ответственность |
|---|---|
| [RateSource](../src/main/java/ru/study/rates/domain/port/RateSource.java) — получение исходных данных | [CbrRateSource](../src/main/java/ru/study/rates/adapter/CbrRateSource.java) параллельно получает два XML-ответа ЦБ через RestTemplate; [FileRateSource](../src/main/java/ru/study/rates/adapter/FileRateSource.java) читает два JSON-файла |
| [RateResultPublisher](../src/main/java/ru/study/rates/domain/port/RateResultPublisher.java) — сохранение результата | [JdbcRatePublisher](../src/main/java/ru/study/rates/adapter/JdbcRatePublisher.java) записывает все пять валют одной транзакцией H2 |

[REST-контроллер](../src/main/java/ru/study/rates/web/RateController.java) и [gRPC-адаптер](../src/main/java/ru/study/rates/grpc/GrpcRateAdapter.java) вызывают один сценарий через `RateCollectionService` и преобразуют результат в JSON или protobuf. Сервис сохраняет блокировку от одновременных сборов, статус, журнал и инвалидацию кэша. Эти инфраструктурные задачи находятся вне ядра. Контракт gRPC описан в [rates.proto](../src/main/proto/rates.proto); в журнал записываются метод, статус и длительность вызова.

Зависимости направлены к ядру: адаптеры реализуют его интерфейсы, а ядро не импортирует адаптеры. [HexagonalConfig](../src/main/java/ru/study/rates/config/HexagonalConfig.java) связывает компоненты. `collector.source=cbr` выбирает HTTP-источник, `collector.source=file` — файловый; класс `CollectRates` при переключении не меняется. JDBC сохраняет результат через выходной порт, а контроллер возвращает полученный от сценария результат клиенту.

## Проверка

Полная сборка `mvn clean verify` завершилась успешно: **54 теста, 0 ошибок, 0 пропусков**. [Сводка](../results/hexagonal/tests.json).

Отдельно выполнены **7 тестов ядра** командой `mvn -Dtest=CollectRatesTest test`. В [CollectRatesTest](../src/test/java/ru/study/rates/domain/CollectRatesTest.java) порты подменяются моками Mockito, часы фиксированы; Spring и внешние компоненты не запускаются. Проверены расчёты, округление, выходной день, недопустимые даты, неполные данные и ошибки портов. При ошибке исходных данных публикация не вызывается.

Дополнительно ядро скомпилировано `javac` с пустым classpath. `jdeps` показал единственную зависимость — `java.base`. [Результат проверки](../results/hexagonal/domain-dependencies.json).

[Тест взаимозаменяемости](../src/test/java/ru/study/rates/adapter/RateSourceContractTest.java) запускает тот же `CollectRates` сначала с файловым источником, затем с HTTP-адаптером и подменёнными XML-ответами. При одинаковых исходных данных результаты совпали.

Для сквозной проверки использован профиль `file-demo`: автосбор выключен, H2 отдельная, данные встроены в JAR. Это **учебные значения, не реальные курсы ЦБ**. На 05.03.2024 USD равен 102 руб., предыдущий курс — 100 руб., изменение — 2 руб. и 2%. Настоящие REST- и gRPC-вызовы вернули одинаковые числовые результаты по всем пяти валютам; GET `/answer` прочитал сохранённый результат из H2. Некорректная дата дала gRPC `INVALID_ARGUMENT`, отсутствующий файл — `UNAVAILABLE`. [Ответы и логи](../results/hexagonal/verification.json), [проверка браузера](../results/hexagonal/browser.json).

![Результат файлового адаптера в браузере](images/hexagonal-file-demo.png)

Обычный режим также проверен сквозным запуском с настоящим ЦБ: сбор, вычисления, JSON-снимок, журнал и сохранность H2 после перезапуска работают.

## Вывод

Расчёты и правила проверки данных отделены от способов чтения, хранения и доставки. Файловый и HTTP-адаптеры заменяются конфигурацией без изменения ядра; REST и gRPC используют одну бизнес-логику. Независимость ядра подтверждена тестами без Spring и компиляцией только с JDK.
