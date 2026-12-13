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

## Документы

- [PROJECT.md](PROJECT.md) — паспорт проекта, текущая реализация и локальный запуск
- [AI_USAGE.md](AI_USAGE.md) — история использования ИИ и проверки результатов
- [CONTRIBUTIONS.md](CONTRIBUTIONS.md) — зафиксированный вклад участников
- [docs/security-requirements.md](docs/security-requirements.md) — требования безопасности и критерии приёмки
- [docs/threat-model.md](docs/threat-model.md) — модель угроз
- [docs/design-decisions.md](docs/design-decisions.md) — проектные решения безопасности и критерии проверок