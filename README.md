# Dielink — магазин Android-приложений

Поиск, установка и публикация своих APK. Сервер на Python (без зависимостей, база SQLite) и приложение для Android 8.0+.

## 1. Запуск сервера
    python3 server/server.py
В консоли появится ключ загрузки (он же в server/data/token.txt).
Настройки через переменные окружения: PORT, DIELINK_TOKEN, DIELINK_DATA.

## 2. Сборка приложения
Android Studio: Open → папка `android` → Run (или Build → Build APK).
Без Android Studio: загрузите проект в репозиторий GitHub, откройте Actions → APK
и скачайте артефакт dielink-apk.

## 3. Подключение
В приложении нажмите «Настройки»:
- адрес: эмулятор — http://10.0.2.2:8000; телефон в той же Wi-Fi сети — http://IP_компьютера:8000
- ключ загрузки: из консоли сервера (нужен только для публикации)

## API
- GET /api/apps?q=текст — список и поиск
- GET /api/apps/{id}/download — скачать APK
- POST /api/apps?name=&version=&author=&description= — тело запроса: APK, заголовок X-Token

- DELETE /api/apps/{id} — удалить приложение, заголовок X-Token

## Тесты
    cd server && python3 -m unittest -v

## Перед публикацией в интернете
Сейчас это версия для домашней сети. Для открытого доступа нужны HTTPS (например, через Caddy
или nginx) и отключение usesCleartextTraffic, учётные записи вместо общего ключа,
удаление и модерация приложений, антивирусная проверка и ограничение частоты запросов.
