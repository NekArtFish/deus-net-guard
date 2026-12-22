# 🛡️ DEUS NET GUARD // NEKART SYSTEMS

Автономная настольная утилита на **Java 21** в тактической киберпанк-эстетике для автоматического обхода DPI-блокировок, замера сетевой задержки и управления прокси-шлюзами.

## ⚡ Ключевые возможности
* **Auto-Bootstrap & GitHub Releases Updater** — автоматическая проверка, скачивание и распаковка актуального ядра DPI-обхода (`Flowseal/zapret-discord-youtube`) при старте с сохранением пользовательских списков (`custom-lists/*.txt`).
* **Smart Strategy Benchmark & Live Switching** — одновременный замер задержки (мс) до **YouTube** и **Discord**, сортировка стратегий в реальном времени по минимальному пингу и мгновенное переключение одним кликом в таблице или системном трее.
* **Telegram MTProto & Local HTTP Gateway (`127.0.0.1:8899`)** — многопоточный бенчмарк публичных узлов на виртуальных потоках Java 21 с автоматическим выбором минимального пинга для Telegram Desktop и локальным шлюзом с авто-ретраями для ботов и API.
* **Deus Ex Tactical Telemetry UI** — кастомный интерфейс на `Java2D / Swing` с живым графиком пропускной способности (`КБ/с`) и пинга (`мс`), сворачиванием в системный трей Windows и упаковкой в нативный `.exe` через `jpackage`.

## 🛠️ Стек технологий
* **Java 21** (Virtual Threads, `java.net.http.HttpClient`, `java.util.zip`)
* **Java2D / Swing / SystemTray** (кастомный рендеринг графиков и тёмная тема)
* **Maven & jpackage** (сборка автономного Windows app-image без внешней JRE)

## 🚀 Сборка и запуск
```bash
mvn clean package
jpackage --type app-image --name DeusNetGuard --input target --main-jar deus-net-guard-1.0-SNAPSHOT.jar --main-class io.nekart.netguard.DeusNetGuardApp
```
*(Для работы драйвера фильтрации пакетов `WinDivert` требуется запуск от имени Администратора).*
