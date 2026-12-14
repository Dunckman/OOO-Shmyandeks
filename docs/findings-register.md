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

### Поиск секретов в Git

Gitleaks проверил 24 коммита включая три коммита слияния и не нашел секретов

В рамках [SR-08](security-requirements.md) проверили только историю Git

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

## S12. Динамическая проверка

Последний прогон 14 декабря 2026 года выполнен после включения S11 и исправления
CSP: commit `53b4ab40e3d460cf5cb5a515a3aaa3b95f0395dd`,
образ `sha256:b940bb160a7cdf23d8eea5c4c031c6409c071bd6eadc195fded59e55f3d7a70a`.
Конфигурация, область, воспроизведение и ограничения — [dast.md](dast.md).
В текущих файлах оставлен только последний комплект `evidence/s12/latest/`.

| Источник | Первичный результат | Интерпретация |
| --- | --- | --- |
| ZAP 2.17.1 anonymous | [12 запросов, 3 INFO](evidence/s12/latest/anon-alerts.json) | Modern Web Application, распознанные вход и сессия; 10038 отсутствует |
| ZAP 2.17.1 auth | [81 запрос, 6 INFO](evidence/s12/latest/auth-alerts.json) | По три распознанных входа и ответа управления сессией; нет High/Medium/Low |
| Контролируемый HTTP | [93 запроса](evidence/s12/latest/http-cases.json), [321 проверка](evidence/s12/latest/assertions.json) | Все прошли; точные method/URL/status подтверждены историей ZAP |
| Firefox | [9 шагов, 30 проверок](evidence/s12/latest/browser-result.json) | UI, реальная сессия/CSRF, обычная работа без CSP/JS ошибок и три заблокированные контрольные инъекции |
| Maven verify | [28 тестов](evidence/s12/latest/test-summary.json) | 0 failures/errors/skipped на исходниках указанного commit |

### F-05. CSP Swagger — исправлено и проверено повторно

- **Исходный сигнал:** `10038-1`, Medium, отсутствие CSP у Swagger.
  Отсутствие заголовка было подтверждено; XSS этим не демонстрировалась.
- **Изменение:** enforcing CSP в SecurityConfig, свои стили вынесены в CSS.
  Скрипты/соединения ограничены self; для фиксированного CSS SVG-логотипа Swagger
  разрешён только точный SHA256. Нет unsafe-inline, unsafe-eval и wildcard.
- **Подтверждение:** S12-003 и [curl](evidence/s12/latest/confirm-swagger-headers.txt)
  показывают новый заголовок; в последних ZAP-результатах нет 10038 и 10055.
  Firefox прошёл реальные Try it out / Execute, без обычных CSP-нарушений;
  три намеренные произвольные вставки заблокированы enforcing CSP.
- **Статус:** исправлено, повторная проверка успешна в указанной области.
  Это не вывод об отсутствии XSS во всём приложении и не решение о выпуске.

### F-06. Информационные наблюдения ZAP

| Правило | Фактическое основание | Решение |
| --- | --- | --- |
| 10109 Modern Web Application | Swagger подключает JavaScript, S12-003 | Ожидаемо. Сам ZAP JS не исполняет; работа UI отдельно проверена Firefox |
| 10111 Authentication Request Identified | Поля login/password в настоящих login-запросах, S12-012/014/018/022 | Механизм входа распознан, отдельный дефект не установлен |
| 10112 Session Management Response Identified | Поле token в ответах CSRF, S12-004/013/017/021 | Ожидаемый механизм CSRF, отдельный дефект не установлен |

Это девять INFO, а не девять уязвимостей. Значения паролей, cookie и CSRF замаскированы.
Успешный driver означает завершённый прогон заявленных сценариев, не безопасность всего продукта.

### Сведение классов проверки

| Класс | Имеющееся свидетельство | Применимость к последнему кандидату |
| --- | --- | --- |
| SAST | S09, Semgrep, F-01 и первичный отчёт | Исторический результат своей версии; после изменения SecurityConfig требуется актуальный CI |
| Поиск секретов | S09, Gitleaks и журнал | Только полученная при том прогоне история; новые коммиты должен проверить следующий CI |
| SCA | S11-after: [0 записей](evidence/s11/sca.json.gz) для зафиксированного JAR | Результат получен, но новый CSP-JAR отдельно не проверялся |
| SBOM | S11-after: [CycloneDX 1.7, 225 компонентов](evidence/s11/sbom.cdx.json.gz) | Состав S11-образа, не SBOM последнего CSP-образа |
| Образ | S11-after: [0 записей](evidence/s11/image.json.gz), ID и версия БД в [run.txt](evidence/s11/run.txt) | Новый образ имеет другой ID, повторный Trivy здесь не выполнялся |
| DAST | [Текущий прогон](evidence/s12/latest/run-info.json), HTTP/Firefox, F-05/F-06 | Выполнен после S11 на новом образе; F-05 закрыт техническими свидетельствами |

S11 получен готовым коммитом напарника; его исходные before/after сохранены.
В run.txt S11 отдельно указано ограничение: JRE проверен через java -version,
но отсутствует в SBOM Trivy. SCA и image-находки нельзя складывать как независимые CVE.
Для итогового кандидата остаётся получить актуальные CI-отчёты и согласовать их версии/образ.
Новый DAST не заменяет компонентные проверки; S13 в этой работе не выполнялся.
