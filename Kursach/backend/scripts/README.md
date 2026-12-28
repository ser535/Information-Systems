# Проверки на PostgreSQL 15

Используйте только отдельные локальные базы с именами lex_test_*. Команды записывают данные. Перед каждой группой создайте новую БД, задайте PGHOST=127.0.0.1, PGPORT, PGDATABASE, PGUSER, PGPASSWORD и соответствующие DB_URL, DB_USER, DB_PASSWORD. Для обычного профиля отключите LICENSE_REQUIRED, оставьте незаданными URL внешних сервисов и SETTINGS_KEY. Для сценариев 1–3 нужны данные через `bash scripts/init-db.sh --fixtures`. Сценарий 4 использует пустую установку.

1. Из backend выполните `RUN_DB_TESTS=true ./gradlew clean bootJar test -PangularDist="$PWD/../frontend/dist/lexflow/browser"` после сборки Angular. Проверяйте число выполненных и пропущенных тестов. Отдельный тест создаёт десять тысяч участников в транзакции с откатом.
2. Запустите общий JAR с SERVER_ADDRESS=127.0.0.1 и SERVER_PORT=4382. Выполните `python3 scripts/http_checks.py`, `python3 scripts/smoke.py`, `python3 scripts/rule_checks.py` и в frontend `npm run test:spring`. Нужен Chrome. Начальные логины для этой БД — admin / admin123, manager1 и manager2 / manager123. Для другого порта передайте API_URL с /api и SPRING_URL без /api.
3. На отдельной базе выполните `python3 scripts/integrations.py`. Нужны psql, OpenSSL, собранный JAR и свободный порт 4386. Скрипт использует локальные имитаторы реестра, лицензии и GigaChat с одноразовыми ключами. Таймаут занимает около 12 секунд.
4. На отдельной пустой базе выполните `bash scripts/init-db.sh` без флагов и `python3 scripts/clean_install.py`. Скрипт запускает JAR на 4387 два раза, проверяя первого администратора и сохранение двух сотрудников после перезапуска.

Для измерений frontend/tests/bench.mjs нужен специально подготовленный стенд на 4385 с доступным для правки делом № 5. Скрипт меняет описание 13 раз. Три прогрева исключаются, сравниваются медианы десяти запросов и размеры сообщений без сжатия.

5. Для проверки первичной онлайн-активации на новой БД без пользователей выполнить bash scripts/init-db.sh и CHECK_SETUP=true python3 scripts/integrations.py. Повторно использовать БД из сценария 3 нельзя.
