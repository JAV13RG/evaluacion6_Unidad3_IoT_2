# Puerta Automática IoT — Android + ESP32

Proyecto de demostración académica en Kotlin, Jetpack Compose y ESP32. La vista **Operador** está preparada para comunicarse por Bluetooth LE con un ESP32 físico usando el firmware incluido. La vista **Administrador** conserva funcionalidades simuladas de la demo (Wi-Fi/HTTPS, ajustes, operadores e historial); no usa backend real.

## 1. Componentes

- ESP32 DevKit V1
- Sensor ultrasónico HC-SR04
- Servomotor SG90
- Protoboard MB-102, jumpers y resistencias de 1 kΩ y 2 kΩ/2,2 kΩ
- Fuente regulada de 5 V para el servo (recomendado 1 A o más)

## 2. Montar y programar el ESP32

Sigue el esquema de `docs/Esquema_ESP32_HC-SR04_SG90.png` y las instrucciones de `docs/CONEXION_FISICA_ESP32.md`. Es importante colocar el divisor de voltaje entre ECHO y GPIO 18: **no conectes ECHO directamente al ESP32**.

Pines usados:

| Componente | ESP32 |
|---|---|
| HC-SR04 TRIG | GPIO 23 |
| HC-SR04 ECHO | GPIO 18, a través del divisor de voltaje |
| HC-SR04 VCC | 5V/VIN |
| HC-SR04 GND | GND |
| SG90 señal | GPIO 19 |
| SG90 rojo | 5 V regulados |
| SG90 marrón/negro | GND común |

1. Instala Arduino IDE 2.x.
2. En Boards Manager instala **esp32 by Espressif Systems**, versión **2.0.17** (el sketch usa la API BLE clásica de esa rama).
3. En Library Manager instala **ESP32Servo**.
4. Abre `docs/PuertaESP32_BLE.ino`.
5. Selecciona **ESP32 Dev Module**, el puerto correcto y sube el programa.
6. Abre Serial Monitor a 115200 baudios. Debes ver lecturas del sensor y el mensaje de inicio BLE.

No alimentes el servo desde 3V3. Se recomienda una fuente externa regulada de 5 V; comparte GND con el ESP32. No unas el positivo de esa fuente externa con 5V/VIN de la placa mientras el ESP32 está conectado por USB.

## 3. Abrir la app en Android Studio

1. Descomprime el ZIP.
2. Abre la carpeta raíz `PuertaAutomaticaAndroid` (la que contiene `settings.gradle.kts`).
3. Usa JDK 17 y espera Gradle Sync; la primera sincronización necesita Internet.
4. Conecta un teléfono Android o usa un dispositivo físico. BLE no funciona en el emulador Android común.
5. Pulsa Run para instalar la app o genera APK mediante **Build > Build Bundle(s)/APK(s) > Build APK(s)**.

## 4. Probar la conexión física

Credenciales:

| Perfil | Usuario | Contraseña |
|---|---|---|
| Administrador | `admin` | `admin123` |
| Operador | `operador` | `operador123` |

1. Activa Bluetooth en el teléfono.
2. Inicia sesión como **Operador**.
3. Pulsa **Buscar y conectar ESP32** y concede los permisos que Android solicite.
4. El teléfono debe encontrar `PuertaESP32`.
5. La app muestra distancia medida por HC-SR04 y estado recibido desde el ESP32.
6. Prueba ABRIR, CERRAR y DETENER con el servo sin carga mecánica.
7. Acerca un objeto a 15 cm o menos y prueba CERRAR: el ESP32 debe rechazar la orden mientras detecta el obstáculo.
8. Sin conexión, pulsa ABRIR/CERRAR/DETENER: los comandos se guardan en la cola (máximo 50) y se envían al reconectar. El contador “Cola de pendientes” muestra cuántos esperan.
9. Para probar la reconexión automática, apaga y enciende el ESP32 (o aléjate del alcance): la app debe mostrar “Reintentando…” y reconectar sin pulsar el botón.

En caso de no encontrar el módulo, revisa que el firmware esté cargado, el Serial Monitor muestre el inicio de BLE, Bluetooth esté activado y los permisos estén concedidos. Android 8–11 puede requerir activar también Ubicación para escanear BLE. El plan de pruebas completo está en `docs/PRUEBAS.md`.

## 5. Estado actual y hoja de ruta

### Lo implementado en esta entrega

- **Operador:** búsqueda BLE, conexión GATT, envío de comandos, notificaciones de estado, distancia HC-SR04.
- **Administrador:** panel simulado (Wi-Fi/HTTPS, configuración, operadores e historial).
- **Compilación:** `./gradlew :app:assembleDebug` genera `app/build/outputs/apk/debug/app-debug.apk`. Las pruebas de protocolo se ejecutan con `./gradlew :app:testDebugUnitTest` (9 casos: AES-256, CRC16 y tramas de referencia). El firmware no se compiló en este entorno (falta el core ESP32); requiere Arduino IDE y pruebas con hardware.

### Funcionalidades

