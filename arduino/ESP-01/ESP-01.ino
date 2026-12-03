#include <ArduinoJson.h>
#include <ESP8266WiFi.h>
#include <ESP8266mDNS.h>
#include <ESP8266WebServer.h>
#include <WiFiUdp.h>
#include <ArduinoOTA.h>
#include <MQTT.h>
#include "secrets.h"

#define MAX_LOG_SIZE 2000
#define MAX_PENDING_LOGS 16

WiFiClient net;
ESP8266WebServer server(8009);
MQTTClient mqttClient;

String logData = "ESP-01 Box logs: \n\n";

// Сообщения, записанные до подключения к брокеру, копятся здесь и уходят в MQTT
// сразу после соединения — иначе логи из setup() теряются для централизованных логов
struct PendingLog {
  String msg;
  String level;
};
PendingLog pendingLogs[MAX_PENDING_LOGS];
int pendingCount = 0;

const char* MQTT_BROKER_IP = "192.168.1.77";  // ← your broker IP here
const char* DEVICE_ID = "ESP-01";
const char* AVAILABILITY_TOPIC = "home/availability/esp-01-1";
const char* DATA_TOPIC = "home/climate/esp-01-1/data";
const char* COMMAND_TOPIC = "home/cmd/esp-01-1";
const char* LOG_TOPIC = "home/logs/esp-01-1";

bool isFirstValuePublished = false;
String receivedPayload;

void publishLog(const String& message, const char* level) {
  JsonDocument doc;
  doc["level"] = level;
  doc["msg"] = message;
  char payload[384];
  serializeJson(doc, payload);
  mqttClient.publish(LOG_TOPIC, payload);
}

// Отправляет накопленные до подключения сообщения и очищает буфер
void flushPendingLogs() {
  for (int i = 0; i < pendingCount; i++) {
    publishLog(pendingLogs[i].msg, pendingLogs[i].level.c_str());
    pendingLogs[i].msg = "";
    pendingLogs[i].level = "";
  }
  pendingCount = 0;
}

void log(String message) {
  log(message, "info");
}

void log(String message, const char* level) {
  Serial.println(message);

  logData += message + "\n";

  // If the log buffer exceeds MAX_LOG_SIZE, trim it without touching the header
  if (logData.length() > MAX_LOG_SIZE) {
    logData = logData.substring(logData.indexOf("\n") + 1);  // Dropping the first (header) line
    if (logData.length() > MAX_LOG_SIZE) {
      logData = logData.substring(logData.length() - MAX_LOG_SIZE);  // Keeping the most recent entries
    }
  }

  // Пока брокер недоступен, копим сообщения; они уйдут в MQTT после подключения
  if (mqttClient.connected()) {
    publishLog(message, level);
  } else if (pendingCount < MAX_PENDING_LOGS) {
    pendingLogs[pendingCount].msg = message;
    pendingLogs[pendingCount].level = level;
    pendingCount++;
  }
}

// Handles requests to the server's root page
void handleRoot() {
  server.send(200, "text/plain; charset=utf-8", logData);
}

bool connectToMQTT() {
  const int maxAttempts = 5;
  int attempt = 0;

  while (!mqttClient.connect(DEVICE_ID, MQTT_USER, MQTT_PASS) && attempt < maxAttempts) {
    log(F("MQTT connect failed, retrying..."));
    delay(1000);
    ArduinoOTA.handle();  // keeping OTA responsive while waiting
    attempt++;
  }

  if (mqttClient.connected()) {
    mqttClient.publish(AVAILABILITY_TOPIC, "online");
    flushPendingLogs();  // отправляем то, что накопилось до подключения
    log(F("MQTT connected!"));
    mqttClient.subscribe(COMMAND_TOPIC);
    return true;
  } else {
    log("MQTT not connected after " + String(maxAttempts) + " attempts, skipping");
    return false;
  }
}

void messageReceived(String& topic, String& payload) {
  receivedPayload = payload;

  // Note: Do not use the client in the callback to publish, subscribe or
  // unsubscribe as it may cause deadlocks when other things arrive while
  // sending and receiving acknowledgments. Instead, change a global variable,
  // or push to a queue and handle it in the loop after calling `client.loop()`.
}

void setup() {
  Serial.begin(9600);
  log("Reset reason = " + ESP.getResetReason());

  initWiFi();
  initWebServer();

  mqttClient.begin(MQTT_BROKER_IP, net);
  mqttClient.onMessage(messageReceived);
  mqttClient.setWill(AVAILABILITY_TOPIC, "offline");
  connectToMQTT();

  initOTA();

  log(F("Setup finished!"));
}

