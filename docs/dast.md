# Динамическая проверка «Стафф» — S12

## Результат и первичные материалы

14 декабря 2026 года проверен commit `53b4ab40e3d460cf5cb5a515a3aaa3b95f0395dd`
после объединения S11 и исправления CSP. ZAP 2.17.1: 93 HTTP-запроса,
321 успешная проверка, 9 INFO, 0 High/Medium/Low. Firefox 153.8.0 /
geckodriver 0.37.1: 9 шагов и 30 проверок.

В [latest](evidence/s12/latest/) оставлены девять файлов:

| Файл | Назначение |
| --- | --- |
| [run-info.json](evidence/s12/latest/run-info.json) | Исходный commit, Image ID, время, версии, конфигурация, этапы и exit codes |
| [anon-alerts.json](evidence/s12/latest/anon-alerts.json), [auth-alerts.json](evidence/s12/latest/auth-alerts.json) | Первичные оповещения двух фаз ZAP |
| [http-cases.json.gz](evidence/s12/latest/http-cases.json.gz) | Все 93 настоящих запроса и ответа с замаскированными секретами |
| [assertions.json.gz](evidence/s12/latest/assertions.json.gz) | Все 321 проверки и их результаты |
| [result.json](evidence/s12/latest/result.json) | Итог HTTP, успешность фаз и завершение пассивных очередей |
| [browser-result.json](evidence/s12/latest/browser-result.json) | Операции Swagger, CSRF и обычные/контрольные CSP-события |
| [confirm-swagger-headers.txt](evidence/s12/latest/confirm-swagger-headers.txt) | Независимый curl для исправленного заголовка |
| [sha256.json](evidence/s12/latest/sha256.json) | Контрольные суммы сохранённых файлов |

Два JSON сжаты gzip без изменения содержимого; их исходные SHA256 также записаны
в run-info. Оповещения, HTTP, assertions, browser и result не редактировались.
Метаданные сокращены из записанного запуска. Это не новый прогон.
Журналы сборки и тестов доступны в [CI](https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49381456241);
локальный полный Maven-лог, дубли HTTP-истории и служебные дампы не хранятся в Git.

## Стенд и область

[Compose](../staff/dast/compose.yaml) создаёт приложение, PostgreSQL, ZAP и
одноразовые контейнеры подготовки/проверки. Новая внутренняя сеть и том БД,
порты на хост не публикуются. После прогона удаляются только созданные ресурсы.
Фактический app image:
`sha256:b940bb160a7cdf23d8eea5c4c031c6409c071bd6eadc195fded59e55f3d7a70a`.

Цель ZAP — `http://app:8080`, пути `/health`, `/api/v1/*`, `/openapi/*`,
`/swagger-ui/*`; ZAP слушает `zap:8090`. Safe mode, только пассивный in-scope
анализ и управляемые запросы. Active scan, spider и перебор паролей не выполняются.
Редиректы HTTP-клиента запрещены. Обе очереди опустели перед экспортом.

[SeedAccounts.java](../staff/dast/SeedAccounts.java) отказывается менять непустую БД,
создаёт USER A/B и STAFF со случайным паролем и Argon2id приложения.
У каждого актора отдельные cookies: csrf → login → новая JSESSIONID → csrf → me.
ID и роли проверяются по ответам; лимитер и остальные защиты остаются включёнными.
Предметы, выдачи и возвраты создаются настоящим API.

## Воспроизведение

Нужны Git, PowerShell 7+, Docker Linux Engine и Compose v2+. Локальные Python/JDK
не нужны. Из корня репозитория:

```powershell
$s12Evidence = Join-Path $env:TEMP ("staff-s12-" + [guid]::NewGuid().ToString("N"))
pwsh -File ./staff/dast/run.ps1 -EvidenceDirectory $s12Evidence
```

Скрипт собирает app/seed, готовит БД, выполняет ZAP/Firefox/curl и очищает стенд.
Для заранее согласованного локального образа есть `-AppImage <tag-or-ID>`.
Ошибка HTTP, браузера, очереди или очистки делает прогон неуспешным.
Частичный прогон не заменяет успешный `latest`.

Временная папка содержит дополнительные диагностические данные. Для публикации
оставляются только девять перечисленных файлов: HTTP/assertions архивируются gzip,
из run-info сохраняются сведения об объекте, области и успешности запуска,
sha256 пересчитывается для окончательного комплекта (без самого manifest).
Список фиксирует состав публикации, а не запрещает диагностику при сбое.
Полные журналы тестов публикует CI в `ci-results-<хеш>`.

## Исправление CSP и браузер

