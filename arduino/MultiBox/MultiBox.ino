#include <SoftwareSerial.h>
#include <SPI.h>
#include <Wire.h>
#include <LiquidCrystal_I2C.h>
#include <Encoder.h>
#include <BH1750.h>
#include <DHT.h>
#include <DHT_U.h>
#include <SensirionI2cScd4x.h>
#include <ArduinoJson.h>

#define DHTPIN 4
#define DHTTYPE DHT11
#define BUTTON_PIN 7
#define SOUND_PIN 6
#define ENCODER_PIN_A 2
#define ENCODER_PIN_B 3

#define ESP_TIMEOUT 5000  // mS

// macro definitions
// make sure that we use the proper definition of NO_ERROR
#ifdef NO_ERROR
#undef NO_ERROR
#endif
#define NO_ERROR 0

static char errorMessage[64];
static int16_t error;

DHT dht(DHTPIN, DHTTYPE);
LiquidCrystal_I2C lcd(0x27, 16, 2);
BH1750 lightMeter;
SensirionI2cScd4x co2Sensor;

// Create a SoftwareSerial object and pass RX and TX pins
SoftwareSerial esp8266(8, 5);

Encoder myEnc(ENCODER_PIN_A, ENCODER_PIN_B);

const char *modes[] = { "Mode 1", "Mode 2", "Mode 3" };
volatile byte modesCounter = 0;
volatile bool modeChangedByEncoder = false;
volatile uint32_t debounce;

uint16_t co2Concentration = 0;
float co2SensorTemperature = 0.0;
float co2SensorRelativeHumidity = 0.0;

unsigned long modeDisplayTime = 0;
const unsigned long updateInterval = 1000;

unsigned long lastSensorSend = 0;
const unsigned long sensorSendInterval = 60000;  // 60 seconds

unsigned long lastModeSwitch = 0;
const unsigned long modeSwitchInterval = 7000;

unsigned long lastDataDraw = 0;
const unsigned long dataDrawInterval = 1000;  // redraw the LCD once per second

bool hasCo2Measurement = false;

bool prevBtnState = LOW;
bool currentBtnState = LOW;

long lastEncPosition = 0;

void setup() {
  Serial.begin(115200);

  dht.begin();

  Wire.begin();
  lightMeter.begin();
  initCo2Sensor();

  lcd.init();
  lcd.backlight();

  pinMode(BUTTON_PIN, INPUT_PULLUP);

  esp8266.begin(9600);
}

void (*reset)(void) = 0;

void loop() {
  processReset();

  if (esp8266.available()) {
    String received = esp8266.readStringUntil('\n');
    Serial.println("Received: " + received);
    received.trim();
    if (received.equals("MEASURE")) {
      measureAndSend();
    }
  }

  processEncoderSignal();

  unsigned long currentMillis = millis();

  if (currentMillis - lastSensorSend >= sensorSendInterval) {
    lastSensorSend = currentMillis;
    measureAndSend();
  }

  if (modeChangedByEncoder) {
    lcd.clear();
    lcd.setCursor(0, 0);
    lcd.print(modes[modesCounter]);
    tone(SOUND_PIN, 200, 100);  // Sound 200 Hz for 100 ms
    modeChangedByEncoder = false;
    modeDisplayTime = currentMillis;  // Save display time
  }

  // Single source of truth for whether the encoder banner is still held.
  bool bannerActive = (currentMillis - modeDisplayTime < updateInterval);

  if (bannerActive) {
    // Freeze the auto-cycle timer so it cannot fire right after the banner.
    lastModeSwitch = currentMillis;
  } else if (currentMillis - lastModeSwitch >= modeSwitchInterval) {
    // Quiet auto-cycle: switch mode without banner or sound.
    lastModeSwitch = currentMillis;
    modesCounter = (modesCounter + 1) % 3;
    lcd.clear();
    lastDataDraw = currentMillis - dataDrawInterval;  // redraw immediately, no blank screen
  }

  if (!bannerActive && currentMillis - lastDataDraw >= dataDrawInterval) {
    lastDataDraw = currentMillis;
    switch (modesCounter) {
      case 1:
        clearLcdRow(0);
        lcd.print(F("Lux: "));
        lcd.print(lightMeter.readLightLevel());
        lcd.print(F(" lx"));

        clearLcdRow(1);
        lcd.print(F("CO2: "));
        measureByCo2Sensor(co2Concentration, co2SensorTemperature, co2SensorRelativeHumidity);
        if (hasCo2Measurement) {
          lcd.print(co2Concentration);
          lcd.print(F(" ppm"));
        } else {
          lcd.print(F("--"));
        }
        break;
      case 2:
        lcd.setCursor(0, 0);
        lcd.print(F("Weather: N/A"));
        break;
      default:
        float h = dht.readHumidity();
        float t = dht.readTemperature();
        measureByCo2Sensor(co2Concentration, co2SensorTemperature, co2SensorRelativeHumidity);

        clearLcdRow(0);
        lcd.print(F("Temp: "));
        lcd.print(t, 1);
        lcd.print(F("/"));
        if (hasCo2Measurement) {
          lcd.print(co2SensorTemperature);
        } else {
          lcd.print(F("--"));
        }

        clearLcdRow(1);
        lcd.print(F("Hum: "));
        lcd.print(h, 1);
        lcd.print(F("/"));
        if (hasCo2Measurement) {
          lcd.print(co2SensorRelativeHumidity);
        } else {
          lcd.print(F("--"));
        }
    }
  }
}

