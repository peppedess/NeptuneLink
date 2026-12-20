// Printer.h — protocollo Marlin (Elegoo Neptune 3 Pro): numeri di riga, checksum,
// gestione "ok"/"Resend", temperature, posizione, stato ventola/velocità/flusso,
// stampa in streaming dalla flash dell'ESP32.
#pragma once
#include <Arduino.h>
#include <LittleFS.h>
#include <deque>
#include <set>
#include "UsbSerialHost.h"
#include "GcodeFile.h"

enum class PState { Offline, Idle, Printing, Paused, Finishing };

struct PStatus {
  PState state;
  float tNoz, tNozT, tBed, tBedT;
  String file, usbInfo, lastMsg, fwName;
  float progress;       // 0..100
  uint32_t elapsedS;
  int32_t remainingS;   // -1 = non ancora stimabile
  uint32_t lines;
  float x, y, z, e;     // posizione (M114) o altezza Z corrente in stampa
  uint8_t fan;          // 0..100 %
  uint16_t feed, flow;  // %
  int16_t light;        // -1 = non supportata, 0 = spenta, 1 = accesa
  uint32_t layer;
};

class Printer {
public:
  using LogFn = void (*)(const String &);
  static constexpr int TH_N = 180;  // storico temperature: 180 campioni ogni 2 s = 6 minuti

  void begin(UsbSerialHost *usb, LogFn log) {
    _usb = usb; _log = log;
    _mx = xSemaphoreCreateRecursiveMutex();
    xTaskCreatePinnedToCore(taskFn, "printer", 8192, this, 5, nullptr, 1);
  }

  // ---- API thread-safe per il web server ----
  bool startPrint(const String &path) {
    Lock l(_mx);
    if (_state != PState::Idle) return false;
    if (!_reader.open(LittleFS, path)) { log("impossibile aprire " + path); _reader.close(); return false; }
    _file = path; _lines = 0; _startMs = millis(); _pausedMs = 0; _relE = false;
    _bodyStartMs = 0; _bodyStartProg = 0; _layer = 0; _layerZ = -1; _absXYZ = true;
    _feed = 100; _flow = 100;
    _state = PState::Printing;
    log("▶ stampa avviata: " + displayName(path));
    return true;
  }
  bool pause() {
    Lock l(_mx);
    if (_state != PState::Printing) return false;
    _state = PState::Paused; _pauseStart = millis();
    // Alza l'ugello di 10 mm (relativo) e ripristina la modalità estrusore usata dal file.
    enqueue("G91"); enqueue("G1 Z10 F900"); enqueue("G90"); enqueue(_relE ? "M83" : "M82");
    log("⏸ pausa (ugello alzato di 10 mm)");
    return true;
  }
  bool resume() {
    Lock l(_mx);
    if (_state != PState::Paused) return false;
    enqueue("G91"); enqueue("G1 Z-10 F900"); enqueue("G90"); enqueue(_relE ? "M83" : "M82");
    _pausedMs += millis() - _pauseStart;
    _state = PState::Printing;
    log("▶ ripresa");
    return true;
  }
  bool cancel() {
    Lock l(_mx);
    if (_state != PState::Printing && _state != PState::Paused) return false;
    _reader.close();
    _cmdQ.clear();
    for (const char *c : {"M104 S0", "M140 S0", "M107", "G91", "G1 Z10 F900", "G90", "G28 X Y", "M84"}) enqueue(c);
    _state = PState::Idle; _file = "";
    log("■ stampa annullata");
    return true;
  }
  void command(const String &c) {
    Lock l(_mx);
    String s = c; s.trim();
    if (!s.length()) return;
    // Marlin distingue maiuscole e minuscole ("m115" = Unknown command): normalizza.
    // Per i comandi con testo o nomi di file si mette in maiuscolo solo il comando.
    int sp = s.indexOf(' ');
    String word = sp < 0 ? s : s.substring(0, sp);
    word.toUpperCase();
    if (word == "M117" || word == "M118" || word == "M23" || word == "M28" || word == "M30" || word == "M32")
      s = word + (sp < 0 ? "" : s.substring(sp));
    else
      s.toUpperCase();
    if (s == "M112") { emergency(); return; }
    enqueue(s);
  }
  void emergency() {
    // M112 senza numero di riga: Marlin lo intercetta subito (emergency parser)
    if (_usb->connected()) _usb->write("M112\n");
    Lock l(_mx);
    _reader.close(); _cmdQ.clear();
    if (_state != PState::Offline) _state = PState::Idle;
    _file = "";
    log("‼ ARRESTO DI EMERGENZA (M112): riavvia la stampante");
  }

