/*
  Puerta Automatica IoT - ESP32 + HC-SR04 + SG90 + BLE
  Hardware:
    HC-SR04 TRIG -> GPIO 23
    HC-SR04 ECHO -> GPIO 18 THROUGH a voltage divider:
        ECHO -- 1 kOhm --+-- GPIO 18
                         |
                       2.2 kOhm
                         |
                        GND
    HC-SR04 VCC -> 5V/VIN (USB-powered ESP32)
    HC-SR04 GND -> GND
    SG90 signal (orange/yellow) -> GPIO 19
    SG90 red -> regulated 5V supply
    SG90 brown/black -> GND shared with ESP32

  BLE name: PuertaESP32
  Commands to COMMAND_UUID: AES-256 encrypted OPEN, CLOSE, STOP as <HEX>|<CRC16>
  STATUS_UUID notifications: STATE=...;DIST=...;OBSTACLE=0/1;CRC=XXXX

  Educational prototype only. Not a certified safety controller.
*/

#include <Arduino.h>
#include <string>
#include <ESP32Servo.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <Preferences.h>
#include <mbedtls/aes.h>

const int TRIG_PIN = 23;
const int ECHO_PIN = 18;
const int SERVO_PIN = 19;
const float OBSTACLE_LIMIT_CM = 15.0;

const char* SERVICE_UUID = "12345678-1234-1234-1234-1234567890ab";
const char* COMMAND_UUID = "12345678-1234-1234-1234-1234567890ac";
const char* STATUS_UUID  = "12345678-1234-1234-1234-1234567890ad";

Servo doorServo;
BLECharacteristic* statusCharacteristic = nullptr;
volatile bool deviceConnected = false;
volatile bool obstacleDetected = false;
volatile bool advertisingRestartPending = false;
volatile unsigned long disconnectMs = 0;
float distanceCm = 999.0;
String doorState = "CLOSED";
int doorAngle = 0;
Preferences preferences;
static String lastPersistedState = "";
static bool lastPersistedObstacle = false;
static int lastPersistedAngle = 0;

// Clave AES-256 compartida para la demo (32 bytes en hexadecimal).
// En produccion debe provisionarse por dispositivo y no quedar en el codigo.
const char* DEMO_AES_KEY_HEX = "603DEB1015CA71BE2B73AEF0857D77811F352C073B6108D72D9810A30914DFF4";
mbedtls_aes_context aesContext;
uint8_t aesKey[32];
unsigned long lastNotifyMs = 0;
unsigned long lastSerialMs = 0;

uint16_t crc16(const char* data, int len) {
  uint16_t crc = 0xFFFF;
  for (int i = 0; i < len; i++) {
    crc ^= ((uint16_t)(unsigned char)data[i]) << 8;
    for (int j = 0; j < 8; j++) {
      if (crc & 0x8000) crc = (uint16_t)((crc << 1) ^ 0x1021);
      else crc = (uint16_t)(crc << 1);
    }
  }
  return crc;
}

String crcHex(uint16_t crc) {
  const char* digits = "0123456789ABCDEF";
  String hex = "";
  for (int i = 12; i >= 0; i -= 4) {
    hex += digits[(crc >> i) & 0xF];
  }
  return hex;
}

int hexVal(char c) {
  if (c >= '0' && c <= '9') return c - '0';
  if (c >= 'A' && c <= 'F') return c - 'A' + 10;
  if (c >= 'a' && c <= 'f') return c - 'a' + 10;
  return -1;
}

String bytesToHex(const uint8_t* data, int len) {
  const char* digits = "0123456789ABCDEF";
  String hex = "";
  for (int i = 0; i < len; i++) {
    hex += digits[(data[i] >> 4) & 0xF];
    hex += digits[data[i] & 0xF];
  }
  return hex;
}

// Descifra un bloque hex AES-256/ECB con padding PKCS7 y devuelve el texto plano.
bool aesDecryptHex(const String& hex, String& outPlain) {
  int hexLen = hex.length();
  if (hexLen == 0 || (hexLen % 32) != 0) return false;
  int total = hexLen / 2;
  if (total > 64) return false;
  uint8_t inBuf[64];
  uint8_t outBuf[64];
  for (int i = 0; i < total; i++) {
    int hi = hexVal(hex[2 * i]);
    int lo = hexVal(hex[2 * i + 1]);
    if (hi < 0 || lo < 0) return false;
    inBuf[i] = (uint8_t)((hi << 4) | lo);
  }
  mbedtls_aes_init(&aesContext);
  mbedtls_aes_setkey_dec(&aesContext, aesKey, 256);
  for (int i = 0; i < total; i += 16) {
    mbedtls_aes_crypt_ecb(&aesContext, MBEDTLS_AES_DECRYPT, inBuf + i, outBuf + i);
  }
  mbedtls_aes_free(&aesContext);
  int pad = outBuf[total - 1];
  if (pad < 1 || pad > 16 || pad > total) return false;
  outPlain = "";
  for (int i = 0; i < total - pad; i++) outPlain += (char)outBuf[i];
  return true;
}

