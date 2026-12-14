# Реестр находок и решений

Текущая привязка версий и результатов — [verification.md](verification.md).
В `evidence/s09/latest/`, `evidence/s11/latest/` и `evidence/s12/latest/`
оставлен один последний комплект каждого вида проверки. Старые отчёты удалены
из текущих файлов; обычная история Git сохранена.

## S09. Проверка кода и истории Git

14 декабря 2026 года повторно проверен commit
`845e7e991f9cd5503eb3df36941bee9f69ba3bbd` ветки S12.

| Инструмент | Последний результат | Область |
| --- | --- | --- |
| Semgrep CE 1.175.0 | [0 находок registry, 3 локальных INFO, 0 ошибок](evidence/s09/latest/semgrep-final.json) | 38 файлов `staff/src/main/kotlin` |
| Gitleaks 8.30.1 | [0 находок](evidence/s09/latest/gitleaks-final.json) | 35 коммитов всех полученных refs, включая merge diffs (`--all -m`) |

Версии образов, команды, время, exit code и SHA конфигураций сохранены в
[метаданных Semgrep](evidence/s09/latest/semgrep-final-run.json) и
[Gitleaks](evidence/s09/latest/gitleaks-final-run.json).
Публичный профиль `p/kotlin` сохранён как
[точный снимок правил](evidence/s09/latest/p-kotlin-resolved.yml);
именно этот снимок использован в последнем локальном запуске.
В CI профиль разрешается из registry заново.

### F-01. Что доступно без входа

