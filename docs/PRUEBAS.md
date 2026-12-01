# Plan de pruebas — Puerta Automática IoT (Android + ESP32)

Este documento concentra las pruebas para validar las 9 condiciones de la evaluación. Está pensado para ejecutarse con hardware real y registrar evidencia (capturas, Monitor Serial y resultados).

> **Estado:** APK debug compilado correctamente con `./gradlew :app:assembleDebug` (`app/build/outputs/apk/debug/app-debug.apk`) y 9 pruebas unitarias de protocolo en verde con `./gradlew :app:testDebugUnitTest`. El firmware ESP32 y las pruebas con hardware siguen pendientes porque el entorno no dispone del core ESP32 ni del montaje físico.

## 1. Preparación

1. Montar el circuito según `docs/CONEXION_FISICA_ESP32.md` (divisor de voltaje en ECHO, servo con fuente de 5 V y GND común).
2. Arduino IDE 2.x con core **esp32 by Espressif 2.0.17** y librería **ESP32Servo**.
3. Subir `docs/PuertaESP32_BLE.ino` y abrir el Monitor Serial a **115200**.
4. Abrir la app en Android Studio (JDK 17), compilar e instalar en un teléfono físico con BLE.
5. Tener a mano **nRF Connect** para las pruebas negativas de protocolo.

## 2. Pruebas automatizadas de protocolo

Antes de las pruebas con hardware se ejecutan las pruebas de JVM, que validan el cifrado y el CRC sin teléfono ni ESP32:

```bash
./gradlew :app:testDebugUnitTest
```

`app/src/test/java/cl/puerta/automatica/DoorProtocolTest.kt` contiene 9 casos: tamaño de la clave demo, tramas de `OPEN`, `CLOSE` y `STOP`, CRC del estado de ejemplo, detección de trama alterada, conversión hexadecimal y validación de argumentos. Resultado esperado: `tests="9" failures="0" errors="0"` en `app/build/test-results/testDebugUnitTest/`.

## 3. Casos de prueba con hardware

| ID | Caso | Procedimiento | Resultado esperado | Evidencia |
|---|---|---|---|---|
| P01 | Compilar y subir firmware | Compilar el `.ino` y subirlo al ESP32 | Compila sin errores; el Monitor Serial muestra el inicio BLE y lecturas del sensor | Log de compilación + Monitor Serial |
| P02 | Compilar e instalar app | Build APK / Run en teléfono físico | Instala y abre sin crashes | Captura de pantalla |
| P03 | Conexión BLE | Login Operador (`operador`/`operador123`) → Buscar y conectar | Encuentra `PuertaESP32`; mensaje “Conectado… Recibiendo sensor.” | Captura + Monitor Serial |
| P04 | Telemetría | Mover un objeto frente al HC-SR04 | La distancia y el estado de obstáculo cambian en la app | Captura |
| P05 | Abrir | Pulsar ABRIR | Servo a 90°; estado `ABIERTA`; Serial: `Comando BLE recibido: OPEN` | Video/captura + Serial |
| P06 | Cerrar | Pulsar CERRAR sin obstáculo | Servo a 0°; estado `CERRADA`; Serial: `CLOSE` | Video/captura + Serial |
| P07 | Detener | Pulsar DETENER | Estado `DETENIDA`; el servo mantiene posición; Serial: `STOP` | Captura + Serial |
| P08 | Obstáculo | Acercar objeto a ≤15 cm y pulsar CERRAR | Estado `CIERRE BLOQUEADO`; el servo no cierra; Serial: `Cierre bloqueado: obstaculo detectado` | Video + Serial |
| P09 | Trama válida externa | Con nRF Connect escribir `D2D04F7934B984CF53047AEB52C75474\|FF59` en la característica de comando | Abre la puerta; Serial: `Comando BLE recibido: OPEN` | Captura nRF Connect + Serial |
| P10 | CRC alterado | Escribir `D2D04F7934B984CF53047AEB52C75474\|0000` | Serial: `Comando rechazado: CRC invalido`; estado `UNKNOWN_COMMAND` | Captura + Serial |
| P11 | Clave incorrecta | Escribir `123012192191EE709CC7ECFE8F8373D3\|59E4` (CRC válido, cifrado con otra clave) | Serial: `Comando rechazado: descifrado invalido`; estado `UNKNOWN_COMMAND` | Captura + Serial |
| P12 | Persistencia NVS | Abrir la puerta, apagar/encender el ESP32 y reconectar | El estado persistido se recupera; el servo arranca coherente con `OPEN`/`CLOSED` | Monitor Serial + observación |
| P13 | Reconexión automática | Conectado, apagar el ESP32 (o alejarse) y volver a encenderlo/acercarse | La app muestra “Reintentando…” y reconecta sin pulsar el botón | Captura + Serial |
| P14 | Cola persistente | Desconectar, pulsar ABRIR/CERRAR/DETENER, cerrar y reabrir la app | Los comandos siguen en la cola; el contador “Cola de pendientes” los muestra | Captura |
| P15 | Sincronización de cola | Con comandos pendientes, conectar con el ESP32 | La cola se drena con espaciado; el historial indica cuántos se sincronizaron | Captura + Serial |
| P16 | MTU | Conectar con nRF Connect y revisar el MTU negociado | MTU 64; la trama de 37 bytes se escribe completa | Captura nRF Connect |
| P17 | Permisos denegados | Android 12+: denegar permisos Bluetooth y volver a intentar | La app informa que faltan permisos; no crashea | Captura |
| P18 | Coherencia tras reinicio | Con estado `OPEN`, reiniciar el ESP32 | El servo arranca en 90° y el estado inicial refleja `OPEN` | Observación + Serial |

