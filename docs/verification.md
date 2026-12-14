# Актуальность проверок ветки S12

Последние результаты относятся к одной версии приложения после объединения S11
и исправления CSP Swagger. Образ приложения не пересобирался ради изменения
документов: Trivy проверил именно образ последнего DAST.

| Проверка | Результат | Первичный комплект |
| --- | --- | --- |
| Maven verify | 28 tests, 0 failures/errors/skipped | [S12 test-summary](evidence/s12/latest/test-summary.json) |
| HTTP через ZAP | 93 запроса, 321 успешная проверка | [S12 assertions](evidence/s12/latest/assertions.json) |
| ZAP passive | 9 INFO, 0 High/Medium/Low | [anonymous](evidence/s12/latest/anon-alerts.json), [auth](evidence/s12/latest/auth-alerts.json) |
| Firefox | 9 шагов, 30 проверок; контрольные инъекции CSP заблокированы | [browser-result](evidence/s12/latest/browser-result.json) |
| Trivy image / JAR | 0 / 0 найденных уязвимостей | [S11 run-info](evidence/s11/latest/run-info.json) |
| SBOM CycloneDX 1.7 | 225 компонентов | [SBOM](evidence/s11/latest/sbom.cdx.json.gz) |
| Semgrep | 0 registry, 3 локальных INFO, 38 файлов | [S09 summary](evidence/s09/latest/final-summary.json) |
| Gitleaks history | 0 находок, 35 коммитов | [Gitleaks metadata](evidence/s09/latest/gitleaks-final-run.json) |

## Связь исходников, образа и результатов

- Приложение, тесты и DAST: commit `53b4ab40e3d460cf5cb5a515a3aaa3b95f0395dd`.
- Последний проверенный операционный commit: `845e7e991f9cd5503eb3df36941bee9f69ba3bbd`.
  На нём выполнены Semgrep и Gitleaks после изменения оболочек Trivy/CI/Gitleaks.
- Runtime image ID:
  `sha256:b940bb160a7cdf23d8eea5c4c031c6409c071bd6eadc195fded59e55f3d7a70a`.
- Trivy image config digest:
  `sha256:8f74fff7dc84f4d1c7eb0826e697c2793ab54283a3f6e4fb2a68ebd221fed938`.
- JAR из этого образа:
  `a6359e48eef95161ecb55dcc76ca153e17aede6d33174c9026a55f4f2b4895b5` (SHA256).

[Машиночитаемое сравнение](evidence/verification.json) содержит SHA256 всех
77 неизменившихся tracked-файлов `staff`, кроме двух изменённых сканирующих
оболочек. У приложения, тестов, Dockerfile, Maven и сценариев DAST нет изменений
между указанными commit. В исходном DAST manifest совпадают 63 файла;
два изменённых `staff/scripts/scan-{image,jar}.sh` перечислены отдельно.
Они не копируются в runtime-образ и не выполняются Maven/DAST/Firefox.

Поэтому повторять 28 тестов и ZAP после одних изменений сканеров/документов
не потребовалось. Их исходные timestamp/commit сохранены. Не утверждается,
что тестовый Maven JAR побайтово совпадает с Docker JAR: SCA проверяет именно
JAR из Docker, и это отдельно доказано связью OCI index → manifest → config →
слой → JAR в [binding-check](evidence/s11/latest/binding-check.json).

Коммит, который публикует эти отчёты и документы, идёт после проверенного anchor.
Проверка Git заканчивается на `845e7e9`; новые файлы дополнительно проверены
Gitleaks в режиме `dir`. Это не утверждение о проверке ещё не существовавшей
истории. Изменения приложения после anchor потребуют оценки и новых запусков.

## Границы выводов

Нулевые Trivy-результаты ограничены обнаруженными пакетами и версиями БД.
90 Java-артефактов image/SCA совпали (89 библиотек и приложение), инвентарь
содержит 134 RPM (из них 3 записи ключей `gpg-pubkey`,
не участвующие в advisory matching); SBOM добавляет компонент ОС. Распакованный Temurin JRE
`21.0.13.1+2` записан отдельно и **не покрыт** CVE-анализом этого Trivy.
Отчёты не доказывают отсутствие уязвимостей во всём продукте.

Команды, версии, время, raw JSON и SHA256 сохранены в соответствующих `latest`.
Старые наборы удалены из текущего дерева без переписывания истории Git.
Общий разбор — [реестр](findings-register.md), методика DAST — [dast.md](dast.md).
GitHub Actions с обновлёнными командами локально целиком не запускался.
Это согласование выполненных проверок S09/S11/S12; S13 не выполнялся.
