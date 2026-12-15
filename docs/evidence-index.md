# Индекс свидетельств S13

## Рассматриваемая версия

На коммите [`45c2d28`](https://github.com/Dunckman/OOO-Shmyandeks/commit/45c2d281af1399437fa170e1bf449bc7d74cb78a) из `main`
прошли все 20 интеграционных тестов безопасности и 8 тестов базы данных
([отчёт CI][tests]). Комплект EK3 меняет только документацию, исходники приложения
и файлы сборки совпадают с проверенной версией

В CI собран и проверен образ `sha256:fd694b970a8e1fca88807779fe47997643c432c74d634ccbc1a921dab3376d88` (`linux/amd64`)
([журнал сборки](https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49411315724), [отчёты S11][components])

Стенд локальный, с Docker Compose и учебными аккаунтами `USER` и `STAFF`
([решение о выпуске](release-decision.md), [реестр находок](findings-register.md))

## Ключевые свидетельства

| ID | Что проверялось | Свидетельство | Результат |
| --- | --- | --- | --- |
| E-01 | Вход, права ролей и доступ к своим выдачам (`SR-01`–`SR-03`, `T-01`–`T-03`, `D-01`, `D-04`) | [Настройки доступа](../staff/src/main/kotlin/org/shmyandeks/staff/security/SecurityConfig.kt), [проверка владельца](../staff/src/main/kotlin/org/shmyandeks/staff/service/DefaultLoanService.kt#L74), [тесты доступа](../staff/src/test/kotlin/org/shmyandeks/staff/security/AccessControlTests.kt), [отчёт CI][tests] | Без входа API вернул `401`, для операции сотрудника от `USER` — `403`, для чужой выдачи — `404`, разрешённые запросы прошли |
| E-02 | Выдача и возврат при параллельных запросах, повторе и сбое (`SR-05`–`SR-07`, `T-05`–`T-07`, `D-02`, `D-03`) | [Код](../staff/src/main/kotlin/org/shmyandeks/staff/service/DefaultLoanService.kt), [тесты](../staff/src/test/kotlin/org/shmyandeks/staff/security/LoanSecurityTests.kt), [отчёт CI][tests] | Параллельная выдача дала один успех и `409`, при сбое изменения откатились, повторный возврат не изменил историю |
| E-03 | Хранение паролей и лимит входа (`SR-10`, `SR-11`, `T-10`, `T-11`, `D-05`) | [Тесты входа](../staff/src/test/kotlin/org/shmyandeks/staff/security/AuthenticationTests.kt), [тесты перезапуска](../staff/src/test/kotlin/org/shmyandeks/staff/security/SecurityRestartTests.kt), [отчёт CI][tests] | Подтверждены Argon2id и разные соли, лимит сохраняется после перезапуска |
| E-04 | Анализ Kotlin и поиск секретов в Git (`S09`, `SR-01`, `SR-08`) | [Отчёты CI][security], [разбор F-01](findings-register.md#f-01-что-доступно-без-входа), [разбор F-07](findings-register.md#f-07-gitleaks-и-контрольные-суммы) | Semgrep дал 0 замечаний по общим правилам и 3 `INFO` по публичному доступу, Gitleaks секретов не нашёл |
| E-05 | SCA, CycloneDX SBOM и скан образа (`S11`) | [Отчёты CI][components], [разбор F-02–F-04](findings-register.md#s11-зависимости-и-образ) | В SCA и скане образа 0 находок, в SBOM 225 компонентов |
| E-06 | DAST без входа и под ролями `USER` и `STAFF`, исправление CSP (`S12`, `SR-01`, `SR-02`, `T-01`, `T-02`, `D-01`) | [Область и отчёты DAST](dast.md), [проверка прав и CSP](evidence/s12/checks.json), [разбор F-05 и F-06](findings-register.md#s12-динамическая-проверка) | Подтверждены роли и ожидаемые коды ответов, Swagger вернул `200` с CSP, предупреждение об отсутствии CSP исчезло |

DAST выполнен на коммите `3953776` и образе `sha256:476b090e968cfd703618534e12d881232577bfae543c43b5f77c0faee75497d7`
([версия запуска](evidence/s12/run.txt)). До `45c2d28` изменились скрипты проверок,
а в приложении удалён только комментарий. Политика CSP, зависимости и сборка
совпадают, поэтому результаты применимы к проверенным маршрутам
([сравнение версий](https://github.com/Dunckman/OOO-Shmyandeks/compare/3953776bfd39bc3ebbe6cd7920a7e798d10cfd7d...45c2d281af1399437fa170e1bf449bc7d74cb78a))

## Воспроизведение

Инструкции по запуску и проверкам собраны в [паспорте проекта](../PROJECT.md#воспроизведение-проверок-для-выпуска).
При изменении кода, зависимостей, образа или стенда затронутые проверки повторяются на новой версии

[tests]: https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49411315724/artifacts/16819015695
[security]: https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49411315724/artifacts/16818955701
[components]: https://github.com/Dunckman/OOO-Shmyandeks/actions/runs/49411315724/artifacts/16817917494
