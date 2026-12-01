# Contrato de integración - Android, backend y ESP32

Este contrato completa detalles que el informe conceptual no fijaba. Los tres componentes deben implementar los mismos nombres, tipos, UUID y codificación.

## A. Arquitectura híbrida

```text
                  Internet / Wi-Fi con TLS
      Android Administrador  <----HTTPS---->  Backend
                                                 ^  |
                                                 |  | HTTPS saliente
                                                 |  v
                                              ESP32
                                                 ^
                                                 | Bluetooth LE / GATT local
                                      Android Operador
```

El ESP32 inicia las conexiones HTTPS hacia el backend; no se recomienda abrir puertos entrantes del router hacia el controlador. El backend mantiene la última telemetría y una cola de configuración. La app administrador consulta el backend y actualiza configuración. El operador habla directamente con el ESP32 por BLE.

**Accionamiento:** abrir/cerrar/detener solo se acepta por BLE local desde un operador autorizado. El backend debe rechazar cualquier solicitud de accionamiento remoto aunque se intente construir manualmente.

## B. API HTTPS consumida por Android

Todas las rutas requieren `Authorization: Bearer <accessToken>` excepto Login. El servidor debe aplicar RBAC de nuevo en cada endpoint.

### Login

`POST /v1/auth/login`

Petición:

```json
{
  "username": "operador01",
  "password": "contraseña",
  "role": "OPERATOR"
}
```

Respuesta ejemplo:

```json
{
  "accessToken": "token-de-sesion-de-corta-duracion",
  "userId": 7,
  "role": "OPERATOR",
  "displayName": "Operador 01",
  "bleSecretHex": "64-caracteres-hexadecimales-para-32-bytes"
}
```

Para `ADMIN`, `bleSecretHex` puede omitirse. Para `OPERATOR`, el servidor debe emitir el secreto individual de 32 bytes sobre TLS. Ese secreto debe coincidir con el registrado en el ESP32 para el `userId`. El `userId` BLE debe estar entre 0 y 255. No reutilizar un único secreto para todos los operadores. La primera versión considera un teléfono activo por cuenta de operador; para permitir varios teléfonos simultáneos se necesita un contador por dispositivo o una identidad criptográfica por dispositivo.

### Estado y configuración

- `GET /v1/door/status` -> `{"state":"CERRADA","obstacle":false,"fault":null,"updatedAt":"2026-11-16T10:30:00-03:00"}`
- `GET /v1/door/config` -> objeto `DoorConfig`.
- `PUT /v1/door/config` -> recibe y devuelve:

```json
{
  "distanceCm": 80,
  "openSeconds": 8,
  "speedPercent": 70,
  "mode": "AUTOMATICO",
  "maxAttempts": 5,
  "lockSeconds": 60
}
```

Validaciones obligatorias también en ESP32: `distanceCm` 20..200, `openSeconds` 3..30, `speedPercent` 30..100, `mode` AUTOMATICO o MANUAL, `maxAttempts` 3..10, `lockSeconds` 30..300.

- `GET /v1/door/events?limit=15` -> lista de eventos con `id`, `type`, `detail`, `createdAt`, `username`.
- `GET /v1/operators` -> lista con `id`, `alias`, `active`.
- `POST /v1/operators` con `{"alias":"operador02"}` -> crea operador. La credencial individual se entrega con un proceso de provisión seguro; no mostrar claves en el historial.
- `DELETE /v1/operators/{id}` -> revoca el operador en backend y debe sincronizar la revocación al ESP32.

### Endpoints de dispositivo que debe implementar el backend

Estos endpoints son para el ESP32, no para el móvil:

- `POST /v1/device/telemetry` - el ESP32 envía estado, obstrucción, falla y marca de tiempo con una identidad de dispositivo autenticada.
- `POST /v1/device/events` - el ESP32 envía eventos auditables.
- `GET /v1/device/pending-config` - el ESP32 consulta si hay una configuración pendiente.
- `POST /v1/device/config-ack` - el ESP32 confirma la aplicación/rechazo de la configuración.
- `GET /v1/device/operators` o mecanismo equivalente de sincronización segura - credenciales públicas/identificadores y estado de revocación, nunca contraseñas.

El ESP32 debe autenticar el dispositivo por certificado cliente o credencial única protegida. El backend no debe aceptar telemetría de dispositivos no registrados.

## C. Perfil GATT BLE usado por esta aplicación

UUIDs propietarios definidos por este proyecto:

| Atributo | UUID | Propiedades | Formato |
|---|---|---|---|
| Servicio puerta | `7d9a0001-8c6b-4b2d-a8f0-1b2c3d4e5f60` | Servicio primario | - |
| Estado | `7d9a0002-8c6b-4b2d-a8f0-1b2c3d4e5f60` | Notify | JSON UTF-8 |
| Desafío | `7d9a0003-8c6b-4b2d-a8f0-1b2c3d4e5f60` | Read | 16 bytes aleatorios nuevos por comando |
| Comando | `7d9a0004-8c6b-4b2d-a8f0-1b2c3d4e5f60` | Write with response | 22 bytes |
| Configuración | `7d9a0005-8c6b-4b2d-a8f0-1b2c3d4e5f60` | Reservado | No usado por la app móvil actual |
| Operadores | `7d9a0006-8c6b-4b2d-a8f0-1b2c3d4e5f60` | Reservado | Gestionado a través de backend |
| Eventos | `7d9a0007-8c6b-4b2d-a8f0-1b2c3d4e5f60` | Reservado | Consultado por backend |

Estado JSON ejemplo:

```json
{"state":"CERRADA","obstacle":false,"fault":null}
```

Los estados sugeridos son `CERRADA`, `ABRIENDO`, `ABIERTA`, `CERRANDO`, `OBSTRUIDA` y `FALLA`.

### Comando firmado (22 bytes, big-endian)

| Bytes | Longitud | Contenido |
|---|---:|---|
| 0 | 1 | Código: 1 abrir, 2 cerrar, 3 detener |
| 1 | 1 | ID de operador (0..255) |
| 2..5 | 4 | Contador creciente unsigned/signed no negativo, big-endian |
| 6..21 | 16 | primeros 16 bytes de HMAC-SHA256 |

Entrada HMAC, en este orden: `challenge[16] || userId[1] || counter[4 big-endian] || command[1]`.

Clave HMAC: secreto individual de 32 bytes por operador, expresado como 64 caracteres hexadecimales en el login HTTPS. El ESP32 compara la firma en tiempo constante, valida que el desafío no se haya utilizado, exige un contador mayor que el último aceptado, comprueba que el usuario siga autorizado y verifica condiciones físicas de seguridad. Si una validación falla, no acciona y registra el rechazo.

La app solicita MTU 64 y exige un MTU negociado de al menos 25, porque el comando tiene 22 bytes de carga ATT. No asumir que la negociación funcionó: el controlador y el teléfono deben confirmarla.

## D. Seguridad física y comportamiento ante fallos

- Sensor antiobstrucción, finales de carrera y paro de emergencia deben tener prioridad sobre órdenes de la app.
- El cierre debe detenerse o invertir ante obstrucción según la lógica segura del mecanismo.
- La pérdida de BLE, Wi-Fi, backend o teléfono no puede dejar el motor energizado indefinidamente.
- El ESP32 debe mantener control autónomo y pasar a un estado seguro ante falla.
- Revocar un operador invalida su credencial en el controlador; no basta con ocultarlo en la app.
- Aplicar límite de intentos y bloqueo temporal en el ESP32; el cliente Android no es autoridad.
- Usar emparejamiento BLE habilitado físicamente durante una ventana corta. Just Works por sí solo no protege contra intermediario durante el emparejamiento.
- No almacenar claves maestras ni contraseñas en el código fuente. Aplicar protección de NVS, Secure Boot y Flash Encryption cuando el modelo ESP32 lo permita.

## E. Pruebas de aceptación mínimas

1. Administrador puede iniciar sesión fuera del alcance BLE y monitorear a través de HTTPS.
2. Administrador puede actualizar configuración; el ESP32 la valida y el backend muestra la confirmación.
3. No existe endpoint ni pantalla para apertura remota del administrador.
4. Operador autorizado puede escanear y conectar solo al ESP32 con el UUID acordado.
5. Operador puede abrir/cerrar/detener localmente y ambos estados se registran.
6. Operador revocado no puede ejecutar comandos aunque conserve instalada la app.
7. Repetir un comando firmado es rechazado por desafío/contador.
8. Clave errónea o HMAC alterado produce rechazo y evento.
9. El sensor y el botón físico de parada funcionan aunque se cierre la app o se pierda la red.
10. Pruebas de obstrucción y pérdida de energía se realizan con el actuador desacoplado antes de liberar el movimiento real.

---

## F. Perfil de laboratorio para conectar el prototipo físico

Para una comprobación rápida en aula, la versión actualizada de la app y `docs/PuertaESP32_BLE.ino` usan temporalmente el perfil simple documentado en `docs/CONEXION_FISICA_ESP32.md` (UUID que comienzan con `12345678-...`). Este perfil simplificado **sustituye solo para la prueba de laboratorio** el comando firmado de la sección C. Los comandos de texto `OPEN`, `CLOSE` y `STOP` no llevan HMAC ni autenticación de usuario y no deben considerarse seguros ni equivalentes al diseño objetivo de la sección C.

La vista Administrador sigue siendo demostrativa: Wi-Fi/HTTPS, configuración, gestión de operadores y persistencia no están conectados a un backend ni al ESP32 en esta versión. La vista Operador sí usa BLE GATT real con el perfil de laboratorio F.
