# WyT Mihomo

Android-приложение для локального управления конфигурациями Clash / Mihomo.

## Сейчас реализовано

- Импорт YAML/YML через системный выбор файлов.
- Безопасный разбор YAML с запретом дублирующихся ключей.
- Локальное хранение нескольких профилей.
- Выбор, просмотр, отправка и удаление профилей.
- Сводка по секциям proxies, proxy-groups и rules.
- Проверка распространённых ошибок структуры и подсветка строки/столбца ошибки.
- Тёмный интерфейс.

## Mihomo Android core

Нативная интеграция переведена с самодельного gomobile AAR на архитектуру оригинального
[MetaCubeX/ClashMetaForAndroid](https://github.com/MetaCubeX/ClashMetaForAndroid):

- исходный Android core подключён как Git submodule в `vendor/ClashMetaForAndroid`;
- submodule зафиксирован на конкретном upstream commit;
- Go Mihomo собирается штатным Android Gradle plugin проекта, через CGo/NDK и CMake;
- Kotlin использует оригинальные `Clash` / JNI `Bridge` API;
- TUN descriptor передаётся в оригинальный native TUN bridge, вместе с callbacks `VpnService.protect()` и socket UID lookup;
- остановка вызывает оригинальный `Clash.stopTun()`, а не завершает процесс принудительно.

`MihomoVpnService` сохраняет интерфейс WyT и импорт профилей, но использует upstream core.
Уведомление подтверждает только передачу запроса TUN ядру. Оно не доказывает доступность
прокси-серверов или прохождение пользовательского трафика. Для этого нужны сборка,
проверка на устройстве и сетевые тесты.

## Сборка

GitHub Actions и локальная сборка должны инициализировать вложенные submodules:

```bash
git submodule update --init --recursive
gradle :app:assembleAlphaDebug
```

Требуются JDK 21, Android SDK, NDK `29.0.14206865`, CMake и Go 1.24+.

## Лицензия

Нативный Android core перенесён из MetaCubeX/ClashMetaForAndroid, лицензия GPL-3.0.
См. корневой `LICENSE`, `NOTICE` upstream submodule и вложенные лицензии Mihomo.
