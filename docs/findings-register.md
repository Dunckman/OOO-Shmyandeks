# Реестр находок и решений

Здесь собраны решения по S09/S11/S12 и ссылки на первичные результаты.
В `evidence/<этап>/latest/` хранится один актуальный комплект. Длинные логи,
служебные дампы и повторные представления результатов не включаются в Git.
Метаданные сокращены из записей настоящих запусков; JSON сканеров не изменены.
Полные журналы сборки и тестов доступны в GitHub Actions.

## S09. Проверка кода и истории Git

Локальный проверенный commit: `845e7e991f9cd5503eb3df36941bee9f69ba3bbd`.
[Метаданные](evidence/s09/latest/run-info.json) содержат время, версии, digest
инструментов, команды, конфигурацию и границы каждой проверки.

| Проверка | Первичный результат | Интерпретация |
| --- | --- | --- |
| Semgrep CE 1.175.0, 38 Kotlin-файлов | [0 registry, 3 локальных INFO](evidence/s09/latest/semgrep-final.json) | F-01 |
| Gitleaks 8.30.1, 35 коммитов всех полученных refs, `--all -m` | [0 находок](evidence/s09/latest/gitleaks-final.json) | С конфигурацией F-07 |

### F-01. Публичные маршруты — обоснованно оставлены