  PStatus status() {
    Lock l(_mx);
    PStatus s;
    s.state = _state; s.tNoz = _tNoz; s.tNozT = _tNozT; s.tBed = _tBed; s.tBedT = _tBedT;
    s.file = displayName(_file); s.usbInfo = _usb->deviceInfo(); s.lastMsg = _lastMsg; s.fwName = _fwName;
    s.lines = _lines;
    s.progress = 0; s.elapsedS = 0; s.remainingS = -1;
    s.x = _x; s.y = _y; s.z = _z; s.e = _e;
    s.fan = (uint8_t)((_fan * 100 + 127) / 255);
    s.feed = _feed; s.flow = _flow;
    s.light = (_capLight || _lightUsed) ? (_light ? 1 : 0) : -1;
    s.layer = _layer;
    if (_state == PState::Printing || _state == PState::Paused) {
      size_t sz = _reader.size();
      s.progress = sz ? 100.0f * _reader.consumed() / sz : 0;
      uint32_t now = millis();
      uint32_t paused = _pausedMs + (_state == PState::Paused ? now - _pauseStart : 0);
      s.elapsedS = (now - _startMs - paused) / 1000;
      // Stima del tempo rimanente: conta solo da quando la stampa vera è iniziata
      // (dopo riscaldamento e livellamento), così all'inizio non è sballata.
      if (_bodyStartMs && s.progress > _bodyStartProg + 1.0f) {
        uint32_t pausedSinceBody = paused > _pausedAtBody ? paused - _pausedAtBody : 0;
        float bodyS = (now - _bodyStartMs - pausedSinceBody) / 1000.0f;
        float rate = bodyS / (s.progress - _bodyStartProg);
        s.remainingS = (int32_t)(rate * (100.0f - s.progress));
      }
    }
    return s;
  }

  // Storico temperature (decimi di grado), dal più vecchio al più recente.
  String tempHistoryJson() {
    Lock l(_mx);
    String j = "{\"interval\":2,\"n\":[";
    String b = "],\"b\":[", nt = "],\"nt\":[", bt = "],\"bt\":[";
    int count = _thCount < TH_N ? _thCount : TH_N;
    int start = (_thHead - count + TH_N) % TH_N;
    for (int i = 0; i < count; i++) {
      int k = (start + i) % TH_N;
      if (i) { j += ','; b += ','; nt += ','; bt += ','; }
      j += String(_thN[k] / 10.0f, 1); b += String(_thB[k] / 10.0f, 1);
      nt += String(_thNT[k] / 10); bt += String(_thBT[k] / 10);
    }
    return j + b + nt + bt + "]}";
  }

  bool isPrintingFile(const String &path) {
    Lock l(_mx);
    return (_state == PState::Printing || _state == PState::Paused) && _file == path;
  }
  static String displayName(const String &p) {
    String n = p;
    int i = n.lastIndexOf('/'); if (i >= 0) n = n.substring(i + 1);
    if (n.endsWith(".gz")) n.remove(n.length() - 3);
    return n;
  }

private:
  struct Lock {
    SemaphoreHandle_t m;
    Lock(SemaphoreHandle_t x) : m(x) { xSemaphoreTakeRecursive(m, portMAX_DELAY); }
    ~Lock() { xSemaphoreGiveRecursive(m); }
  };

  UsbSerialHost *_usb = nullptr;
  LogFn _log = nullptr;
  SemaphoreHandle_t _mx;
  PState _state = PState::Offline;
  GcodeReader _reader;
  String _file, _lastMsg, _fwName;
  std::deque<String> _cmdQ;
  float _tNoz = 0, _tNozT = 0, _tBed = 0, _tBedT = 0;
  uint32_t _lines = 0, _startMs = 0, _pausedMs = 0, _pauseStart = 0;
  bool _relE = false;

