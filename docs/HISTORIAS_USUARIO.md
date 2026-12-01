# Historias de usuario - formato Connextra

## Administrador

1. Como **administrador**, quiero iniciar sesión con mis credenciales para acceder únicamente a las funciones autorizadas para mi rol.
2. Como **administrador**, quiero monitorear el estado de la puerta por Wi-Fi para conocer su condición aunque no esté físicamente cerca.
3. Como **administrador**, quiero recibir alertas de obstrucción, falla y pérdida de comunicación para actuar oportunamente.
4. Como **administrador**, quiero consultar el historial de aperturas, cierres e intentos rechazados para auditar el uso del sistema.
5. Como **administrador**, quiero ajustar distancia de detección, tiempo de apertura, velocidad y modo de operación para adaptar el funcionamiento a la instalación.
6. Como **administrador**, quiero crear y revocar operadores para mantener el acceso limitado a personas autorizadas.
7. Como **administrador**, quiero que la aplicación no permita abrir o cerrar remotamente la puerta para evitar accionamientos físicos desde una conexión externa.

## Operador

8. Como **operador**, quiero iniciar sesión con mis credenciales para que el controlador reconozca mi identidad y permisos.
9. Como **operador**, quiero buscar y conectar la puerta mediante Bluetooth LE para operar solo cuando estoy en sus inmediaciones.
10. Como **operador**, quiero abrir la puerta desde la aplicación para permitir el ingreso autorizado.
11. Como **operador**, quiero cerrar la puerta desde la aplicación para dejar el acceso en su estado normal cuando sea seguro hacerlo.
12. Como **operador**, quiero detener el movimiento de la puerta desde la aplicación para responder ante una situación inesperada.
13. Como **operador**, quiero ver el estado de la puerta y las alertas de obstrucción para conocer el resultado de mis acciones.

## Controlador ESP32 / sistema

14. Como **sistema**, quiero validar cada comando con un desafío de un solo uso, contador y HMAC para rechazar mensajes falsificados o repetidos.
15. Como **sistema**, quiero mantener sensores, parada de emergencia y lógica antiatrapamiento en el ESP32 para conservar la seguridad aunque se pierda la conexión inalámbrica.
