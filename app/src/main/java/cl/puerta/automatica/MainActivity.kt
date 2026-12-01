package cl.puerta.automatica

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private val Verde = Color(0xFF176B5B)
private val Fondo = Color(0xFFF3F6F5)
private val Gris = Color(0xFF66736F)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Verde, background = Fondo, surface = Color.White)) {
                DemoPuertaApp()
            }
        }
    }
}

@Composable
private fun DemoPuertaApp() {
    val context = LocalContext.current
    var rol by remember { mutableStateOf("ADMIN") }
    var usuario by remember { mutableStateOf("") }
    var clave by remember { mutableStateOf("") }
    var sesion by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var estado by remember { mutableStateOf("CERRADA") }
    var conectado by remember { mutableStateOf(false) }
    var mensajeBle by remember { mutableStateOf("Desconectado") }
    var obstaculo by remember { mutableStateOf(false) }
    var distanciaSensor by remember { mutableStateOf("Sin lectura") }
    var distancia by remember { mutableFloatStateOf(80f) }
    var segundos by remember { mutableFloatStateOf(8f) }
    var velocidad by remember { mutableFloatStateOf(70f) }
    var automatico by remember { mutableStateOf(true) }
    var alias by remember { mutableStateOf("") }
    val operadores = remember { mutableStateListOf("operador01", "operador02") }
    val pendingStore = remember { PendingCommandStore(context) }
    val pendientes = remember { pendingStore.load().toMutableStateList() }
    val eventos = remember { mutableStateListOf("Sistema iniciado · ${horaActual()}", "Puerta cerrada · ${horaActual()}") }

    val bleClient = remember {
        BleDoorClient(
            context = context,
            onConnectionChanged = { isConnected, message ->
                conectado = isConnected
                mensajeBle = message
                if (isConnected) {
                    eventos.add(0, "Bluetooth LE conectado a PuertaESP32 · ${horaActual()}")
                }
            },
            onStatusReceived = { rawStatus ->
                val crcField = rawStatus.substringAfterLast(";CRC=")
                val content = rawStatus.substringBefore(";CRC=")
                val crcValid = crcField.isNotBlank() && BleDoorClient.crc16(content) == crcField.toIntOrNull(16)
                val fields = rawStatus.split(';').mapNotNull { part ->
                    val separator = part.indexOf('=')
                    if (separator > 0) part.substring(0, separator) to part.substring(separator + 1) else null
                }.toMap()
                if (crcValid) {
                    when (fields["STATE"]) {
                        "OPEN" -> estado = "ABIERTA"
                        "CLOSED" -> estado = "CERRADA"
                        "STOPPED" -> estado = "DETENIDA"
                        "BLOCKED" -> estado = "CIERRE BLOQUEADO"
                        "UNKNOWN_COMMAND" -> estado = "COMANDO DESCONOCIDO"
                    }
                    obstaculo = fields["OBSTACLE"] == "1"
                    distanciaSensor = fields["DIST"]?.let { if (it == "NO_ECHO") "Sin eco" else "$it cm" } ?: "Sin lectura"
                }
            }
        )
    }

    DisposableEffect(bleClient) {
        onDispose { bleClient.disconnect(closeOnly = true) }
    }

    // Sincroniza la cola persistente al recuperar la conexión, con reintentos y espaciado
    // entre escrituras para no saturar la cola GATT de Android.
    LaunchedEffect(conectado, pendientes.isNotEmpty()) {
        if (!conectado) return@LaunchedEffect
        var fallos = 0
        var enviados = 0
        while (pendientes.isNotEmpty() && fallos < 10) {
            val cmd = pendientes.first()
            if (bleClient.send(cmd)) {
                pendientes.removeAt(0)
                pendingStore.save(pendientes)
                enviados++
                fallos = 0
                if (pendientes.isEmpty()) {
                    eventos.add(0, "Cola sincronizada: $enviados comando(s) enviados · ${horaActual()}")
                }
                delay(150)
            } else {
                fallos++
                delay(500)
            }
        }
        if (pendientes.isNotEmpty()) {
            eventos.add(0, "Quedan ${pendientes.size} comando(s) en cola; se reintentará al reconectar · ${horaActual()}")
        }
    }

    val blePermissions = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT)
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            bleClient.connect()
        } else {
            mensajeBle = "Faltan permisos Bluetooth/ubicación para buscar el ESP32."
        }
    }
    fun buscarEsp32() {
        val granted = blePermissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        if (granted) bleClient.connect() else permissionLauncher.launch(blePermissions)
    }

    if (!sesion) {
        LoginDemo(
            rol = rol, onRol = { rol = it }, usuario = usuario, onUsuario = { usuario = it },
            clave = clave, onClave = { clave = it }, error = error,
            onIngresar = {
                val valido = if (rol == "ADMIN") usuario == "admin" && clave == "admin123"
                             else usuario == "operador" && clave == "operador123"
                if (valido) { sesion = true; error = "" }
                else error = "Credenciales incorrectas. Revisa los datos de demostración."
            }
        )
    } else if (rol == "ADMIN") {
        AdminDemo(
            estado, obstaculo, distancia, { distancia = it }, segundos, { segundos = it },
            velocidad, { velocidad = it }, automatico, { automatico = it }, eventos.toList(),
            operadores.toList(), alias, { alias = it },
            onAgregar = { if (alias.isNotBlank() && alias !in operadores) { operadores.add(alias.trim()); eventos.add(0, "Operador ${alias.trim()} agregado · ${horaActual()}"); alias = "" } },
            onRevocar = { operadores.remove(it); eventos.add(0, "Operador $it revocado · ${horaActual()}") },
            onLogout = { bleClient.disconnect(); sesion = false; usuario = ""; clave = "" },
            onObstaculo = { obstaculo = it; eventos.add(0, "${if (it) "Obstáculo detectado" else "Obstáculo despejado"} · ${horaActual()}") }
        )
    } else {
        OperadorDemo(
            estado = estado, conectado = conectado, obstaculo = obstaculo,
            mensajeBle = mensajeBle, distanciaSensor = distanciaSensor,
            pendientesCount = pendientes.size,
            onConectar = {
                if (conectado) bleClient.disconnect() else buscarEsp32()
            },
            onComando = { comando ->
                val wireCommand = when (comando) {
                    "ABRIR" -> "OPEN"
                    "CERRAR" -> "CLOSE"
                    else -> "STOP"
                }
                if (conectado && bleClient.send(wireCommand)) {
                    eventos.add(0, "$comando enviado al ESP32 · ${horaActual()}")
                } else if (pendientes.size >= PendingCommandStore.MAX_COMMANDS) {
                    eventos.add(0, "Cola llena (${PendingCommandStore.MAX_COMMANDS}): no se guardó $comando · ${horaActual()}")
                } else {
                    pendientes.add(wireCommand)
                    pendingStore.save(pendientes)
                    eventos.add(
                        0,
                        if (conectado) "$comando no se pudo enviar; guardado en cola · ${horaActual()}"
                        else "$comando guardado; se enviará al reconectar · ${horaActual()}"
                    )
                }
            },
            onLogout = { bleClient.disconnect(); sesion = false; usuario = ""; clave = "" }
        )
    }
}