1. **Integridad de datos (implementado):** tramas protegidas con CRC16 (comando y telemetría).
2. **Reconexión automática (implementado):** GATT con `autoConnect` más bucle de escaneo/retry cada 4 s; el ESP32 vuelve a anunciarse tras una desconexión.
3. **Almacenamiento temporal (implementado):** cola persistente de comandos en la app (SharedPreferences, máximo 50) y persistencia de estado/obstáculo/clave en el microcontrolador (NVS); la cola se sincroniza al restablecer la conexión. Ver §8.
4. **Comunicación serial (implementado):** canal BLE como transporte serial (`PuertaESP32`).
5. **Claves encriptadas (implementado):** comandos cifrados con AES-256/ECB + PKCS7. En la app la clave compartida se envuelve con una clave maestra no exportable de Android Keystore (AES/GCM) y se guarda cifrada; en el ESP32 se persiste en NVS. Para la demo la clave se siembra desde una constante (en producción debe provisionarse por dispositivo).

### No implementado

- Backend, registro/autorización criptográfica de operadores, HMAC y protección anti-repetición, sincronización entre móviles, finales de carrera, botón de emergencia, motor/puerta física ni seguridad industrial certificada.

## 6. Protocolo

- **Comando (implementado):** trama `<CIFRADO_HEX>|<CRC16>`. El comando (`OPEN`, `CLOSE`, `STOP`) se cifra con AES-256/ECB y padding PKCS7; el resultado se codifica en hexadecimal y se le agrega el CRC16 de ese hexadecimal. El ESP32 valida el CRC, descifra y ejecuta; si algo falla responde `UNKNOWN_COMMAND`.
- **Estado (implementado):** `STATE=...;DIST=...;OBSTACLE=...;CRC=<valor>`; el CRC se calcula solo sobre el contenido (sin el campo `;CRC=`). La app valida el CRC antes de aplicar los datos.
- **MTU:** la trama cifrada ocupa 37 bytes (32 de hexadecimal + separador + CRC). La app solicita MTU 64 al conectar y el firmware configura MTU local 64 para que quepa en una sola escritura BLE; sin esa negociación el payload ATT por defecto es de 20 bytes.
- **Clave:** AES-256 compartida para la demo; en el ESP32 se persiste en NVS y en la app se protege en reposo con Android Keystore. En producción: provisión segura por dispositivo y clave fuera del APK.

## 7. Seguridad y limitaciones

El perfil BLE de esta evaluación usa cifrado AES-256 a nivel de aplicación sobre el payload y CRC16 para detectar alteraciones. No incluye autenticación criptográfica de operadores, HMAC ni protección anti-repetición, y el emparejamiento BLE es Just Works (el enlace no se cifra). Sirve para demostrar comunicación y control de un servo de maqueta, no para accionar una puerta real ni para presentarlo como sistema de alta seguridad. Nunca pruebes el servo unido a un mecanismo que pueda atrapar dedos o golpear a una persona.

La clave AES-256 de la demo es compartida y se siembra desde una constante para poder emparejar con el firmware. En la app se protege en reposo con una clave maestra AES-256 no exportable de Android Keystore (AES/GCM) y se guarda cifrada en SharedPreferences; en el ESP32 se persiste en NVS. En una versión de producción debe provisionarse por dispositivo y no incluirse en el APK, además de añadir un nonce/contador para evitar repetición de tramas.

## 8. Almacenamiento temporal y capacidad

- **App Android:** cola JSON en SharedPreferences (`puerta_pending`), limitada a **50 comandos** (`PendingCommandStore.MAX_COMMANDS`). Cada comando pesa ~8 bytes más el overhead de JSON, por lo que la cola completa queda muy por debajo de 1 KB. SharedPreferences está pensado para datos pequeños; si se necesitara historial extenso o consultas, conviene Room/DataStore.
- **ESP32:** NVS en el namespace `puerta` para `door_state`, `obstacle`, `door_angle` y `aes_key`. La partición NVS por defecto ronda los 20 KB y las claves deben tener ≤15 caracteres; es suficiente para estado, ángulo y clave, no para un historial. Para logs se usaría LittleFS/SPIFFS o un backend.
- **Sincronización:** la cola se carga al iniciar la app y se drena al conectar, con reintentos espaciados para no saturar la cola GATT. Si se llena, se rechazan comandos nuevos y se informa en el historial de eventos. Si el ESP32 rechaza un cierre por obstáculo, la orden se considera entregada y no se reintenta: prevalece la seguridad física.

## 9. Documentación técnica

- `docs/CONEXION_FISICA_ESP32.md`: cableado, divisor de voltaje, fuente y programación del ESP32.
- `docs/PuertaESP32_BLE.ino`: firmware BLE (servicio, comandos, estado, obstáculo).
- `docs/CONTRATO_INTEGRACION.md`: contrato conceptual entre app, backend y ESP32.
- `docs/MATRIZ_CUMPLIMIENTO.md`: matriz de cumplimiento.
- `docs/PRUEBAS.md`: plan de pruebas con casos positivos, negativos y resultados esperados.
- `docs/HISTORIAS_USUARIO.md`: historias de usuario (formato Connextra).
- `docs/EXPLICACION_LINEA_POR_LINEA.txt`: guía histórica de la primera versión simulada (los números de línea ya no coinciden; ver aviso).
- `app/src/test/java/cl/puerta/automatica/DoorProtocolTest.kt`: 9 pruebas JVM de AES-256, CRC16 y tramas de referencia (`./gradlew :app:testDebugUnitTest`).