float measureDistanceCm() {
  digitalWrite(TRIG_PIN, LOW);
  delayMicroseconds(2);
  digitalWrite(TRIG_PIN, HIGH);
  delayMicroseconds(10);
  digitalWrite(TRIG_PIN, LOW);

  const unsigned long duration = pulseIn(ECHO_PIN, HIGH, 30000UL);
  if (duration == 0) return 999.0;
  return (duration * 0.0343f) / 2.0f;
}

void publishStatus() {
  if (!deviceConnected || statusCharacteristic == nullptr) return;
  if (millis() - lastNotifyMs < 500) return;
  lastNotifyMs = millis();

  String message = "STATE=" + doorState + ";DIST=";
  if (distanceCm >= 900.0) {
    message += "NO_ECHO";
  } else {
    message += String(distanceCm, 1);
  }
  message += ";OBSTACLE=";
  message += obstacleDetected ? "1" : "0";
  // El CRC se calcula solo sobre el contenido, antes de anexar el campo CRC.
  String crc = crcHex(crc16(message.c_str(), message.length()));
  message += ";CRC=";
  message += crc;

  const std::string payload(message.c_str());
  statusCharacteristic->setValue(payload);
  statusCharacteristic->notify();
}

class DoorServerCallbacks : public BLEServerCallbacks {
  void onConnect(BLEServer* server) override {
    deviceConnected = true;
    advertisingRestartPending = false;
    Serial.println("Telefono conectado por BLE");
  }

  void onDisconnect(BLEServer* server) override {
    deviceConnected = false;
    // Reiniciar el advertising dentro del callback puede fallar; se hace en loop().
    advertisingRestartPending = true;
    disconnectMs = millis();
    Serial.println("Telefono desconectado; se reanudara el anuncio BLE");
  }
};

class DoorCommandCallbacks : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* characteristic) override {
    const std::string received = characteristic->getValue();
    if (received.empty()) return;

    String frame = String(received.c_str());
    frame.trim();
    int bar = frame.indexOf('|');
    if (bar <= 0) {
      doorState = "UNKNOWN_COMMAND";
      Serial.println("Frame invalido: sin separador CRC");
      publishStatus();
      return;
    }
    String cipherHex = frame.substring(0, bar);
    String crcStr = frame.substring(bar + 1);
    if (crcStr.length() != 4) {
      doorState = "UNKNOWN_COMMAND";
      Serial.println("Frame invalido: CRC mal formado");
      publishStatus();
      return;
    }
    if (crc16(cipherHex.c_str(), cipherHex.length()) != strtol(crcStr.c_str(), NULL, 16)) {
      doorState = "UNKNOWN_COMMAND";
      Serial.println("Comando rechazado: CRC invalido");
      publishStatus();
      return;
    }
    String command;
    if (!aesDecryptHex(cipherHex, command)) {
      doorState = "UNKNOWN_COMMAND";
      Serial.println("Comando rechazado: descifrado invalido");
      publishStatus();
      return;
    }
    command.toUpperCase();
    Serial.print("Comando BLE recibido: ");
    Serial.println(command);

    if (command == "OPEN") {
      doorAngle = 90;
      doorServo.write(doorAngle);
      doorState = "OPEN";
    } else if (command == "CLOSE") {
      if (obstacleDetected) {
        // No cerrar si el sensor detecta un objeto a 15 cm o menos.
        doorState = "BLOCKED";
        Serial.println("Cierre bloqueado: obstaculo detectado");
      } else {
        doorAngle = 0;
        doorServo.write(doorAngle);
        doorState = "CLOSED";
      }
    } else if (command == "STOP") {
      // El servo mantiene su ultima posicion ordenada.
      doorState = "STOPPED";
    } else {
      doorState = "UNKNOWN_COMMAND";
    }
  }
};