void loop() {
  mqttClient.loop();
  delay(10);  // <- fixes some issues with WiFi stability

  server.handleClient();
  ArduinoOTA.handle();

  if (receivedPayload.length() > 0) {
    JsonDocument doc;

    // Deserialize the JSON document
    DeserializationError error = deserializeJson(doc, receivedPayload);

    // Test if parsing succeeds
    if (error) {
      log(String("deserializeJson() failed: ") + error.f_str());
    } else {
      if (doc["cmd"] == "MEASURE") {
        Serial.println("MEASURE");
      }
    }
  }

  receivedPayload = "";

  if (!Serial.available()) return;

  String receivedData = Serial.readStringUntil('\n');  // Reading until the \n character
  log("Received data: " + receivedData);

  receivedData.trim();
  if (receivedData == "RESET") {
    ESP.restart();  // software reset of ESP
  }

  if (!mqttClient.connected()) {
    if (!connectToMQTT()) {
      log(F("Unable to connect to the MQTT broker. Trying again..."));
      return;
    }
  }

  JsonDocument doc;
  DeserializationError err = deserializeJson(doc, receivedData);

  if (err == DeserializationError::Ok) {
    sendData(doc);
  } else {
    log(String("deserializeJson() returned ") + err.c_str());
  }
}

void initWiFi() {
  WiFi.mode(WIFI_STA);
  WiFi.setOutputPower(17.5);  // REQUIRED! OTHERWISE THERE WILL BE CONSTANT WDT RESETS
  WiFi.begin(STASSID, STAPSK);
  log(F("Connecting to Wi-Fi..."));
  while (WiFi.waitForConnectResult() != WL_CONNECTED) {
    log(F("Connection Failed! Rebooting..."));
    delay(5000);
    ESP.restart();
  }
  log(F("Wi-Fi connected!"));
  log("IP address: " + WiFi.localIP().toString());
}

void initWebServer() {
  server.on("/", handleRoot);
  server.begin();
}

void initOTA() {
  // Port defaults to 8266
  //ArduinoOTA.setPort(8266);

  // Hostname defaults to esp8266-[ChipID]
  ArduinoOTA.setHostname("myESP01");

  // No authentication by default
  ArduinoOTA.setPassword("admin");

  // Password can be set with it's md5 value as well
  // MD5(admin) = 21232f297a57a5a743894a0e4a801fc3
  // ArduinoOTA.setPasswordHash("21232f297a57a5a743894a0e4a801fc3");

  ArduinoOTA.onStart([]() {
    // Только Serial: тяжёлая работа в колбэках OTA на ESP-01 приводит к краху
    Serial.println(F("OTA start"));
  });
  ArduinoOTA.onEnd([]() {
    Serial.println(F("\nOTA end"));
  });
  ArduinoOTA.onProgress([](unsigned int progress, unsigned int total) {
    // Без MQTT, JSON и роста logData в момент записи во flash
    Serial.printf("Progress: %u%%\r", (progress / (total / 100)));
  });
  ArduinoOTA.onError([](ota_error_t error) {
    Serial.printf("OTA error[%u]: ", error);
    if (error == OTA_AUTH_ERROR) {
      Serial.println(F("Auth Failed"));
    } else if (error == OTA_BEGIN_ERROR) {
      Serial.println(F("Begin Failed"));
    } else if (error == OTA_CONNECT_ERROR) {
      Serial.println(F("Connect Failed"));
    } else if (error == OTA_RECEIVE_ERROR) {
      Serial.println(F("Receive Failed"));
    } else if (error == OTA_END_ERROR) {
      Serial.println(F("End Failed"));
    }
  });
  ArduinoOTA.begin();
  log(F("OTA is ready"));
}

void sendData(JsonDocument& data) {
  // Building the JSON
  JsonDocument doc;
  JsonObject measurements = doc["measurements"].to<JsonObject>();
  measurements["temperature"] = data["temperature"];
  measurements["humidity"] = data["humidity"];
  measurements["illuminance"] = data["illuminance"];

  if (!data["co2Concentration"].isNull()) {
    measurements["co2Concentration"] = data["co2Concentration"];
    measurements["co2SensorTemperature"] = data["co2SensorTemperature"];
    measurements["co2SensorRelativeHumidity"] = data["co2SensorRelativeHumidity"];
  }

  char payload[256];
  if (measureJson(doc) >= sizeof(payload)) return;
  serializeJson(doc, payload);
  if (!isFirstValuePublished) {
    mqttClient.publish(AVAILABILITY_TOPIC, "online");
    isFirstValuePublished = true;
  }
  mqttClient.publish(DATA_TOPIC, payload);

  String logMsg =
    "Publishing sensor data - Temperature: " + measurements["temperature"].as<String>()
    + "°C, Humidity: " + measurements["humidity"].as<String>()
    + "%, Illuminance: " + measurements["illuminance"].as<String>() + "lx";
  if (!data["co2Concentration"].isNull()) {
    logMsg +=
      ", CO2 concentration: " + measurements["co2Concentration"].as<String>()
      + "ppm, CO2 sensor temperature " + measurements["co2SensorTemperature"].as<String>()
      + "°C, CO2 sensor relative humidity " + measurements["co2SensorRelativeHumidity"].as<String>() + "%";
  }
  log(logMsg);
}