void clearLcdRow(byte row) {
  lcd.setCursor(0, row);
  lcd.print(F("                "));
  lcd.setCursor(0, row);
}

void initCo2Sensor() {
  co2Sensor.begin(Wire, SCD41_I2C_ADDR_62);

  uint64_t serialNumber = 0;
  delay(30);
  // Ensure sensor is in clean state
  error = co2Sensor.wakeUp();
  if (error != NO_ERROR) {
    Serial.print(F("Error trying to execute wakeUp(): "));
    errorToString(error, errorMessage, sizeof errorMessage);
    Serial.println(errorMessage);
  }
  error = co2Sensor.stopPeriodicMeasurement();
  if (error != NO_ERROR) {
    Serial.print(F("Error trying to execute stopPeriodicMeasurement(): "));
    errorToString(error, errorMessage, sizeof errorMessage);
    Serial.println(errorMessage);
  }
  error = co2Sensor.reinit();
  if (error != NO_ERROR) {
    Serial.print(F("Error trying to execute reinit(): "));
    errorToString(error, errorMessage, sizeof errorMessage);
    Serial.println(errorMessage);
  }
  // Read out information about the sensor
  error = co2Sensor.getSerialNumber(serialNumber);
  if (error != NO_ERROR) {
    Serial.print(F("Error trying to execute getSerialNumber(): "));
    errorToString(error, errorMessage, sizeof errorMessage);
    Serial.println(errorMessage);
  }
  Serial.print(F("Serial number: "));
  PrintUint64(serialNumber);
  Serial.println();
  //
  // If temperature offset and/or sensor altitude compensation
  // is required, you should call the respective functions here.
  // Check out the header file for the function definitions.
  // Start periodic measurements (5sec interval)

  //
  // If low-power mode is required, switch to the low power
  // measurement function instead of the standard measurement
  // function. Check out the header file for the definition.
  // For SCD41, you can also check out the single shot measurement example.
  //
  error = co2Sensor.startLowPowerPeriodicMeasurement();
  if (error != NO_ERROR) {
    Serial.print(F("Error trying to execute startPeriodicMeasurement(): "));
    errorToString(error, errorMessage, sizeof errorMessage);
    Serial.println(errorMessage);
  }
}

void measureByCo2Sensor(uint16_t& co2Concentration, float& co2SensorTemperature, float& co2SensorRelativeHumidity) {
  bool dataReady = false;

  error = co2Sensor.getDataReadyStatus(dataReady);
  if (error != NO_ERROR) {
    Serial.print(F("Error trying to execute getDataReadyStatus(): "));
    errorToString(error, errorMessage, sizeof errorMessage);
    Serial.println(errorMessage);
    return;
  }

  if (!dataReady) return;

  //
  // If ambient pressure compenstation during measurement
  // is required, you should call the respective functions here.
  // Check out the header file for the function definition.
  error =
    co2Sensor.readMeasurement(co2Concentration, co2SensorTemperature, co2SensorRelativeHumidity);
  if (error != NO_ERROR) {
    Serial.print(F("Error trying to execute readMeasurement(): "));
    errorToString(error, errorMessage, sizeof errorMessage);
    Serial.println(errorMessage);
  } else {
    hasCo2Measurement = true;
  }
}

void PrintUint64(uint64_t& value) {
    Serial.print("0x");
    Serial.print((uint32_t)(value >> 32), HEX);
    Serial.print((uint32_t)(value & 0xFFFFFFFF), HEX);
}

void measureAndSend() {
  float temperature = dht.readTemperature();
  float humidity = dht.readHumidity();
  float illuminance = lightMeter.readLightLevel();

  measureByCo2Sensor(co2Concentration, co2SensorTemperature, co2SensorRelativeHumidity);

  JsonDocument doc;
  doc["temperature"] = temperature;
  doc["humidity"] = humidity;
  doc["illuminance"] = illuminance;

  if (hasCo2Measurement) {
    doc["co2Concentration"] = co2Concentration;
    doc["co2SensorTemperature"] = co2SensorTemperature;
    doc["co2SensorRelativeHumidity"] = co2SensorRelativeHumidity;
  }

  // Send the JSON document over the software serial port
  serializeJson(doc, esp8266);
  esp8266.println();

  // Send the JSON document over the hardware serial port
  serializeJson(doc, Serial);
  Serial.println();
}

void processReset() {
  currentBtnState = digitalRead(BUTTON_PIN);
  if (prevBtnState == HIGH && currentBtnState == LOW) {  // button pressed
    delay(200);
    Serial.println(F("Resetting ESP and Arduino..."));
    esp8266.println("RESET");  // software reset for ESP
    delay(100);                // give ESP time to read the command
    reset();                   // software reset for Arduino
  }

  prevBtnState = currentBtnState;
}

void processEncoderSignal() {
  long newEncPosition = myEnc.read() / 4;
  long diff = newEncPosition - lastEncPosition;

  if (abs(diff) >= 1) {
    lastEncPosition = newEncPosition;

    if (diff > 0) {
      modesCounter = (modesCounter + 2) % 3;  // backward (cyclic)
    } else {
      modesCounter = (modesCounter + 1) % 3;  // forward (cyclic)
    }

    Serial.print(F("Mode changed to: "));
    Serial.println(modesCounter);

    modeChangedByEncoder = true;
  }
}
