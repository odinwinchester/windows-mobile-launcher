# Limiar

Launcher Android em Kotlin com uma tela inicial vertical, lista de aplicativos A–Z e seis tipos de Live Tiles. O projeto foi iniciado do zero para a Missão 8. A interface, o ícone e os renderizadores são originais.

## Compilar e testar

Requisitos de desenvolvimento

- JDK 21
- SDK Android 36 e Build Tools 36.0.0
- Android API 29 ou superior para instalar o APK

Configure `ANDROID_HOME` ou `sdk.dir` em `local.properties`.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

O build de depuração fica em `app/build/outputs/apk/debug/app-debug.apk`. Use **Opções → Usar como tela inicial** para solicitar o papel Home ao Android. É possível reverter essa escolha nas configurações do aparelho.

## Documentação

- [Arquitetura](docs/arquitetura.md)
- [Matriz de requisitos, resultados e limitações](docs/verificacao.md)
- [Roteiro de validação no POCO](docs/validacao-poco.md)
