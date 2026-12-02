// SayoButton_HC05.ino — Arduino Nano + HC-05 + 1 button
//
// Wiring:
//   Button : one leg -> D2, other leg -> GND   (internal pull-up, no resistor)
//   HC-05  : VCC -> 5V, GND -> GND
//            TXD -> D10
//            RXD <- D11 through a divider: D11 --[1k]--+-- RXD
//                                                     +--[2k]-- GND
//
// Sends 'D' when pressed and 'U' when released.

#include <SoftwareSerial.h>

SoftwareSerial bt(10, 11);   // RX, TX

const int BUTTON_PIN = 2;
const unsigned long DEBOUNCE_MS = 5;

bool lastState = HIGH;
unsigned long lastChange = 0;

void setup() {
  pinMode(BUTTON_PIN, INPUT_PULLUP);
  bt.begin(9600);            // HC-05 default baud rate
}

void loop() {
  bool state = digitalRead(BUTTON_PIN);
  if (state != lastState && millis() - lastChange > DEBOUNCE_MS) {
    lastChange = millis();
    lastState = state;
    bt.write(state == LOW ? 'D' : 'U');
  }
}
