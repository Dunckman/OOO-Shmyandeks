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
