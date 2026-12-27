# Crafty

Остановите сервер. Для обновления используйте новый каталог по MIGRATION.md. Рабочим каталогом команды запуска должен быть корень экземпляра сервера с server.properties. Передайте точное имя серверного JAR и используйте установленное окружение Python с зависимостями bootstrap.

    python bootstrap/setup.py paper.jar --world archipelago --world-container . --run

Параметры памяти Java можно передать через JAVA_TOOL_OPTIONS. Обеспечьте доступ к файлам и принятую владельцем сервера EULA. Если панель разрешает только Java, выполните setup.py без --run до первого запуска, затем запустите тот же JAR с теми же путями. Повторяйте проверку перед каждым стартом. Не добавляйте generator в bukkit.yml. См. [свойства Paper](https://docs.papermc.io/paper/reference/server-properties/).

## Проверка нового сервера

В server.properties для профиля без посторонних паков должны быть указаны следующие значения.

    level-name=archipelago
    level-type=minecraft:normal
    initial-enabled-packs=vanilla,file/tectonic.zip,file/geophilic.zip,file/structory.zip
    initial-disabled-packs=

В новом океане setup.py создаёт пустой файл archipelago/.arch-ocean до первого запуска. Сохраняйте его вместе с реестром и coasts. Не добавляйте маркер к уже созданному миру.

Основное сохранение содержит `archipelago/.arch-profile` и три архива в `archipelago/datapacks/`. Копия профиля находится в `plugins/Archipelago/worldgen.lock.json`. Убедитесь, что world.name в config.yml совпадает с level-name.

После запуска проверьте `datapack list enabled`, `arch worldgen verify` и `arch starter info`. В журнале ожидаются Nether VANILLA, три строки ACTIVE и Compatibility VERIFIED. Для нового каталога островов используйте [инструкцию](OPERATIONS.md).

## Существующие миры

Списки initial-* не меняют генерацию уже записанных чанков. Если первый запуск произошёл с отключёнными паками, в остановленном экземпляре проверьте `python bootstrap/setup.py paper.jar --world archipelago --inspect`. Подставьте имя фактического мира. Не меняйте маркер профиля и содержимое level.dat вручную. Для мира со старым Адом или без обязательных паков используйте отдельную установку по MIGRATION.md.