Все три INFO принадлежат нашему [правилу `review-public-access`](../.semgrep.yml).
Они отмечают три вызова `permitAll()` в цепочке
[SecurityConfig.kt](../staff/src/main/kotlin/org/shmyandeks/staff/security/SecurityConfig.kt#L69).
Semgrep показывает общий старт цепочки на строке 69; концы совпадений — строки 69–71.

| Разрешение | Обоснование |
| --- | --- |
| Внутренняя обработка ошибок | Ответ об ошибке доступен без предварительного входа |
| GET health, CSRF, OpenAPI и Swagger UI | Проверка работы и получение публичной документации/CSRF |
| POST login | Для входа ещё нет сессии |

Вызовы оставлены по проектному решению. [Интеграционные тесты](security-tests.md)
и [контролируемый HTTP-прогон](evidence/s12/latest/http-cases.json) подтверждают:
защищённые операции без входа возвращают 401, доступ студента ограничен,
а выход прекращает доступ. INFO сами по себе не доказывают обход авторизации.

### F-07. Gitleaks принял SHA256 отчётов за API-ключи

При обновлении проверки стандартное правило `generic-api-key` отметило 12 строк
контрольных сумм, включая повторения из старых и merge-коммитов.
[Сверка каждой строки](evidence/s09/latest/gitleaks-checksum-proof.json)
показала: это SHA256 соответствующего публичного артефакта именно в указанном
коммите, 12 из 12 совпали с Git blob. Утечка учётных данных не установлена.

В [.gitleaks.toml](../.gitleaks.toml) сохранены стандартные правила; исключение
добавлено только к `generic-api-key`, одновременно по пути
`docs/evidence/.../sha256.json` и полной строке `"имя-файла.ext": "64 hex"`.
Исключение не распространяется на каталог целиком, другие правила или
произвольные поля с ключами. Перед расширением формата нужна новая проверка.

[Пять реальных контрольных запусков](evidence/s09/latest/allowlist-controls.json)
подтвердили: стандартная конфигурация находит контрольную сумму, новая допускает
её только в manifest, продолжает находить `api_key` и в исходнике, и внутри
manifest, а также сохраняет независимое правило GitHub PAT.
Контрольные значения создавались только во временной файловой системе Docker
и не сохранялись в репозитории. После этого полная проверка истории вернула 0.

### Как повторить S09

Из корня репозитория (Docker, POSIX shell):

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

Semgrep здесь сохраняет все INFO; политика CI по registry использует `--error`,
а локальное правило `permitAll()` запускается отдельно без блокирования.
Gitleaks проверяет полученную историю, а не неотслеживаемые `.env` или будущие коммиты.

## S11. Зависимости и образ

Последний Trivy выполнен 14 декабря 2026 года для того же неизменяемого
образа, который использован в последнем DAST:
`sha256:b940bb160a7cdf23d8eea5c4c031c6409c071bd6eadc195fded59e55f3d7a70a`.
Исходники приложения — `53b4ab40e3d460cf5cb5a515a3aaa3b95f0395dd`.
Поздние изменения документов и сканеров не меняют приложение;
это подтверждено [сравнением](evidence/verification.json).

| Проверка | Последний результат |
| --- | --- |
| Trivy 0.76.2 image (OS + Java) | [0 найденных уязвимостей](evidence/s11/latest/image.json.gz) |
| SCA JAR из этого образа | [0 найденных уязвимостей](evidence/s11/latest/sca.json.gz) |
| CycloneDX 1.7 из того же image.json | [225 компонентов](evidence/s11/latest/sbom.cdx.json.gz) |

JAR извлечён из остановленного контейнера без сети, а не взят из отдельной
локальной Maven-сборки. Его SHA256:
`a6359e48eef95161ecb55dcc76ca153e17aede6d33174c9026a55f4f2b4895b5`.
90 Java-артефактов в image и SCA совпадают по координатам/версиям/purl:
89 библиотек `BOOT-INF/lib` и само приложение. Инвентарь также содержит 134 RPM (из них 3 записи ключей `gpg-pubkey`,
не участвующие в advisory matching);
в SBOM добавлен один компонент операционной системы.
[Сверка пакетов](evidence/s11/latest/package-comparison.json),
[проверка архива и слоёв](evidence/s11/latest/binding-check.json).

Docker ID `b940…` обозначает OCI index, а Trivy `Metadata.ImageID` `8f74…` —
config digest. Это разные уровни одного образа; связь index → manifest → config,
хеши архива и JAR сохранены в [archive-binding.json](evidence/s11/latest/archive-binding.json).
Хеш JAR внутри слоя совпадает с отдельно извлечённым JAR.

### F-02–F-04. Исправления зависимостей из S11

В ранее объединённом S11 напарника уже исправлены находки Tomcat (F-02),
Jackson (F-03) и glibc (F-04): обновлён Spring Boot с 4.1.1 до 4.1.3 и
заменена runtime-база на `eclipse-temurin:21-jre-ubi10-minimal`.
Это изменения S11 из main, а не новые исправления S12.
В актуальных image/SCA отчётах находок нет. Старые before/after-отчёты
заменены одним текущим комплектом; описание причин исправлений сохранено здесь.

### Область и ограничения

- Обе БД обновлены перед запуском; затем image и SCA использовали один
  замороженный комплект (`--skip-db-update`, `--skip-java-db-update`).
  [Версии](evidence/s11/latest/trivy-version.txt),
  [времена и SHA256 БД](evidence/s11/latest/database-metadata.txt),
  [команды и exit codes](evidence/s11/latest/run-info.json).
- SBOM получен `trivy convert` из этого image.json, без отдельного пересканирования
  и ручного добавления компонентов. image и SCA перекрываются по библиотекам;
  их результаты не следует складывать как независимые CVE.
- JRE Temurin `21.0.13.1+2` записан отдельно:
  [java -version](evidence/s11/latest/java-version.txt),
  [release](evidence/s11/latest/jre-release.txt).
  Распакованный JRE не покрыт анализом CVE и не включён в SBOM этого Trivy.
  Нулевой результат нельзя распространять на JRE.
- Проверен runtime-образ приложения. Образы сборщика и тестовой БД не являются
  целями этого запуска; нулевой результат ограничен обнаруженными пакетами и БД.
- Это локальные проверки, не успешный запуск GitHub Actions и не решение S13.

### Как повторить S11

```sh
docker build --platform linux/amd64 -t staff:review staff
bash staff/scripts/scan-image.sh staff:review
bash staff/scripts/scan-jar.sh --image staff:review
```

Отчёты перезаписываются в `staff/target/s11/`, в CI публикуются как
`components-<хеш коммита>`. SCA в CI теперь берёт JAR из собранного образа,
а SBOM формируется из результата image scan. Режим `scan-jar.sh` без аргументов
оставлен для отдельного Maven JAR; в текущем комплекте и CI он не использован.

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

| Класс | Актуальное свидетельство | Применимость |
| --- | --- | --- |
| SAST | [Semgrep](evidence/s09/latest/semgrep-final.json): 0 registry, 3 INFO | Исходники `845e7e9`, включая текущую CSP |
| Поиск секретов | [Gitleaks](evidence/s09/latest/gitleaks-final.json): 0 | Полученная история до `845e7e9`, 35 коммитов; исключение F-07 проверено |
| SCA | [Trivy JAR](evidence/s11/latest/sca.json.gz): 0 | JAR извлечён из того же DAST-образа, SHA256 сохранён |
| SBOM | [CycloneDX](evidence/s11/latest/sbom.cdx.json.gz): 225 | Конвертация актуального image.json |
| Образ | [Trivy image](evidence/s11/latest/image.json.gz): 0 | Тот же image ID `b940…`, фиксированные БД; ограничение JRE указано выше |
| DAST | [ZAP и Firefox](evidence/s12/latest/run-info.json) | Тот же образ и неизменившиеся сценарии; F-05 закрыт |
| Регрессия | [Maven verify](evidence/s12/latest/test-summary.json): 28 | Неизменившиеся исходники приложения и тестов |

Сохранённые DAST/тесты не переименованы в новые прогоны: их исходный commit и
время оставлены в первичных файлах. Поздние изменения касаются документов,
настройки Gitleaks/CI и двух оболочек Trivy, которые не входят в сборку приложения
и не используются DAST. [Привязка версий](verification.md) объясняет применимость.
Публикующий отчёты коммит неизбежно следует за проверенной историей;
его новые файлы дополнительно проверены отдельно, без заявления о будущих коммитах.
S13 в этой работе не выполнялся.
