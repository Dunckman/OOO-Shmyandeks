# Стафф

«Стафф» — учебный сервис выдачи и возврата конкретных экземпляров инвентаря.
Команда проекта — ООО «Шмяндекс».

Стек: Kotlin/JVM, Spring Boot, Spring Security, Spring Data JPA,
Hibernate, PostgreSQL, Liquibase и OpenAPI Generator.

## Текущее состояние

Реализовано функциональное ядро локального HTTP API:

- вход, выход и получение текущего пользователя;
- каталог предметов и управление карточками сотрудником;
- получение сотрудником списка учебных аккаунтов студентов;
- оформление выдачи и возврата;
- чтение собственных выдач студентом и всех выдач сотрудником;
- локальное создание аккаунтов с Argon2id и ограничение попыток входа.

Для ручной работы с API встроена Swagger UI.
Отдельный пользовательский frontend не разрабатывается.

## Локальный запуск

Нужен Docker Compose. Если файла `staff/.env` ещё нет, создайте его
по образцу `staff/.env.example` и задайте пароль в `DB_PASSWORD`.

Запустите Docker и откройте терминал в корне репозитория.

```sh
cd staff
docker compose up --build --wait
```

[Swagger UI](http://127.0.0.1:8080/swagger-ui/index.html) и
[проверка работы API](http://127.0.0.1:8080/health) доступны после запуска.

## Сборка и тесты

Для тестов нужны JDK 21 и запущенный Docker. Запустите сборку из папки `staff`

```sh
./mvnw clean verify
```

Для тестов PostgreSQL запускается автоматически без отдельного запуска Compose
и файла `.env`, а при успешной сборке Maven выводит `BUILD SUCCESS`

## CI

[GitHub Actions](https://github.com/Dunckman/OOO-Shmyandeks/actions) запускает
[сборку и тесты](.github/workflows/ci.yml) при открытии и обновлении pull request,
а также при каждом push в `main`, включая слияние. Если тесты прошли, Docker собирает
образ `staff:<хеш коммита>` и выводит его ID в журнале шага `docker build`.

Отчеты тестов можно скачать в разделе **Artifacts** из архива
`ci-results-<хеш коммита>`, в том числе при падении тестов. Отчеты статического анализатора
Semgrep и поисковика секретов Gitleaks попадают в артефакты -> `security-<хеш коммита>`. При невыполнения правил
ci падает с ошибкой, кроме проверки на permitAll, она носит лишь информативный характер

[Результаты проверок S09 и разбор замечаний](docs/findings-register.md)

Архив `components-<хеш коммита>` содержит SBOM CycloneDX и отчеты по зависимостям
и образу. [Локальный запуск S11](docs/findings-register.md#s11-зависимости-и-образ).

[Динамическая проверка S12](docs/dast.md)

## Документы

- [PROJECT.md](PROJECT.md) — паспорт проекта, текущая реализация и локальный запуск
- [AI_USAGE.md](AI_USAGE.md) — история использования ИИ и проверки результатов
- [CONTRIBUTIONS.md](CONTRIBUTIONS.md) — зафиксированный вклад участников
- [docs/security-requirements.md](docs/security-requirements.md) — требования безопасности и критерии приёмки
- [docs/threat-model.md](docs/threat-model.md) — модель угроз
- [docs/design-decisions.md](docs/design-decisions.md) — проектные решения безопасности и критерии проверок
- [docs/security-tests.md](docs/security-tests.md) — сценарии и результаты интеграционных тестов безопасности
- [docs/evidence-index.md](docs/evidence-index.md) — проверенная версия и отчёты
- [docs/release-decision.md](docs/release-decision.md) — условия допуска и решение о выпуске