Цепочка F-05 с [исходным сигналом](https://github.com/Dunckman/OOO-Shmyandeks/blob/d3e421f/docs/evidence/s12/20261214t182213-13731f/anon-alerts.json), решением и retest записана
в [общем реестре](findings-register.md#s12-динамическая-проверка).
В [SecurityConfig](../staff/src/main/kotlin/org/shmyandeks/staff/security/SecurityConfig.kt)
добавлен enforcing CSP; свои inline-стили вынесены в
[staff.css](../staff/src/main/resources/static/swagger-ui/staff.css).
Скрипты и соединения разрешены с self, запрещены объекты, подмена base и frame.
Для фиксированного CSS SVG-логотипа Swagger 5.36.0 разрешён только точный hash
`sha256-RL3ie0nH+Lzz2YNqQN83mnU0J1ot4QL7b99vMdIX99w=`.
При обновлении Swagger hash нужно сверить снова. Нет unsafe-inline/unsafe-eval.

[browser.py](../staff/dast/browser.py) использует Firefox/geckodriver ZAP-образа
и стандартную библиотеку Python. Временное расширение наблюдает события CSP и
HTTP-заголовки, не меняя ответы или enforcement; для cookie/CSRF пишет boolean.
Алиас того же app-контейнера `http://staff.test:8080` избегает HSTS трактовки `.app`.

Через настоящие Try it out / Execute выполнены login → me → items → students →
createItem → createLoan → returnLoan → logout → me(401).
Все 14 операций OpenAPI отрендерены, выполнены восемь различных операций.
Пять изменяющих запросов использовали свежий CSRF и сессию.
При обычной работе нет наблюдавшихся CSP/JS ошибок. Три намеренные вставки
(inline script, foreign script, inline style) блокируются enforcing CSP без эффекта.

## Подтверждённое покрытие

Номера ниже — поле `id` в [HTTP-свидетельствах](evidence/s12/latest/http-cases.json.gz);
условия и результаты дополнительных проверок — [assertions.json.gz](evidence/s12/latest/assertions.json.gz).

| Свойство | Контрольные запросы | Фактический результат | Связь |
| --- | --- | --- | --- |
| Закрытая поверхность без входа | S12-005–012 | Чтения и запись без личности — 401; login без CSRF — 403 | SR-01, T-01, D-01 |
| Настоящая авторизация | S12-013–024, 042–049 | Три login/me — 200 с ожидаемыми ролями; разрешённые чтения — 200 | SR-01/02, D-01 |
| CSRF и смена сессии | S12-026–030 и проверки входа | Отсутствующий, неверный, чужой и pre-login CSRF — 403; свежий — 201, без побочных записей отказов | D-01 |
| Владение выдачами | S12-044–060 | Собственные — 200; чужие active/returned и отсутствующая — одинаковые 404; страницы/фильтры/total B не раскрывают A; STAFF видит обоих | SR-03, T-03, D-01/D-04 |
| Полномочия STAFF | S12-025, 061–068 | USER — 403 с валидным CSRF; отказы не создали карточку, не выдали WORK и не вернули активную выдачу; STAFF — разрешённые операции | SR-02, T-02, D-01 |
| Серверные поля и валидация | S12-072–075, 079–080, 086–088 | Смена номера — 409; серверные поля/некорректные данные — 400; отклонённый возврат оставил ACTIVE | SR-04/08, T-04/T-08, D-04 |
| Выдача, допуск и возврат | S12-069–085 | Без допуска/занятый предмет — 409; разрешённая выдача — 201; возврат — 200; повтор — 409 без перезаписи истории; состояние предмета согласовано | SR-06/07, T-06/T-07, D-02/D-03 |
| Выход | S12-089–093 | Logout — 204; текущая и сохранённая старая cookie больше не дают доступ: 401 | SR-01, D-01 |
| Ошибки и сведения | Все предметные ответы | Нет известного тестового пароля, passwordHash/password_hash, Argon2-строк и проверяемых признаков SQL/стека; это ограниченная проверка ответов | SR-08, T-08, D-04 |


Все 14 операций получили настоящий HTTP-ответ; это не полный перебор параметров.
Соответствие запросов истории ZAP проверено driver перед экспортом.
Структурные узлы с HTTP status 0 не считались запросами.

## Ограничения

Секреты заменены на `<redacted>`; база сессии ZAP не публикуется.
Не выполнялись active scan/fuzzing, TLS, нагрузка, все аварийные ветки и инъекция 500.
Firefox не заменяет другие браузеры; CookieJar не моделирует SameSite.
Конкуренция, rollback, перезапуск, параметры Argon2 и окно лимитера подтверждаются
[интеграционными тестами](security-tests.md). CLI provisioning здесь не тестировалась.
SAST, secret scanning, SCA/SBOM и image scan сведены в
[общем реестре](findings-register.md#сводка-и-применимость).
Результат ограничен проверенной версией и областью. S13 не выполнялся.

Основание: [S12 курса](https://github.com/hse-rbpo-bachelor-2026/course/blob/1bcabc4e4be3e17c983a33b5a2ea8d57350bedc2/seminars/S12/README.md).