  // stato macchina
  float _x = 0, _y = 0, _z = 0, _e = 0;
  uint16_t _fan = 0, _feed = 100, _flow = 100;
  bool _light = false, _capLight = false, _lightUsed = false, _absXYZ = true;
  uint32_t _layer = 0; float _layerZ = -1;
  uint32_t _bodyStartMs = 0, _pausedAtBody = 0; float _bodyStartProg = 0;
  uint32_t _lastPosMs = 0;

  // storico temperature
  int16_t _thN[TH_N], _thB[TH_N], _thNT[TH_N], _thBT[TH_N];
  int _thHead = 0, _thCount = 0;
  uint32_t _lastThMs = 0;

  // protocollo
  uint32_t _nextN = 1;          // prossimo numero di riga da assegnare
  bool _waitOk = false;
  int32_t _resendFrom = -1;
  uint32_t _lastSendMs = 0, _lastRxMs = 0, _lastTempMs = 0;
  static constexpr int HIST = 64;
  String _hist[HIST];           // righe già inviate (per i Resend)
  String _rxLine;
  bool _wasConnected = false;
  uint32_t _connectMs = 0;
  bool _handshake = false;

  void log(const String &s) { if (_log) _log(s); }
  void enqueue(const String &s) { if (_cmdQ.size() < 64) _cmdQ.push_back(s); }

  static void taskFn(void *a) { ((Printer *)a)->run(); }

  void run() {
    uint8_t buf[256];
    for (;;) {
      bool conn = _usb->connected();
      if (conn != _wasConnected) {
        Lock l(_mx);
        _wasConnected = conn;
        if (conn) {
          _state = PState::Idle; _connectMs = millis(); _handshake = false;
          _nextN = 1; _waitOk = false; _resendFrom = -1; _rxLine = "";
          _cmdQ.clear();
        } else {
          if (_state == PState::Printing || _state == PState::Paused) log("⚠ stampante scollegata durante la stampa");
          _reader.close(); _file = ""; _state = PState::Offline; _cmdQ.clear();
        }
      }
      sampleTemps();
      if (!conn) { vTaskDelay(pdMS_TO_TICKS(100)); continue; }

      // Handshake: dopo 1,5 s resetta i numeri di riga, chiede le capacità e attiva il report temperature.
      if (!_handshake && millis() - _connectMs > 1500) {
        Lock l(_mx);
        _handshake = true;
        _hist[0] = "M110 N0";
        sendNumbered("M110 N0", 0);  // azzera il contatore righe di Marlin
        _nextN = 1;
        enqueue("M115"); enqueue("M155 S2"); enqueue("M114");
      }

      size_t n;
      while ((n = _usb->read(buf, sizeof buf)) > 0) {
        for (size_t i = 0; i < n; i++) {
          char c = buf[i];
          if (c == '\n') { handleLine(_rxLine); _rxLine = ""; }
          else if (c != '\r' && _rxLine.length() < 300) _rxLine += c;
        }
        _lastRxMs = millis();
      }

      if (_handshake) pump();
      vTaskDelay(pdMS_TO_TICKS(2));
    }
  }

  void sampleTemps() {
    uint32_t now = millis();
    if (now - _lastThMs < 2000) return;
    Lock l(_mx);
    _lastThMs = now;
    _thN[_thHead] = (int16_t)(_tNoz * 10); _thB[_thHead] = (int16_t)(_tBed * 10);
    _thNT[_thHead] = (int16_t)(_tNozT * 10); _thBT[_thHead] = (int16_t)(_tBedT * 10);
    _thHead = (_thHead + 1) % TH_N;
    if (_thCount < TH_N) _thCount++;
  }