void setup() {
  Serial.begin(115200);
  pinMode(TRIG_PIN, OUTPUT);
  pinMode(ECHO_PIN, INPUT);
  digitalWrite(TRIG_PIN, LOW);

  doorServo.setPeriodHertz(50);
  doorServo.attach(SERVO_PIN, 500, 2400);

  preferences.begin("puerta");
  doorState = String(preferences.getString("door_state", "CLOSED").c_str());
  obstacleDetected = preferences.getBool("obstacle", false);
  doorAngle = preferences.getInt("door_angle", 0);
  lastPersistedState = doorState;
  lastPersistedObstacle = obstacleDetected;
  lastPersistedAngle = doorAngle;

  String keyHex = String(preferences.getString("aes_key", "").c_str());
  bool keyValid = keyHex.length() == 64;
  if (keyValid) {
    for (int i = 0; i < 64; i++) {
      if (hexVal(keyHex[i]) < 0) {
        keyValid = false;
        break;
      }
    }
  }
  if (!keyValid) {
    keyHex = DEMO_AES_KEY_HEX;
    preferences.putString("aes_key", keyHex.c_str());
  }
  for (int i = 0; i < 32; i++) {
    int hi = hexVal(keyHex[2 * i]);
    int lo = hexVal(keyHex[2 * i + 1]);
    aesKey[i] = (uint8_t)((hi << 4) | lo);
  }
  preferences.end();

  // Restaura la posicion del servo persistida en NVS (incluye el caso STOPPED).
  doorServo.write(doorAngle);

  BLEDevice::init("PuertaESP32");
  // La trama cifrada requiere mas de los 20 bytes de payload ATT por defecto.
  BLEDevice::setMTU(64);
  BLEServer* server = BLEDevice::createServer();
  server->setCallbacks(new DoorServerCallbacks());

  BLEService* service = server->createService(SERVICE_UUID);

  statusCharacteristic = service->createCharacteristic(
    STATUS_UUID,
    BLECharacteristic::PROPERTY_READ | BLECharacteristic::PROPERTY_NOTIFY
  );
  statusCharacteristic->addDescriptor(new BLE2902());
  String initialStatus = "STATE=" + doorState + ";DIST=NO_ECHO;OBSTACLE=";
  initialStatus += obstacleDetected ? "1" : "0";
  String initialCrc = crcHex(crc16(initialStatus.c_str(), initialStatus.length()));
  initialStatus += ";CRC=";
  initialStatus += initialCrc;
  statusCharacteristic->setValue(initialStatus.c_str());

  BLECharacteristic* commandCharacteristic = service->createCharacteristic(
    COMMAND_UUID,
    BLECharacteristic::PROPERTY_WRITE
  );
  commandCharacteristic->setCallbacks(new DoorCommandCallbacks());

  service->start();

  BLEAdvertising* advertising = BLEDevice::getAdvertising();
  advertising->addServiceUUID(SERVICE_UUID);
  advertising->setScanResponse(true);
  advertising->start();

  Serial.println("Sistema listo. Busca PuertaESP32 desde la app BLE.");
}

void loop() {
  distanceCm = measureDistanceCm();
  // Fails safe for this demo: if no echo is received, refuse closing as well.
  obstacleDetected = (distanceCm >= 900.0 || distanceCm <= OBSTACLE_LIMIT_CM);

  if (advertisingRestartPending && !deviceConnected && millis() - disconnectMs >= 300) {
    advertisingRestartPending = false;
    BLEDevice::startAdvertising();
    Serial.println("Anuncio BLE reanudado");
  }

  if (doorState != lastPersistedState || obstacleDetected != lastPersistedObstacle || doorAngle != lastPersistedAngle) {
    lastPersistedState = doorState;
    lastPersistedObstacle = obstacleDetected;
    lastPersistedAngle = doorAngle;
    preferences.begin("puerta");
    preferences.putString("door_state", doorState.c_str());
    preferences.putBool("obstacle", obstacleDetected);
    preferences.putInt("door_angle", doorAngle);
    preferences.end();
  }

  if (millis() - lastSerialMs >= 500) {
    lastSerialMs = millis();
    Serial.print("Distancia: ");
    if (distanceCm >= 900.0) Serial.print("sin eco");
    else {
      Serial.print(distanceCm, 1);
      Serial.print(" cm");
    }
    Serial.print(" | Obstaculo: ");
    Serial.print(obstacleDetected ? "SI" : "NO");
    Serial.print(" | Puerta: ");
    Serial.println(doorState);
  }

  publishStatus();
  delay(60);
}
