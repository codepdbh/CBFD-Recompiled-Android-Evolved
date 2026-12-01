Necesitas tu propia ROM de **Conker's Bad Fur Day (USA)**. Las APK se pueden instalar encima de la 0.2.16 y requieren Android 11 o posterior y una GPU compatible con Vulkan 1.1. [Guía de instalación](https://github.com/codepdbh/CBFD-Recompiled-Android-Evolved/blob/android-v0.2.17/android/INSTALL.md)

## Descargas

| Archivo | Para qué |
|---|---|
| `ConkerRecompiled-Android-v0.2.17-arm64-v8a.apk` | **Recomendada** para teléfonos de 64 bits. |
| `ConkerRecompiled-Android-v0.2.17-armeabi-v7a.apk` | Alfa experimental para teléfonos de 32 bits, sin mods ni drivers de GPU alternativos. |
| `ConkerRecompiled-Mods-v0.2.17.zip` | Skip Intro, Skip Any Cutscene y Cheats, opcionales en 64 bits. |
| `ConkerRecompiled-Licenses-v0.2.17.zip` | Avisos y licencias del programa y sus dependencias. |

## Cambios desde la 0.2.16

- **Audio.** Se corrigió la música que podía faltar al recargar después de perder. El búfer de Android se ajusta si la salida de audio se queda sin muestras, para reducir los chasquidos.
- **Ajustes de sonido.** Volúmenes separados para música, efectos y voces. El menú de pausa permite elegir entre estéreo, mono y auriculares.
- **Estados de guardado.** Guarda y carga desde el menú de pausa en nueve ranuras. Las copias de partida siguen disponibles.
- **Texturas.** En 64 bits, importa packs `.rtz`, `.htc` o `.hts` desde **Mods → Añadir**. Los packs de GLideN64 se convierten al iniciar el juego por primera vez tras importarlos.
- **Base actualizada.** Incluye las mejoras de cámara, pantalla dividida y mandos del proyecto original. Netplay está desactivado en estas APK. [Cambios de CBFD-Recompiled 0.1.7](https://github.com/sciaschi/CBFD-Recompiled/releases/tag/V0.1.7)

## Validación

Se compilaron las dos APK y se verificó que sus firmas coinciden con las de 0.2.16. Se comprobó el arranque en Windows con los tres mods y se probó la lógica del búfer con una salida de audio simulada. Queda pendiente la prueba en un teléfono.

## SHA-256

```
d3466f0f7bf4bcee29fed7d7827cc71f6eb1b87ed670ebf04a66f4f88804a670  ConkerRecompiled-Android-v0.2.17-arm64-v8a.apk
afae093d167f82a502b53314b7e9235a9f7ada0a365b0aa2e73790d15ef92343  ConkerRecompiled-Android-v0.2.17-armeabi-v7a.apk
64c624bbfd9d3b9bc90109b033dfecdcfabad4932efc1a486145e9b68c46a2b4  ConkerRecompiled-Mods-v0.2.17.zip
f57f1bd9cfe8c02f0e8c069b3979286018f59caae3c6c1171b9546407fcc9c5a  ConkerRecompiled-Licenses-v0.2.17.zip
```
