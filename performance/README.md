# Воспроизведение замеров

[Отчёт](../report/final.md) · [Презентация](../report/performance.pdf) · [Исходные результаты](../results/final)

Команды выполняются из корня свежего клона с историей Git. Повторный запуск заменит таблицы в `results/final` и снимки в `report/images/final`. Стенд проверен на macOS с Docker Desktop, JDK 17, Maven, Python 3, JMeter 5.6.3 и VisualVM 2.2.2. На Linux контейнер Prometheus должен иметь доступ к порту 18120 хоста, который в этом профиле привязан к loopback.

## Сборка

Укажите пути к распакованным JMeter и VisualVM. Для обычной проверки кода достаточно первой команды Maven.

```sh
mvn -B -ntp -Pjmh verify dependency:build-classpath -Dmdep.outputFile=target/jmh.cp
export JMETER_JAR="$HOME/apache-jmeter-5.6.3/bin/ApacheJMeter.jar"
export VISUALVM_HEAP="$HOME/visualvm_222/visualvm/modules/org-graalvm-visualvm-lib-jfluid-heap.jar"
mvn -B -ntp dependency:copy -Dartifact=io.opentelemetry.javaagent:opentelemetry-javaagent:2.15.0 -DoutputDirectory=.local-tools
docker compose -p currency-final -f performance/compose.yml up -d
```

Соберите исходную версию отдельно. В обеих версиях используется один набор метрик. Текущий скрипт JMH скрывает локальный путь к JVM при сохранении JSON.

```sh
BASE=$(mktemp -d)
git archive 1288371c3f3969e16a765419bf3e9dfd331fddc6 | tar -x -C "$BASE"
cp performance/benchmark.py "$BASE/performance/benchmark.py"
(cd "$BASE" && mvn -B -ntp -Pjmh verify && python3 performance/benchmark.py before)
cp "$BASE/target/currency-parser-1.4.0.jar" target/before.jar
mkdir -p results/final/before
cp "$BASE/results/final/before/jmh.json" results/final/before/
python3 performance/benchmark.py after
```

## Нагрузка и диагностика

```sh
python3 performance/run.py before target/before.jar
python3 performance/run.py after target/currency-parser-1.4.0.jar
```

Скрипт запускает источник на порту 18121 и Spring Boot на 18120. Он печатает каталог прогона и PID приложения, проверяет контрольный сбой, проводит прогрев и нагрузку, получает дампы, затем останавливает обе JVM. Для сравнения используйте актуальный скрипт с обоими JAR. Во время замера дополнительные запросы к тестируемым URI исказят контрольные суммы.

| Адрес | Проверка |
|---|---|
| [health](http://127.0.0.1:18120/actuator/health) · [info](http://127.0.0.1:18120/actuator/info) · [metrics](http://127.0.0.1:18120/actuator/metrics) | Статус, источник, доступные метрики |
| [GET](http://127.0.0.1:18120/actuator/metrics/http.server.requests?tag=uri:/answer) · [POST](http://127.0.0.1:18120/actuator/metrics/http.server.requests?tag=uri:/api/collect) | Изменение COUNT и TOTAL_TIME по URI |
| [threaddump](http://127.0.0.1:18120/actuator/threaddump) · [prometheus](http://127.0.0.1:18120/actuator/prometheus) | Состояния потоков, стеки и гистограмма rates_parse_seconds_bucket |
| [Prometheus](http://127.0.0.1:19091/targets) · [Grafana](http://127.0.0.1:13001/d/currency-final/rates) | Цель rates во время теста, затем графики за интервал прогона |
| [Jaeger](http://127.0.0.1:16687) | Выбрать rates и POST /api/collect, открыть ветви quote-feed |

- **JVM.** Скрипт включает G1, журнал `gc.log` и запись JFR командами `jcmd <PID> JFR.start name=load settings=profile` и `jcmd <PID> JFR.stop name=load filename=load.jfr`. [Profile.java](Profile.java) ограничивает анализ интервалом JMeter.
- **VisualVM.** Запустить с `--jdkhome "$JAVA_HOME"`. Для живой диагностики выбрать процесс по PID в Local, открыть Threads → Thread Dump, проверить стеки HTTP и cbr-worker. Для анализа сохранённого снимка открыть через File → Load файл `rates.hprof` из каталога прогона. В представлении классов отсортировать по суммарному размеру, у экземпляров проверить ссылки до GC Roots. Скрипт вызывает `jcmd <PID> GC.heap_dump` после нагрузки и строит [сводку по классам](HeapSummary.java) библиотекой VisualVM. Дампы остаются в target.
- **OpenTelemetry.** Обе JVM работают с Java Agent 2.15.0 и экспортом OTLP/HTTP на `127.0.0.1:14318`. Для корневых запросов выбрано 3% трасс, дочерние наследуют решение родителя. Отдельный POST после теста передаёт `traceparent` с флагом записи. По идентификатору из `trace-id` можно сопоставить трассу с `rates.log`. [Stage](../src/main/java/ru/study/rates/service/Stage.java) пишет локальные длительности, агент дополнительно измеряет `CollectRates.calculate`.

## Сводка и снимки

Подставьте два каталога, напечатанных в начале запусков. [analyze.py](analyze.py) сверяет счётчики с JTL. Для снимков нужен Node.js и Playwright. Вместо установки Chromium можно задать переменную `BROWSER_EXECUTABLE` с путём к совместимому браузеру. Снимки нужно получить до остановки Compose.

```sh
BEFORE=target/before-XXXXXXXX
AFTER=target/after-XXXXXXXX
python3 performance/analyze.py "$BEFORE" "$AFTER"
npm install --prefix .local-tools playwright
.local-tools/node_modules/.bin/playwright install chromium
node performance/capture.mjs "$BEFORE" "$AFTER"
docker compose -p currency-final -f performance/compose.yml down
```

Полная таблица JMeter находится в `dashboard/index.html` каждого прогона. Для просмотра без запуска доступны [JTL до](../results/final/before/load.jtl.gz) и [JTL после](../results/final/after/load.jtl.gz).
