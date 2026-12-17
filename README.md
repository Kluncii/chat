# SnowLeopard (Paper 1.21.11, Java 21)

## Сборка
`mvn package` -> `target/SnowLeopard-1.0.0.jar`
Без установки Java: залейте папку в репозиторий GitHub, откройте Actions -> build -> артефакт SnowLeopard.

## Установка
1. jar в `plugins/`, перезапустить сервер.
2. Ресурспак: положить ZIP в папку `.minecraft/resourcepacks` (для теста) или выложить по прямой
   ссылке и вписать её в `resource-pack.url` в `plugins/SnowLeopard/config.yml`.
3. Сложность не должна быть peaceful.

## Команды
- `/bossshop` - каталог крафтов
- `/sl spawn` - у ваших ног; `/sl spawn random` - случайные координаты; `/sl spawn point` - в сохранённой точке
- `/sl spawn <x> <y> <z> [мир]` - по координатам
- `/sl setspawn [x y z [мир]]` - сохранить точку (режим fixed)
- `/sl mode <random|fixed|player>` - где спавнить по расписанию
- `/sl remove | reload`
- `/sl give <cold_shard|snow_sword|ice_pickaxe|frost_axe|blizzard_staff> [кол-во]`

## Перегенерация текстур
`python3 gen_pack.py` (нужен Pillow). После этого обновите `resource-pack.sha1`.