@Composable
private fun LoginDemo(rol: String, onRol: (String) -> Unit, usuario: String, onUsuario: (String) -> Unit,
                      clave: String, onClave: (String) -> Unit, error: String, onIngresar: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.Center) {
        Icon(Icons.Default.DoorFront, null, tint = Verde, modifier = Modifier.size(54.dp))
        Text("Puerta Automática", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
        Text("Sistema de control de acceso IoT", color = Gris)
        Spacer(Modifier.height(12.dp))
        DemoBanner()
        Spacer(Modifier.height(18.dp))
        Text("Tipo de usuario", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = rol == "ADMIN", onClick = { onRol("ADMIN") }, label = { Text("Administrador") })
            FilterChip(selected = rol == "OPERADOR", onClick = { onRol("OPERADOR") }, label = { Text("Operador") })
        }
        OutlinedTextField(usuario, onUsuario, Modifier.fillMaxWidth(), label = { Text("Usuario") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(clave, onClave, Modifier.fillMaxWidth(), label = { Text("Contraseña") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
        if (error.isNotBlank()) Text(error, color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(14.dp))
        Button(onClick = onIngresar, Modifier.fillMaxWidth().height(50.dp)) { Text("Ingresar") }
        Spacer(Modifier.height(14.dp))
        Card { Column(Modifier.padding(12.dp)) {
            Text("Credenciales de demostración", fontWeight = FontWeight.Bold)
            Text("Administrador: admin / admin123")
            Text("Operador: operador / operador123")
        } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AdminDemo(estado: String, obstaculo: Boolean, distancia: Float, onDistancia: (Float) -> Unit,
                      segundos: Float, onSegundos: (Float) -> Unit, velocidad: Float, onVelocidad: (Float) -> Unit,
                      automatico: Boolean, onAutomatico: (Boolean) -> Unit, eventos: List<String>, operadores: List<String>,
                      alias: String, onAlias: (String) -> Unit, onAgregar: () -> Unit, onRevocar: (String) -> Unit,
                      onLogout: () -> Unit, onObstaculo: (Boolean) -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("Panel administrador") }, actions = { TextButton(onClick = onLogout) { Text("Salir") } }) }) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { DemoBanner() }
            item { CardPanel("Conexión Wi-Fi", "Conectado · ESP32-DEMO · HTTPS simulado", Icons.Default.Wifi) }
            item { EstadoCard(estado, obstaculo) }
            item { Text("Monitoreo", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text("Simular obstáculo", Modifier.weight(1f)); Switch(obstaculo, onObstaculo) } }
            item { HorizontalDivider() }
            item { Text("Configuración de la puerta", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            item { SliderSetting("Distancia de detección", distancia, 20f..200f, "${distancia.toInt()} cm", onDistancia) }
            item { SliderSetting("Tiempo abierta", segundos, 3f..30f, "${segundos.toInt()} segundos", onSegundos) }
            item { SliderSetting("Velocidad", velocidad, 30f..100f, "${velocidad.toInt()} %", onVelocidad) }
            item { Row(verticalAlignment = Alignment.CenterVertically) { Text("Modo automático", Modifier.weight(1f)); Switch(automatico, onAutomatico) } }
            item { Text("Los cambios se aplican al ESP32 ficticio al instante.", color = Gris, style = MaterialTheme.typography.bodySmall) }
            item { Text("Gestión de operadores", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            item { Row(verticalAlignment = Alignment.CenterVertically) { OutlinedTextField(alias, onAlias, Modifier.weight(1f), label = { Text("Alias nuevo") }, singleLine = true); Spacer(Modifier.width(8.dp)); Button(onClick = onAgregar) { Text("Agregar") } } }
            items(operadores) { op -> Card { Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) { Text(op, Modifier.weight(1f)); TextButton(onClick = { onRevocar(op) }) { Text("Revocar") } } } }
            item { Text("Historial de eventos", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold) }
            items(eventos.take(20)) { evento -> ListItem(headlineContent = { Text(evento) }, leadingContent = { Icon(Icons.Default.History, null) }) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OperadorDemo(estado: String, conectado: Boolean, obstaculo: Boolean, mensajeBle: String,
                         distanciaSensor: String, pendientesCount: Int, onConectar: () -> Unit,
                         onComando: (String) -> Unit, onLogout: () -> Unit) {
    Scaffold(topBar = { TopAppBar(title = { Text("Panel operador") }, actions = { TextButton(onClick = onLogout) { Text("Salir") } }) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).padding(20.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            CardPanel("Bluetooth LE físico", mensajeBle, Icons.Default.Bluetooth)
            Button(onClick = onConectar, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Bluetooth, null); Spacer(Modifier.width(8.dp))
                Text(if (conectado) "Desconectar ESP32" else "Buscar y conectar ESP32")
            }
            EstadoCard(estado, obstaculo)
            CardPanel("Sensor ultrasónico HC-SR04", "Distancia medida: $distanciaSensor", Icons.Default.Speed)
            CardPanel(
                "Cola de pendientes",
                if (pendientesCount == 0) "Sin comandos pendientes"
                else "$pendientesCount comando(s) esperando conexión",
                Icons.Default.Schedule
            )
            if (obstaculo) Text("OBSTÁCULO: el ESP32 bloqueará la orden de cierre.", color = MaterialTheme.colorScheme.error)
            Text("Controles de puerta", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Button(onClick = { onComando("ABRIR") }, modifier = Modifier.fillMaxWidth().height(58.dp)) {
                Icon(Icons.Default.LockOpen, null); Spacer(Modifier.width(8.dp)); Text("ABRIR PUERTA")
            }
            OutlinedButton(
                onClick = { onComando("CERRAR") },
                modifier = Modifier.fillMaxWidth().height(54.dp),
                enabled = !(conectado && obstaculo)
            ) {
                Icon(Icons.Default.Lock, null); Spacer(Modifier.width(8.dp)); Text("CERRAR PUERTA")
            }
            OutlinedButton(onClick = { onComando("DETENER") }, modifier = Modifier.fillMaxWidth().height(54.dp)) {
                Icon(Icons.Default.Stop, null); Spacer(Modifier.width(8.dp)); Text("DETENER")
            }
            Text(
                if (conectado) "Las órdenes se envían al ESP32 por Bluetooth LE. El controlador verifica el sensor antes de cerrar."
                else "Sin conexión: las órdenes se guardan en la cola y se enviarán al reconectar.",
                color = Gris
            )
        }
    }
}

@Composable
private fun DemoBanner() {
    Card(colors = CardDefaults.cardColors(containerColor = Color(0xFFFFF2D8))) {
        Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Science, null, tint = Color(0xFF8A5A00))
            Spacer(Modifier.width(8.dp))
            Column { Text("PROTOTIPO ACADÉMICO", fontWeight = FontWeight.Bold, color = Color(0xFF805000)); Text("Operador BLE físico disponible; panel Administrador simulado.", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun CardPanel(titulo: String, detalle: String, icono: androidx.compose.ui.graphics.vector.ImageVector) {
    Card { Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) { Icon(icono, null, tint = Verde, modifier = Modifier.size(30.dp)); Spacer(Modifier.width(12.dp)); Column { Text(titulo, fontWeight = FontWeight.Bold); Text(detalle, color = Gris) } } }
}

@Composable
private fun EstadoCard(estado: String, obstaculo: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.fillMaxWidth().padding(18.dp)) {
            Text("Estado actual de la puerta", color = Gris)
            Text(if (obstaculo) "OBSTÁCULO DETECTADO" else estado, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, color = if (obstaculo) Color(0xFFB3261E) else Verde)
            Text("Última actualización: ${horaActual()}", color = Gris, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SliderSetting(titulo: String, valor: Float, rango: ClosedFloatingPointRange<Float>, etiqueta: String, onChange: (Float) -> Unit) {
    Column {
        Row { Text(titulo, Modifier.weight(1f)); Text(etiqueta, fontWeight = FontWeight.Bold, color = Verde) }
        Slider(value = valor, onValueChange = onChange, valueRange = rango)
    }
}

private fun horaActual(): String = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
