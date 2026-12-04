# App Android — Fundación Taboada

Proyecto nativo de **Android Studio (Kotlin + WebView)** que envuelve el panel privado `/alumnos` desplegado en Hostinger para generar el `.apk` y mantener la app siempre actualizada automáticamente con cada despliegue web.

## URL configurada

- **Inicio:** `https://lavender-whale-652402.hostingersite.com/alumnos`
- **Dominio base:** `https://lavender-whale-652402.hostingersite.com`
- **Sincronización de avisos:** `https://lavender-whale-652402.hostingersite.com/notificaciones.php`

Si algún día cambias de dominio en Hostinger, edita `APP_BASE_URL`, `APP_START_URL` y `APP_NOTIFICATIONS_URL` en `app/build.gradle.kts` y vuelve a generar el APK.

## Cómo funciona la actualización automática en los celulares

- Cada vez que despliegas cambios en PHP, HTML, CSS, JavaScript o base de datos en Hostinger, **todos los celulares con el APK instalado ven los cambios al abrir la app o deslizar hacia abajo para recargar**, sin necesidad de reinstalar el `.apk`.
- El servidor envía `Cache-Control: no-store` en las páginas HTML y agrega `?v=<filemtime>` a los archivos CSS y JS para evitar caché antiguo en Android WebView.
- Solo necesitas generar y distribuir un nuevo `.apk` si modificas algo nativo dentro de `android/` (ícono de la app, nombre, dominio base o permisos).

## Abrir en Android Studio y generar el `.apk`

1. Abre **Android Studio**.
2. Selecciona **File → Open** y elige la carpeta **`android`** de este repositorio (`Fundacion-Taboada/android`).
3. Espera a que termine **Gradle Sync**.
4. Para generar un APK rápido de pruebas:
   - Ve a **Build → Build Bundle(s) / APK(s) → Build APK(s)**.
   - El archivo se genera en `android/app/build/outputs/apk/debug/app-debug.apk`.
5. Para generar un **APK firmado para instalar en celulares (producción)**:
   - Ve a **Build → Generate Signed App Bundle or APK → APK**.
   - Crea un nuevo keystore (`.jks`) la primera vez y guárdalo en un lugar seguro fuera de Git.
   - Selecciona la variante **`release`** y haz clic en **Create**.
   - El archivo firmado quedará en `android/app/build/outputs/apk/release/app-release.apk`.

## Funcionalidades incluidas en la app

- Carga directa del panel privado `/alumnos` sobre HTTPS.
- Persistencia de cookies y sesiones PHP (login y CSRF).
- Deslizar hacia abajo (*pull-to-refresh*) para forzar recarga sin caché.
- Botón *Atrás* inteligente: cierra primero el modal de detalle del alumno si está abierto, luego navega en el historial y finalmente sale de la app.
- Enlaces `mailto:` y `tel:` del modal abren las apps nativas de correo y llamadas del teléfono.
- Botones directos en la ficha del alumno para enviar correo en Gmail (`aloCorreo`) o mensaje directo en WhatsApp (`aloTelefono`).
- Selector nativo de cámara y galería listo para campos `<input type="file">`.
- Pantalla nativa amigable cuando no hay conexión a internet con botón **Reintentar**.
- Notificaciones en segundo plano (`WorkManager`): aviso de nuevos registros y recordatorio diario desde 3 días antes del cumpleaños de cada alumno.