## 4. Tramas de referencia

Clave demo AES-256 (hex, 32 bytes):

```
603DEB1015CA71BE2B73AEF0857D77811F352C073B6108D72D9810A30914DFF4
```

| Comando | Trama `<CIFRADO_HEX>\|<CRC16>` |
|---|---|
| `OPEN` | `D2D04F7934B984CF53047AEB52C75474\|FF59` |
| `CLOSE` | `DC1D25359491BC44AC753575129D7EB3\|393D` |
| `STOP` | `653EF60BF31B282C769C4DB5FD22CBB7\|414D` |
| `OPEN` con clave incorrecta | `123012192191EE709CC7ECFE8F8373D3\|59E4` |

Estado de ejemplo (CRC sobre el contenido, sin `;CRC=`):

```
STATE=CLOSED;DIST=NO_ECHO;OBSTACLE=0;CRC=510F
```

## 5. Registro de resultados

Completar durante la ejecución:

| ID | Fecha | Dispositivo / Android | Resultado | Observaciones |
|---|---|---|---|---|
| P01 | | ESP32 DevKit | | |
| P02 | | | | |
| P03 | | | | |
| P04 | | | | |
| P05 | | | | |
| P06 | | | | |
| P07 | | | | |
| P08 | | | | |
| P09 | | | | |
| P10 | | | | |
| P11 | | | | |
| P12 | | | | |
| P13 | | | | |
| P14 | | | | |
| P15 | | | | |
| P16 | | | | |
| P17 | | | | |
| P18 | | | | |

## 6. Criterios de aceptación

- Las 9 pruebas automatizadas de `DoorProtocolTest` pasan sin fallos.
- P01–P08 y P12–P16 en estado **OK**.
- P09–P11 demuestran que el sistema rechaza tramas inválidas y claves incorrectas.
- La app no se cierra ante permisos denegados, notificaciones truncadas o desconexiones.
- La cola de pendientes sobrevive al cierre de la app y se sincroniza al reconectar.

## 7. Limitaciones conocidas

- El emparejamiento BLE es **Just Works**: el enlace no se cifra; el cifrado AES-256 es a nivel de aplicación.
- La clave demo es compartida y se siembra desde una constante para poder emparejar con el firmware; en producción debe provisionarse por dispositivo.
- No hay HMAC, nonce ni contador anti-repetición: una trama válida podría reenviarse.
- La reconexión automática puede verse limitada por las políticas de ahorro de energía/background de Android.
- NVS se usa para estado y clave, no para historiales extensos (para eso se requeriría LittleFS/SPIFFS o backend).
