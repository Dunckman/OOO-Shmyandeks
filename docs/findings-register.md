# Реестр находок и решений

## S09. Проверка кода и истории Git

13 декабря 2026 года проверили [коммит `e4bc7a1`](https://github.com/Dunckman/OOO-Shmyandeks/commit/e4bc7a12385973e2d7b53a5257ed33c66e6a5a1b).

| Инструмент | Результат |
| --- | --- |
| Semgrep CE 1.175.0 | [3 замечания INFO](evidence/s09/semgrep.json) |
| Gitleaks 8.30.1 | [Секретов не найдено](evidence/s09/gitleaks.json) |

### F-01. Что доступно без входа

Semgrep проверил 38 файлов из `staff/src/main/kotlin` и правила `p/kotlin` ничего не нашли, наше [правило `review-public-access`](../.semgrep.yml) отметило три вызова `permitAll()`
в [SecurityConfig.kt](../staff/src/main/kotlin/org/shmyandeks/staff/security/SecurityConfig.kt#L69-L77).

| Строка | Что разрешено                                                                                                  |
| --- |----------------------------------------------------------------------------------------------------------------|
| 69 | Разрешаем внутреннему коду обработать ошибку, даже если пользователь не вошел в систему (например для свагера) |
| 70 | GET-запросы для проверки работы сервиса, получения CSRF-токена и просмотра документации API                    |
| 71 | Вход через `POST /api/v1/auth/login`                                                                           |

Проверили требование [SR-01](security-requirements.md) с помощью
[интеграционного теста](../staff/src/test/kotlin/org/shmyandeks/staff/security/AccessControlTests.kt#L13-L34).

Без авторизации запросы к каталогу и выдачам вернули `401`,
данные в БД не изменились, после входа студент получил доступ
к каталогу и своим выдачам (`200`), после выхода снова получил `401`.

Все три найденных вызова `permitAll()` оставили без изменений,
так как они не нарушают требование SR-01

На коммите `45c2d28` Semgrep снова отметил три вызова `permitAll()`,
а тесты доступа прошли
([отчёты CI](https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49411315724))

### Поиск секретов в Git

Gitleaks проверил 24 коммита включая три коммита слияния и не нашел секретов

В рамках [SR-08](security-requirements.md) проверили только историю Git

На коммите `45c2d28` Gitleaks также не нашёл секретов в проверенной истории Git
([отчёт CI](https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49411315724))

### Как запустить проверку

```bash
docker run --rm -v "$PWD:/src:ro" semgrep/semgrep:1.175.0 \
  semgrep scan -c p/kotlin -c .semgrep.yml \
  --strict --json staff/src/main/kotlin > semgrep.json

docker run --rm -v "$PWD:/repo:ro" zricethezav/gitleaks:v8.30.1 \
  git /repo --log-opts="--all -m" --redact --report-format json --report-path - > gitleaks.json
```

Обе команды [вернули `0`](evidence/s09/run.txt). Локально Semgrep сохраняет результаты
обеих проверок (и общей, и нашей кастомной) В [CI](../.github/workflows/ci.yml) запускаем их отдельно,
чтобы ложные срабатывания не роняли ci, то есть
срабатывания `p/kotlin` приводят к ошибке, а вызовы `permitAll()` попадают
в `semgrep-public-access.json`

### F-07. Gitleaks и контрольные суммы

Gitleaks дал 14 срабатываний на контрольные суммы отчетов в истории Git, поэтому добавили в белый лист sha-256 и тд
## S11. Зависимости и образ

Исходный коммит - [`6aec29c`](https://github.com/Dunckman/OOO-Shmyandeks/commit/6aec29c78ebf8dd326f7dc92a758c3074ef60209)

[Spring Boot](../staff/pom.xml) обновили с `4.1.1` до `4.1.3`, в [Dockerfile](../staff/Dockerfile) заменили базовый образ

[Хеши образов и журнал](evidence/s11/run.txt)

| Проверка | До | После |
| --- | --- | --- |
| SCA библиотек из JAR Maven | [11 записей](evidence/s11/sca-before.json.gz) | [0 записей](evidence/s11/sca.json.gz) |
| SBOM CycloneDX 1.7 | [234 компонента](evidence/s11/sbom-before.cdx.json.gz) | [225 компонентов](evidence/s11/sbom.cdx.json.gz) |
| Проверка образа | [4 CRITICAL, 8 HIGH](evidence/s11/image-before.json.gz) | [0 записей](evidence/s11/image.json.gz) |

| Находка | Что установили                                                                                                                                                                                                    | Решение                                                                                                                                                                                                     |
| --- |-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| F-02. Tomcat | Tomcat `11.0.24` в нашем JAR, Trivy отметил четыре CVE как CRITICAL. [Уязвимости Tomcat 11](https://tomcat.apache.org/security-11.html)                                                                           | Spring Boot `4.1.3` подтянул Tomcat `11.0.27` и в повторном отчете этих CVE нету                                                                                                                            |
| F-03. Jackson | Приложение использует `jackson-core` и `jackson-databind` для JSON. Для версии `3.1.5` Trivy нашел пять HIGH и две MEDIUM. [Исправления Jackson](https://github.com/FasterXML/jackson/wiki/Jackson-Release-3.1.7) | Spring Boot `4.1.3` подтянул Jackson `3.1.8` и в повторном SCA замечаний не было                                                                                                                            |
| F-04. glibc | В образе стояли `libc6`, `libc-bin` и `locales` версии `2.35-0ubuntu3.18`, Trivy же показал `CVE-2026-136270` в трех пакетах. [Бюллетень Ubuntu](https://ubuntu.com/security/notices/USN-9730-1)                  | Перешли на `eclipse-temurin:21-jre-ubi10-minimal`, где glibc `2.39-147.el10_3.2` уже содержит исправление, и СVE исчезла из отчетов. [Исправление glibc в Red Hat](https://access.redhat.com/errata/RHSA-2026:110775) |

### Что проверили

- Trivy проверил библиотеки в JAR, а в образе приложения - библиотеки и системные пакеты
- Все 28 тестов прошли, `/health` вернул `200`, а запрос к каталогу без входа - `401`

### Как запустить S11

Из корня репозитория:

```sh
(cd staff && ./mvnw clean verify)
docker build --platform linux/amd64 -t staff:s11 staff
bash staff/scripts/scan-image.sh staff:s11
bash staff/scripts/scan-jar.sh
```

Локальные отчеты лежат в `staff/target/s11/`, в CI - в архиве `components-<хеш коммита>`

На коммите `45c2d28` в CI прошли SCA и скан образа без находок, в SBOM 225 компонентов
([отчёты S11](https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49411315724/artifacts/16817917494))

## S12. Динамическая проверка

[Запуск, область и результаты ZAP](dast.md). Прогоны без входа и с ролями
`USER` и `STAFF` подтвердили ожидаемые права на этих маршрутах

**F-05. CSP Swagger.** В [исходном отчете ZAP](evidence/s12/swagger-before.json)
для страницы Swagger есть предупреждение об отсутствии хедера CSP.
Добавили CSP и перенесли стили Swagger в отдельный CSS-файл, чтобы они продолжили работать.

В [повторной проверке](evidence/s12/checks.json) Swagger вернул `200` с CSP,
а предупреждение исчезло из [отчета ZAP](evidence/s12/anon-alerts.json)

**F-06. Наблюдения ZAP.** В двух отчётах шесть записей `INFO` о Swagger,
входе и сессиях. Они относятся к ожидаемому поведению проверенных маршрутов,
в этом прогоне замечаний других уровней не было
([без входа](evidence/s12/anon-alerts.json), [после входа](evidence/s12/auth-alerts.json))
