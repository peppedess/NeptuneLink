// Printer.h — protocollo Marlin (Elegoo Neptune 3 Pro): numeri di riga, checksum,
// gestione "ok"/"Resend", temperature, stampa in streaming dalla flash dell'ESP32.
#pragma once
#include <Arduino.h>
#include <LittleFS.h>
#include <deque>
#include "UsbSerialHost.h"
#include "GcodeFile.h"

enum class PState { Offline, Idle, Printing, Paused, Finishing };

struct PStatus {
  PState state;
  float tNoz, tNozT, tBed, tBedT;
  String file, usbInfo, lastMsg;
  float progress;       // 0..100
  uint32_t elapsedS;
  uint32_t lines;
};

class Printer {
public:
  using LogFn = void (*)(const String &);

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
    if (s.equalsIgnoreCase("M112")) { emergency(); return; }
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
    s.file = displayName(_file); s.usbInfo = _usb->deviceInfo(); s.lastMsg = _lastMsg;
    s.lines = _lines;
    s.progress = 0; s.elapsedS = 0;
    if (_state == PState::Printing || _state == PState::Paused) {
      size_t sz = _reader.size();
      s.progress = sz ? 100.0f * _reader.consumed() / sz : 0;
      uint32_t paused = _pausedMs + (_state == PState::Paused ? millis() - _pauseStart : 0);
      s.elapsedS = (millis() - _startMs - paused) / 1000;
    }
    return s;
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
  String _file, _lastMsg;
  std::deque<String> _cmdQ;
  float _tNoz = 0, _tNozT = 0, _tBed = 0, _tBedT = 0;
  uint32_t _lines = 0, _startMs = 0, _pausedMs = 0, _pauseStart = 0;
  bool _relE = false;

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
      if (!conn) { vTaskDelay(pdMS_TO_TICKS(100)); continue; }

      // Handshake: dopo 1,5 s resetta i numeri di riga e attiva il report automatico temperature.
      if (!_handshake && millis() - _connectMs > 1500) {
        Lock l(_mx);
        _handshake = true;
        _hist[0] = "M110 N0";
        sendNumbered("M110 N0", 0);  // azzera il contatore righe di Marlin
        _nextN = 1;
        enqueue("M115"); enqueue("M155 S2");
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

  // Invia la prossima cosa se la stampante è pronta.
  void pump() {
    Lock l(_mx);
    uint32_t now = millis();
    if (_waitOk) {
      // Nessuna risposta per 20 s (e niente "busy"): riprova con M105 per sbloccare.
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
        if (up.startsWith("M83")) _relE = true;
        else if (up.startsWith("M82")) _relE = false;
        if (up.startsWith("M112")) continue;  // mai dal file
        _lines++;
        sendNew(line);
        return;
      }
    }
    // Inattiva: se il firmware non manda le temperature da solo, chiedile.
    if (now - _lastTempMs > 5000 && now - _lastSendMs > 3000) sendNew("M105");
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
  void sendRaw(const String &cmd) { _usb->write(cmd + "\n"); }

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

  bool parseTemps(const String &l) {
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