Наше [правило](../.semgrep.yml) отмечает три `permitAll()` в цепочке
[SecurityConfig](../staff/src/main/kotlin/org/shmyandeks/staff/security/SecurityConfig.kt#L69).
Старт совпадений общий (строка 69), концы — строки 69–71:
обработка ошибок; GET health/CSRF/OpenAPI/Swagger; POST login.
Эти операции доступны до входа по назначению. Защищённые маршруты без входа
отвечают 401, студент ограничен своей ролью и выдачами, logout прекращает доступ.
Это подтверждают [тесты](security-tests.md) и [HTTP-прогон](evidence/s12/latest/http-cases.json.gz).
Решение: оставить; отдельный обход авторизации не установлен. Связь: SR-01/02/03.

### F-07. SHA256 приняты за API-ключи — ложное срабатывание

Стандартное правило `generic-api-key` отметило 12 строк контрольных сумм,
включая повторения истории и merge diffs. Каждая была сверена с точными байтами
соответствующего артефакта в указанном Git-коммите: 12 из 12 совпали.
Это контрольные суммы публичных файлов, утечка учётных данных не установлена.

[.gitleaks.toml](../.gitleaks.toml) расширяет стандартные правила. Исключение
ограничено правилом `generic-api-key`, Git-относительным путём
`docs/evidence/.../sha256.json` и полной строкой `"имя-файла.ext": "64 hex"`.
[Пять контрольных запусков](evidence/s09/latest/allowlist-controls.json) подтвердили:
стандартная конфигурация находит checksum; новая допускает его в manifest;
`api_key` продолжает обнаруживаться и в исходнике, и в manifest;
независимое правило GitHub PAT также работает. Контрольные токены не сохранены.
После этого проверка истории вернула 0. Для проверки файлов используйте
`gitleaks dir .` из корня: абсолютный путь иначе меняет представление имени файла.

### Воспроизведение S09

Из корня репозитория, Docker и POSIX shell:

```sh
docker run --rm --network none -v "$PWD:/repo:ro" -w /repo \
  --entrypoint /bin/sh \
  semgrep/semgrep@sha256:b94b53d02fd4a022f9eac4e2af1380f5c3c4c21400e79d3336bdff1d1db5e796 \
  -ec 'git config --global --add safe.directory /repo; semgrep scan -c docs/evidence/s09/latest/p-kotlin-resolved.yml -c .semgrep.yml staff/src/main/kotlin --strict --metrics off --disable-version-check --no-rewrite-rule-ids --json' > semgrep.json

docker run --rm --network none -v "$PWD:/repo:ro" -w /repo \
  --entrypoint /bin/sh \
  zricethezav/gitleaks@sha256:c00b6bd0aeb3071cbcb79009cb16a60dd9e0a7c60e2be9ab65d25e6bc8abbb7f \
  -ec 'git config --global --add safe.directory /repo; gitleaks git /repo --config /repo/.gitleaks.toml --log-opts="--all -m" --redact=100 --no-banner --report-format json --report-path -' > gitleaks.json
```

Сохранён [точный снимок p/kotlin](evidence/s09/latest/p-kotlin-resolved.yml),
использованный локально. В CI профиль загружается заново из registry;
его находки блокируют CI, локальные INFO `permitAll()` — нет.

## S11. Зависимости и образ

14 декабря 2026 года Trivy 0.76.2 проверил образ приложения из commit `53b4ab4`,
использованный также в DAST. [Метаданные](evidence/s11/latest/run-info.json)
связывают исходники, Image ID, config digest, SHA256 извлечённого JAR и команды.

| Проверка | Последний первичный результат |
| --- | --- |
| Образ приложения, OS + Java | [0 найденных уязвимостей](evidence/s11/latest/image.json.gz) |
| SCA JAR из того же образа | [0 найденных уязвимостей](evidence/s11/latest/sca.json.gz) |
| SBOM CycloneDX 1.7 | [225 компонентов](evidence/s11/latest/sbom.cdx.json.gz) |

JAR извлечён из остановленного контейнера этого образа. Image/SCA содержат
одинаковые 90 Java-артефактов: 89 библиотек и приложение. В SBOM также 134 RPM
(131 программный пакет и 3 записи ключей `gpg-pubkey`) и один компонент ОС.
SBOM получен конвертацией этого image.json. Результаты image и SCA перекрываются;
SBOM отражает состав, а не список уязвимостей.

### F-02–F-04. Исправления зависимостей из S11

В S11 напарника уже исправлены находки Tomcat (F-02), Jackson (F-03) и glibc (F-04):
Spring Boot обновлён с 4.1.1 до 4.1.3, runtime-база заменена на
`eclipse-temurin:21-jre-ubi10-minimal`. Это изменения main, объединённые в S12.
В актуальных image/SCA отчётах находок нет. Исходные before/after можно посмотреть
в [истории S11](https://github.com/Dunckman/OOO-Shmyandeks/tree/81526f8/docs/evidence/s11).

Обе БД обновлены перед запуском и затем заморожены для image/SCA.
[Версии и время БД](evidence/s11/latest/trivy-version.txt) сохранены.
[JRE release](evidence/s11/latest/jre-release.txt) фиксирует Temurin 21.0.13.1+2,
но CVE распакованного JRE **не покрыты** этим Trivy и JRE отсутствует в его SBOM.
Проверены обнаруженные runtime-пакеты linux/amd64; build/test images и внутренний
npm-граф Swagger не входят в область. Нулевой отчёт ограничен этой областью и БД.

```sh
docker build --platform linux/amd64 -t staff:review staff
bash staff/scripts/scan-image.sh staff:review
bash staff/scripts/scan-jar.sh --image staff:review
```

Результаты перезаписываются в `staff/target/s11/`, в CI публикуются как
`components-<хеш>`. SCA использует JAR из собранного образа.

## S12. Динамическая проверка

Последний DAST: commit `53b4ab40e3d460cf5cb5a515a3aaa3b95f0395dd`,
Image ID `sha256:b940bb160a7cdf23d8eea5c4c031c6409c071bd6eadc195fded59e55f3d7a70a`.
[Методика, область и покрытие](dast.md), [метаданные запуска](evidence/s12/latest/run-info.json).

| Источник | Первичный результат |
| --- | --- |
| ZAP anonymous | [12 запросов, 3 INFO](evidence/s12/latest/anon-alerts.json) |
| ZAP authenticated | [81 запрос, 6 INFO](evidence/s12/latest/auth-alerts.json) |
| Контролируемый HTTP | [93 запроса](evidence/s12/latest/http-cases.json.gz), [321 успешная проверка](evidence/s12/latest/assertions.json.gz) |
| Firefox | [9 шагов, 30 проверок](evidence/s12/latest/browser-result.json) |

### F-05. CSP Swagger — исправлено и проверено повторно

**Сигнал:** в [исходном ZAP-отчёте](https://github.com/Dunckman/OOO-Shmyandeks/blob/d3e421f/docs/evidence/s12/20261214t182213-13731f/anon-alerts.json) есть `10038-1`, Medium:
Swagger без CSP. Отсутствие заголовка подтверждено; XSS этим не демонстрировалась.
**Изменение:** enforcing CSP в SecurityConfig, свои стили вынесены в CSS;
для фиксированных стилей SVG-логотипа разрешён точный SHA256.
**Retest:** [curl](evidence/s12/latest/confirm-swagger-headers.txt) и S12-003
подтверждают заголовок; в последних ZAP-отчётах нет 10038 и 10055.
Firefox выполняет реальные операции с сессией/CSRF без обычных CSP/JS ошибок;
три контрольные вставки блокируются enforcing CSP.
**Решение:** дефект исправлен в проверенной области. Это не вывод об отсутствии XSS
во всём приложении.

### F-06. Девять INFO ZAP — отдельные дефекты не установлены

`10109` распознал JavaScript Swagger, `10111` — настоящие login-запросы,
`10112` — ответы CSRF с полем token. Это ожидаемые наблюдения механизмов UI,
аутентификации и сессии. High/Medium/Low в последнем прогоне отсутствуют.
Пароли, cookie, CSRF и ключ API в публикуемых данных замаскированы.

## Сводка и применимость

DAST и Trivy проверяют один image `b940…`; Trivy `Metadata.ImageID` `8f74…` —
config digest того же образа, а не иной runtime-образ. SHA256 JAR указан в S11 metadata.
SAST/secret scanning относятся к `845e7e9`; поздние изменения затрагивают документы,
отчёты и оболочки Trivy, а приложение, Dockerfile, POM, тесты и DAST неизменны после `53b4ab4`.
Это проверяется обычным `git diff 53b4ab4 HEAD -- staff`: изменены только две оболочки
`staff/scripts/scan-{image,jar}.sh`, которые не входят в runtime и DAST.
Первичные даты и commits сохранены; сокращение файлов не является новым сканированием.

На head `5fceb3b` [CI прошёл успешно](https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49381456241):
28 тестов без failures/errors/skipped, Docker, image/SBOM/SCA и security.
Semgrep: 0 registry и 3 INFO; Gitleaks: 0 в 37 коммитах, включая проверочный merge.
Артефакты `ci-results`, `security`, `components` связаны с merge commit `3af246d`.
Это отдельный CI-прогон; его image/JAR не объявляются побайтово равными локальному образу.
Новые результаты CI доступны в [PR №7](https://github.com/Dunckman/OOO-Shmyandeks/pull/7).
DAST не заменяет SAST/SCA и наоборот. S13 в этой работе не выполнялся.
