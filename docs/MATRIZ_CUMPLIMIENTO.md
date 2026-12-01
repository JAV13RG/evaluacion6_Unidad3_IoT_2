# Matriz de cumplimiento de la retroalimentación

| Criterio | Implementación en esta entrega | Dependencia / evidencia pendiente |
|---|---|---|
| 2.1.1.1 Login con credenciales | Pantalla de acceso con usuario, contraseña y selección de rol. En esta entrega la validación es local de demostración (`admin/admin123`, `operador/operador123`). | Implementar el backend HTTPS que autentique, devuelva token/rol y aplique bloqueo de intentos. |
| 2.1.1.2 Monitoreo y Activador con Material Design | Pantalla de monitoreo/configuración para administrador y pantalla de activación BLE para operador, construidas con Jetpack Compose y Material 3. | Capturas desde dos teléfonos reales y validación de estados contra el ESP32. |
| UML y Connextra | Diagrama de casos de uso gráfico y 15 historias de usuario en formato Connextra. | Incluirlos en la versión final del informe académico. |
| 2.1.2.3 Conectividad híbrida | Wi-Fi/HTTPS simulados en el panel administrador; BLE GATT local real para operador y comandos de apertura/cierre/detención. | Desplegar la API y adaptar el firmware ESP32 al contrato y UUID definidos. |
| 2.1.2.4 Solución efectiva | El administrador puede consultar y gestionar configuración sin estar junto a la puerta. El accionamiento físico permanece local y no se expone por Internet. | Demostrar monitoreo fuera del alcance BLE y cambios de configuración aplicados por el ESP32. |
| 2.1.3.5 Seguridad IoT / OT | AES-256/ECB con PKCS7 y CRC16 sobre el payload BLE; clave compartida protegida en reposo con Android Keystore (AES/GCM) y persistida en NVS del ESP32; HTTPS, roles y separación de seguridad física en el diseño. Las tramas y el CRC están cubiertos por 9 pruebas unitarias (`./gradlew :app:testDebugUnitTest`). | Provisionar claves por dispositivo y no incluirlas en el APK; añadir HMAC-SHA256, desafío de un uso, contador persistente y protección anti-repetición. Revisar firmware, políticas de backend, emparejamiento cifrado y controles físicos. No es una certificación ISO/IEC. |
| 2.1.4.8 Estabilidad y eficiencia | Reconexión automática con `autoConnect` + bucle de escaneo/retry; cola persistente de comandos con reintentos espaciados; permisos por versión Android, telemetría BLE y manejo de errores. | Ejecutar las pruebas de aceptación de `docs/PRUEBAS.md` y registrar resultados reales con hardware. |

## Pruebas a registrar antes de afirmar que cumple completamente

- [ ] Admin inicia sesión y consulta estado desde fuera del alcance Bluetooth.
- [ ] Admin cambia un parámetro; ESP32 recibe, valida y confirma el cambio.
- [ ] El sistema rechaza intentos de apertura remota del administrador.
- [ ] Operador autorizado encuentra el ESP32 por BLE y abre/cierra/detiene localmente.
- [ ] Segundo Android recibe cambios de estado publicados por el controlador/backend.
- [ ] Operador revocado no puede accionar la puerta.
- [ ] Se rechaza un comando repetido, una firma alterada y un desafío vencido.
- [ ] Se ejecutan pruebas de obstrucción, paro de emergencia y pérdida de conexión sin poner en riesgo a una persona.
- [ ] La app reconecta automáticamente tras apagar/encender el ESP32 o alejarse del alcance.
- [ ] La cola de comandos sobrevive al cierre de la app y se sincroniza al reconectar.
- [ ] Se rechaza una trama con CRC alterado y un comando cifrado con clave incorrecta.
- [ ] Se verifica el MTU negociado (64) y que la trama cifrada de 37 bytes se escribe completa.
- [ ] Se prueba Android 11 o anterior y Android 12 o superior, incluyendo permisos denegados.

**Estado real de esta entrega:** APK debug compilado correctamente con `./gradlew :app:assembleDebug` (`app/build/outputs/apk/debug/app-debug.apk`) y 9 pruebas unitarias de protocolo en verde con `./gradlew :app:testDebugUnitTest`. El firmware ESP32 y las pruebas con hardware siguen pendientes porque el entorno no dispone del core ESP32 ni del montaje físico. El plan detallado de pruebas está en `docs/PRUEBAS.md`.