  // Invia la prossima cosa se la stampante è pronta.
  void pump() {
    Lock l(_mx);
    uint32_t now = millis();
    if (_waitOk) {
      // Nessuna risposta per 20 s (e niente "busy"): riprova.
      if (now - _lastSendMs > 20000 && now - _lastRxMs > 20000) {
        log("⚠ nessuna risposta dalla stampante, nuovo tentativo");
        _waitOk = false;
        _resendFrom = _nextN - 1;
      } else return;
    }
    if (_resendFrom >= 0) {
      if ((uint32_t)_resendFrom < _nextN) { sendNumbered(_hist[_resendFrom % HIST], _resendFrom); _resendFrom++; if ((uint32_t)_resendFrom >= _nextN) _resendFrom = -1; return; }
      _resendFrom = -1;
    }
    if (!_cmdQ.empty()) {
      String c = _cmdQ.front(); _cmdQ.pop_front();
      noteCommand(c, false);
      sendNew(c);
      return;
    }
    if (_state == PState::Printing) {
      String line;
      for (;;) {
        if (!_reader.readLine(line)) {
          bool err = _reader.error();
          _reader.close();
          _state = PState::Idle;
          log(err ? "⚠ file danneggiato: stampa interrotta" : "✔ stampa completata: " + displayName(_file));
          _file = "";
          if (err) for (const char *c : {"M104 S0", "M140 S0", "M107", "M84"}) enqueue(c);
          return;
        }
        int sc = line.indexOf(';'); if (sc >= 0) line.remove(sc);
        line.trim();
        if (!line.length()) continue;
        String up = line; up.toUpperCase();
        if (up.startsWith("M112")) continue;  // mai dal file
        noteCommand(up, true);
        _lines++;
        sendNew(line);
        return;
      }
    }
    // Inattiva: chiedi temperature (se non arrivano da sole) e posizione.
    if (now - _lastTempMs > 5000 && now - _lastSendMs > 3000) { sendNew("M105"); return; }
    if (_state == PState::Idle && now - _lastPosMs > 3000 && now - _lastSendMs > 500) {
      _lastPosMs = now;
      sendNew("M114");
    }
  }

  // Valore numerico di un parametro (es. 'S' in "M106 S128"); NAN se assente.
  static float param(const String &up, char p) {
    int i = 0;
    while ((i = up.indexOf(p, i)) >= 0) {
      if (i > 0 && up[i - 1] != ' ') { i++; continue; }
      return up.substring(i + 1).toFloat();
    }
    return NAN;
  }

  // Tiene traccia di ventola, velocità, flusso, luce, Z e strati da ciò che inviamo.
  void noteCommand(String up, bool fromFile) {
    up.toUpperCase();
    if (up.startsWith("M83")) _relE = true;
    else if (up.startsWith("M82")) _relE = false;
    else if (up.startsWith("G90")) _absXYZ = true;
    else if (up.startsWith("G91")) _absXYZ = false;
    else if (up.startsWith("M106")) { float s = param(up, 'S'); _fan = isnan(s) ? 255 : constrain((int)s, 0, 255); }
    else if (up.startsWith("M107")) _fan = 0;
    else if (up.startsWith("M220")) { float s = param(up, 'S'); if (!isnan(s)) _feed = (uint16_t)s; }
    else if (up.startsWith("M221")) { float s = param(up, 'S'); if (!isnan(s)) _flow = (uint16_t)s; }
    else if (up.startsWith("M355")) { float s = param(up, 'S'); if (!isnan(s)) { _light = s > 0; _lightUsed = true; } }
    else if (fromFile && (up.startsWith("G1 ") || up.startsWith("G0 ") || up == "G1" || up == "G0")) {
      float z = param(up, 'Z');
      if (!isnan(z) && _absXYZ) _z = z;
      float e = param(up, 'E');
      bool extrudes = !isnan(e) && (_relE ? e > 0 : true) && (!isnan(param(up, 'X')) || !isnan(param(up, 'Y')));
      if (extrudes) {
        if (!_bodyStartMs) {
          // Prima estrusione vera: da qui parte la stima del tempo rimanente.
          _bodyStartMs = millis();
          size_t sz = _reader.size();
          _bodyStartProg = sz ? 100.0f * _reader.consumed() / sz : 0;
          _pausedAtBody = _pausedMs;
        }
        if (_z > _layerZ + 0.01f) { _layerZ = _z; _layer++; }
      }
    }
  }

  void sendNew(const String &cmd) {
    uint32_t n = _nextN++;
    _hist[n % HIST] = cmd;
    sendNumbered(cmd, n);
  }
  void sendNumbered(const String &cmd, uint32_t n) {
    String s = "N" + String(n) + " " + cmd;
    uint8_t cs = 0;
    for (size_t i = 0; i < s.length(); i++) cs ^= (uint8_t)s[i];
    s += "*" + String(cs) + "\n";
    _waitOk = true; _lastSendMs = millis();
    if (!_usb->write(s)) { _waitOk = false; }
  }

