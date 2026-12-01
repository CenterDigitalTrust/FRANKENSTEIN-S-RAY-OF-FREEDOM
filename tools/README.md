# tools

## make_logo_assets.py

Генерирует ресурсы логотипа (задача 29.4, Требование 24.1–24.4) из `лого ,фото и видео/LOGO.jfif`.
Папка с исходником в `.gitignore` и не коммитится; коммитятся только сгенерированные PNG и XML.

Запуск из корня проекта (нужны Python 3 и Pillow, `pip install Pillow`):

```
python tools/make_logo_assets.py
python tools/make_logo_assets.py --source "путь/к/новому/логотипу.jpg"
```

Скрипт перезаписывает:

- `app/src/main/res/mipmap-{mdpi..xxxhdpi}/ic_launcher_foreground.png`, `ic_launcher.png`, `ic_launcher_round.png`;
- `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml`;
- `app/src/main/res/values/ic_launcher_colors.xml` (цвет фона по краю логотипа);
- `ui/src/main/res/drawable-nodpi/companion_logo.png` (512×512).

В PNG попадают только пиксели: EXIF, XMP, C2PA, ICC-профиль и текстовые блоки исходника не переносятся.
Скрипт сам проверяет блоки каждого файла; в сборке то же проверяет `LogoAssetsTest` в `:app`.
