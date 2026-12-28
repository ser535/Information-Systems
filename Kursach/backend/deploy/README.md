# Сборка клиентской поставки

В корне Kursach нужны Node 24, JDK 21, Docker Engine, Buildx, Bash, OpenSSL, unzip и gzip. Команды для сборки на машине поставщика

```bash
(cd frontend && npm ci && npm run build)
export LICENSE_PUBLIC_KEY="$(./license-server/lexlicense public-key)"
cd backend
./gradlew bootJar -PangularDist="$PWD/../frontend/dist/lexflow/browser"
bash deploy/build.sh arm64
bash deploy/build.sh amd64
```

Архивы в deploy/dist содержат образы приложения и PostgreSQL 15, терминальный установщик и инструкцию. Команды выполняют только COPY в целевых Linux-образах. Запуск другой архитектуры требует эмуляции. Обычный compose.yaml в backend служит отдельной конфигурацией для разработки. Сборка поставки берёт из него список SQL для новой базы.

## Лицензирование

Перед сборкой укажите LEXFLOW_ISSUER_DIR с абсолютным путём к хранилищу поставщика. На Mac с готовым меню вместо команды из каталога license-server можно получить открытый ключ через `./LexFlow-Licenses.command public-key` из outputs. В образ включается только открытый ключ поставщика. При смене ключа подписи нужна новая сборка.

На этом Mac сервер должен быть доступен контейнерам по http://host.docker.internal:8787/api/v1/licenses. На отдельном компьютере задайте LICENSE_URL через .env рядом с клиентским compose.yaml и используйте HTTPS. Описание первой активации и переноса есть в [инструкции](client/README.md). Для проверки другой архитектуры под настроенной эмуляцией используйте LEXFLOW_EMULATE=1 и отдельное имя LEXFLOW_PROJECT. Никогда не используйте один том PostgreSQL для двух архитектур.