  void handleLine(String l) {
    l.trim();
    if (!l.length()) return;
    Lock lk(_mx);
    bool isTemp = parseTemps(l);
    if (l.startsWith("ok")) {
      _waitOk = false;
      return;
    }
    if (l.startsWith("Resend:") || l.startsWith("rs ")) {
      int i = l.indexOf(':'); if (i < 0) i = 2;
      long n = l.substring(i + 1).toInt();
      if (n > 0 && (uint32_t)n < _nextN && _nextN - n < HIST) _resendFrom = n;
      log("↻ " + l);
      return;
    }
    if (isTemp) return;  // report automatico: non intasare il log
    if (l.startsWith("X:") && l.indexOf("Y:") > 0) { parsePos(l); return; }  // risposta a M114
    if (l.startsWith("Cap:")) {
      if (l.startsWith("Cap:TOGGLE_LIGHTS:1") || l.startsWith("Cap:CASE_LIGHT_BRIGHTNESS:1")) _capLight = true;
      return;
    }
    if (l.startsWith("FIRMWARE_NAME:")) {
      int e = l.indexOf(" SOURCE_CODE_URL"); if (e < 0) e = l.indexOf(" PROTOCOL_VERSION");
      _fwName = l.substring(14, e > 0 ? e : l.length());
      log("← " + l);
      return;
    }
    if (l.indexOf("Case light:") >= 0) {  // risposta di M355
      String v = l.substring(l.indexOf("Case light:") + 11); v.trim(); v.toLowerCase();
      _capLight = true;
      _light = !(v.startsWith("off") || v == "0");
      log("← " + l);
      return;
    }
    if (l.startsWith("FR:")) { _feed = l.substring(3).toInt(); log("← " + l); return; }
    if (l.indexOf("Flow:") >= 0) { _flow = l.substring(l.indexOf("Flow:") + 5).toInt(); log("← " + l); return; }
    if (l.startsWith("echo:busy") || l.startsWith("busy:")) return;
    if (l.startsWith("Error:") || l.startsWith("!!")) { _lastMsg = l; log("✖ " + l); return; }
    if (l.indexOf("start") == 0) {  // la stampante si è riavviata
      log("stampante riavviata"); _handshake = false; _connectMs = millis();
      if (_state == PState::Printing || _state == PState::Paused) { _reader.close(); _file = ""; log("⚠ stampa persa per riavvio della stampante"); }
      _state = PState::Idle; _cmdQ.clear(); _waitOk = false; _resendFrom = -1;
      return;
    }
    if (l.startsWith("echo:")) _lastMsg = l.substring(5);
    log("← " + l);
  }

  void parsePos(const String &l) {
    auto val = [&](const char *k, float &out) {
      int i = l.indexOf(k);
      if (i >= 0) out = l.substring(i + strlen(k)).toFloat();
    };
    // Solo la prima parte (prima di "Count"), che è in mm.
    String head = l; int c = head.indexOf("Count"); if (c > 0) head = head.substring(0, c);
    auto v2 = [&](const char *k, float &out) { int i = head.indexOf(k); if (i >= 0) out = head.substring(i + strlen(k)).toFloat(); };
    v2("X:", _x); v2("Y:", _y); v2("Z:", _z); v2("E:", _e);
    (void)val;
  }

  bool parseTemps(const String &l) {
    // Solo righe di temperatura vere: "T:..", "ok T:..", "B:..". Evita falsi positivi
    // come "Cap:BUILD_PERCENT:1" o "EXTRUDER_COUNT:1".
    if (!(l.startsWith("T:") || l.startsWith("ok T:") || l.startsWith("B:") || l.startsWith("T0:"))) return false;
    int t = l.indexOf("T:");
    int b = l.indexOf("B:");
    if (t < 0 && b < 0) return false;
    auto pair = [&](int at, float &cur, float &tgt) {
      const char *p = l.c_str() + at + 2;
      cur = atof(p);
      const char *sl = strchr(p, '/');
      const char *sp = strchr(p, ' ');
      if (sl && (!sp || sl < sp)) tgt = atof(sl + 1);
    };
    if (t >= 0) pair(t, _tNoz, _tNozT);
    if (b >= 0) pair(b, _tBed, _tBedT);
    _lastTempMs = millis();
    return true;
  }
};
