# Test Avatar

Pantalla de pruebas para mover el avatar: fondo azul, joystick (izquierda) y botón **SALTO** (derecha). Nada más.

## Compilar en GitHub
1. Sube todo el contenido de esta carpeta a un repositorio (rama `main`).
2. Entra a **Actions → Build APK** (se ejecuta solo con cada push, o con *Run workflow*).
3. Al terminar, baja el APK desde **Artifacts → TestAvatar-debug-apk**.

## Compilar en Android Studio
Abrir la carpeta, esperar el sync y pulsar **Run**.

## Ajustes rápidos
Todo está al inicio de `app/src/main/java/com/example/avatartest/GameView.java`
(velocidad, altura del salto, tamaño del avatar, color de fondo, etc.).

Los sprites están en `app/src/main/assets/sprites/` (`idle`, `run_0..4`, `jump_0..4`).
