# Sky

Документ-сканер для Android. Автор MSS9LN.

Текущая версия — каркас Android-приложения с голубым значком сканера и
разделом «О приложении». Макеты находятся в папке `mockups`, требования
к экрану съёмки, редактору и экспорту описаны в `AGENTS.md`.

## Локальная сборка

Нужны JDK 17 или 21, Gradle 8.10.2, Android SDK 35 и Build Tools 35.0.0.
Перед запуском задайте `ANDROID_HOME`, `SKY_KEYSTORE` и
`SKY_KEY_PASSWORD`. Ключ Sky хранится отдельно от исходников.

```sh
./scripts/build-release
```

Скрипт запускает проверки, собирает APK и сверяет сертификат
с `scripts/signing-certificate.sha256`.
