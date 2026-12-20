#include <Arduino.h>
// NeptuneLink — rende "smart" la Elegoo Neptune 3 Pro con una Seeed XIAO ESP32-S3.
//
// La XIAO fa da host USB (come un PC) sulla porta USB-C della stampante e offre:
//  - pagina web per telefono/PC: carica G-code, stampa, pausa, annulla, temperature, console
//  - API compatibile OctoPrint (upload da OrcaSlicer / PrusaSlicer)
//  - aggiornamento firmware via Wi-Fi (pagina /update e Arduino OTA)
//
// Scheda: XIAO_ESP32S3 · USB Mode: Hardware CDC and JTAG · USB CDC On Boot: Disabled
//         PSRAM: OPI PSRAM · Partition Scheme: Custom (partitions.csv nella cartella dello sketch)

#include <WiFi.h>
#include <WebServer.h>
#include <ESPmDNS.h>
#include <LittleFS.h>
#include <Preferences.h>
#include <Update.h>
#include <ArduinoOTA.h>
#include <DNSServer.h>
#include "UsbSerialHost.h"
#include "Printer.h"
#include "WebUi.h"

#ifndef FW_VERSION
#define FW_VERSION "0.0.0-dev"  // la CI passa la versione vera
#endif
#define HOSTNAME   "neptune"          // -> http://neptune.local
#define AP_SSID    "NeptuneLink"      // rete di configurazione
#define AP_PASS    "neptune3pro"
#define PRINTER_BAUD 115200

// Facoltativo: metti qui la tua rete per non doverla inserire dalla pagina di setup.
#define WIFI_SSID ""
#define WIFI_PASS ""

UsbSerialHost usb;
Printer printer;
WebServer server(80);
DNSServer dns;
Preferences prefs;
bool apMode = false;

// ---------------- log circolare (visibile nella pagina web) ----------------
static const int LOG_N = 200;
static String logBuf[LOG_N];
static uint32_t logSeq = 0;
static SemaphoreHandle_t logMx;

void addLog(const String &s) {
  xSemaphoreTake(logMx, portMAX_DELAY);
  uint32_t ms = millis() / 1000;
  char ts[16]; snprintf(ts, sizeof ts, "%02lu:%02lu:%02lu ", (unsigned long)(ms / 3600 % 100), (unsigned long)(ms / 60 % 60), (unsigned long)(ms % 60));
  logBuf[logSeq % LOG_N] = String(ts) + s;
  logSeq++;
  xSemaphoreGive(logMx);
}

// ---------------- utilità ----------------
String jsonEsc(const String &s) {
  String o; o.reserve(s.length() + 8);
  for (char c : s) {
    if (c == '"' || c == '\\') { o += '\\'; o += c; }
    else if ((uint8_t)c < 0x20) o += ' ';
    else o += c;
  }
  return o;
}
String safeName(String n) {
  int i = n.lastIndexOf('/'); if (i >= 0) n = n.substring(i + 1);
  i = n.lastIndexOf('\\'); if (i >= 0) n = n.substring(i + 1);
  if (n.endsWith(".gz")) n.remove(n.length() - 3);
  String o;
  for (char c : n) o += (isalnum((uint8_t)c) || c == '.' || c == '-' || c == '_') ? c : '_';
  if (o.length() > 60) o = o.substring(o.length() - 60);
  if (!o.length()) o = "file.gcode";
  return o;
}
String pathFor(const String &name) { return "/g/" + safeName(name) + ".gz"; }
const char *stateName(PState s) {
  switch (s) { case PState::Idle: return "idle"; case PState::Printing: return "printing"; case PState::Paused: return "paused"; default: return "offline"; }
}

// ---------------- upload G-code (pagina web + API OctoPrint) ----------------
GcodeWriter uploader;
String uploadPath, uploadErr;

void handleUploadChunk() {
  HTTPUpload &u = server.upload();
  if (u.status == UPLOAD_FILE_START) {
    uploadErr = "";
    uploadPath = pathFor(u.filename);
    if (printer.isPrintingFile(uploadPath)) { uploadErr = "il file è in stampa"; return; }
    if (!uploader.begin(LittleFS, uploadPath)) uploadErr = "impossibile creare il file";
  } else if (u.status == UPLOAD_FILE_WRITE) {
    if (uploadErr.length()) return;
    if (LittleFS.totalBytes() - LittleFS.usedBytes() < 16384) { uploader.abort(); uploadErr = "memoria piena: elimina qualche file"; return; }
    if (!uploader.write(u.buf, u.currentSize)) { uploader.abort(); uploadErr = "errore di scrittura (memoria piena?)"; }
  } else if (u.status == UPLOAD_FILE_END) {
    if (uploadErr.length()) return;
    if (!uploader.end()) uploadErr = "file vuoto o non valido";
    else addLog("⬆ caricato " + Printer::displayName(uploadPath) + " (" + String(u.totalSize / 1024) + " KB)");
  } else if (u.status == UPLOAD_FILE_ABORTED) {
    uploader.abort(); uploadErr = "upload interrotto";
  }
}

// ---------------- pagine e API ----------------
void sendJson(int code, const String &j) { server.send(code, "application/json", j); }

void setupRoutes() {
  server.on("/", HTTP_GET, [] {
    if (apMode) { server.sendHeader("Location", "/wifi"); server.send(302); return; }
    server.send_P(200, "text/html", INDEX_HTML);
  });

  server.on("/api/status", HTTP_GET, [] {
    PStatus s = printer.status();
    String j = "{\"state\":\"" + String(stateName(s.state)) + "\"";
    j += ",\"tn\":" + String(s.tNoz, 1) + ",\"tnt\":" + String(s.tNozT, 1);
    j += ",\"tb\":" + String(s.tBed, 1) + ",\"tbt\":" + String(s.tBedT, 1);
    j += ",\"file\":\"" + jsonEsc(s.file) + "\",\"progress\":" + String(s.progress, 1);
    j += ",\"elapsed\":" + String(s.elapsedS) + ",\"lines\":" + String(s.lines);
    j += ",\"usb\":\"" + jsonEsc(s.usbInfo) + "\",\"msg\":\"" + jsonEsc(s.lastMsg) + "\"";
    j += ",\"ip\":\"" + WiFi.localIP().toString() + "\",\"rssi\":" + String(WiFi.RSSI());
    j += ",\"remaining\":" + String(s.remainingS) + ",\"layer\":" + String(s.layer);
    j += ",\"x\":" + String(s.x, 2) + ",\"y\":" + String(s.y, 2) + ",\"z\":" + String(s.z, 2) + ",\"e\":" + String(s.e, 2);
    j += ",\"fan\":" + String(s.fan) + ",\"feed\":" + String(s.feed) + ",\"flow\":" + String(s.flow) + ",\"light\":" + String(s.light);
    j += ",\"fwName\":\"" + jsonEsc(s.fwName) + "\"";
    j += ",\"fw\":\"" FW_VERSION "\"}";
    sendJson(200, j);
  });

  server.on("/api/temps", HTTP_GET, [] { sendJson(200, printer.tempHistoryJson()); });

  server.on("/api/log", HTTP_GET, [] {
    uint32_t since = server.arg("since").toInt();
    xSemaphoreTake(logMx, portMAX_DELAY);
    if (since > logSeq || logSeq - since > LOG_N) since = logSeq > LOG_N ? logSeq - LOG_N : 0;
    String j = "{\"next\":" + String(logSeq) + ",\"lines\":[";
    for (uint32_t i = since; i < logSeq; i++) { if (i > since) j += ','; j += "\"" + jsonEsc(logBuf[i % LOG_N]) + "\""; }
    xSemaphoreGive(logMx);
    j += "]}";
    sendJson(200, j);
  });

  server.on("/api/files", HTTP_GET, [] {
    String j = "{\"files\":[";
    File dir = LittleFS.open("/g");
    bool first = true;
    if (dir) {
      for (File f = dir.openNextFile(); f; f = dir.openNextFile()) {
        if (!first) j += ',';
        first = false;
        j += "{\"name\":\"" + jsonEsc(Printer::displayName(f.name())) + "\",\"size\":" + String(f.size()) + ",\"t\":" + String((uint32_t)f.getLastWrite()) + "}";
      }
    }
    j += "],\"used\":" + String(LittleFS.usedBytes()) + ",\"total\":" + String(LittleFS.totalBytes()) + "}";
    sendJson(200, j);
  });

  server.on("/api/upload", HTTP_POST, [] {
    if (uploadErr.length()) server.send(500, "text/plain", uploadErr);
    else server.send(200, "text/plain", "ok");
  }, handleUploadChunk);

  server.on("/api/print", HTTP_POST, [] {
    String p = pathFor(server.arg("f"));
    if (!LittleFS.exists(p)) { server.send(404, "text/plain", "file non trovato"); return; }
    if (!printer.startPrint(p)) { server.send(409, "text/plain", "stampante non pronta"); return; }
    server.send(200, "text/plain", "ok");
  });
  server.on("/api/delete", HTTP_POST, [] {
    String p = pathFor(server.arg("f"));
    if (printer.isPrintingFile(p)) { server.send(409, "text/plain", "il file è in stampa"); return; }
    LittleFS.remove(p);
    server.send(200, "text/plain", "ok");
  });
  server.on("/api/pause", HTTP_POST, [] { server.send(printer.pause() ? 200 : 409, "text/plain", "ok"); });
  server.on("/api/resume", HTTP_POST, [] { server.send(printer.resume() ? 200 : 409, "text/plain", "ok"); });
  server.on("/api/cancel", HTTP_POST, [] { server.send(printer.cancel() ? 200 : 409, "text/plain", "ok"); });
  server.on("/api/emergency", HTTP_POST, [] { printer.emergency(); server.send(200, "text/plain", "ok"); });
  server.on("/api/cmd", HTTP_POST, [] {
    String g = server.arg("g");
    if (!g.length()) g = server.arg("plain");
    g.replace("\r", "");
    int from = 0;
    while (from <= (int)g.length()) {
      int nl = g.indexOf('\n', from); if (nl < 0) nl = g.length();
      String c = g.substring(from, nl); c.trim();
      if (c.length()) { addLog("→ " + c); printer.command(c); }
      from = nl + 1;
    }
    server.send(200, "text/plain", "ok");
  });

  server.on("/api/info", HTTP_GET, [] {
    sendJson(200, "{\"name\":\"NeptuneLink\",\"fw\":\"" FW_VERSION "\",\"host\":\"" HOSTNAME "\",\"free\":" + String(LittleFS.totalBytes() - LittleFS.usedBytes()) + ",\"ota_max\":1572864}");
  });

  // ---- compatibilità OctoPrint (OrcaSlicer / PrusaSlicer: host "OctoPrint", URL http://neptune.local) ----
  server.on("/api/version", HTTP_GET, [] { sendJson(200, "{\"api\":\"0.1\",\"server\":\"1.9.3\",\"text\":\"OctoPrint 1.9.3 (NeptuneLink)\"}"); });
  server.on("/api/files/local", HTTP_POST, [] {
    if (uploadErr.length()) { server.send(500, "text/plain", uploadErr); return; }
    String name = Printer::displayName(uploadPath);
    bool doPrint = server.arg("print") == "true";
    if (doPrint && !printer.startPrint(uploadPath)) { server.send(409, "text/plain", "stampante non pronta"); return; }
    sendJson(201, "{\"done\":true,\"files\":{\"local\":{\"name\":\"" + jsonEsc(name) + "\",\"origin\":\"local\"}}}");
  }, handleUploadChunk);
  server.on("/api/job", HTTP_GET, [] {
    PStatus s = printer.status();
    const char *st = s.state == PState::Printing ? "Printing" : s.state == PState::Paused ? "Paused" : s.state == PState::Idle ? "Operational" : "Offline";
    sendJson(200, "{\"state\":\"" + String(st) + "\",\"job\":{\"file\":{\"name\":\"" + jsonEsc(s.file) + "\"}},\"progress\":{\"completion\":" + String(s.progress, 1) + ",\"printTime\":" + String(s.elapsedS) + "}}");
  });

  // ---- aggiornamento firmware via Wi-Fi ----
  server.on("/update", HTTP_GET, [] { server.send_P(200, "text/html", UPDATE_HTML); });
  server.on("/update", HTTP_POST, [] {
    bool ok = !Update.hasError();
    server.send(ok ? 200 : 500, "text/plain", ok ? "Aggiornato! Riavvio…" : "Errore aggiornamento");
    if (ok) { delay(500); ESP.restart(); }
  }, [] {
    HTTPUpload &u = server.upload();
    if (u.status == UPLOAD_FILE_START) {
      PState s = printer.status().state;
      if (s == PState::Printing || s == PState::Paused) { Update.abort(); return; }
      Update.begin(UPDATE_SIZE_UNKNOWN);
    } else if (u.status == UPLOAD_FILE_WRITE) Update.write(u.buf, u.currentSize);
    else if (u.status == UPLOAD_FILE_END) Update.end(true);
  });

  // ---- configurazione Wi-Fi ----
  server.on("/wifi", HTTP_GET, [] {
    String nets;
    int n = WiFi.scanNetworks();
    for (int i = 0; i < n; i++) nets += "<option value=\"" + WiFi.SSID(i) + "\">";
    String page = FPSTR(WIFI_HTML);
    page.replace("%NETS%", nets);
    server.send(200, "text/html", page);
  });
  server.on("/wifi", HTTP_POST, [] {
    prefs.putString("ssid", server.arg("s"));
    prefs.putString("pass", server.arg("p"));
    server.send(200, "text/html", "<meta charset=utf-8><body style='font:16px system-ui;padding:20px'>Salvato. Riavvio… poi apri <b>http://" HOSTNAME ".local</b></body>");
    delay(800);
    ESP.restart();
  });

  server.onNotFound([] {
    if (apMode) { server.sendHeader("Location", "http://192.168.4.1/wifi"); server.send(302); return; }
    server.send(404, "text/plain", "non trovato");
  });
}

// ---------------- Wi-Fi ----------------
void startWifi() {
  String ssid = prefs.getString("ssid", WIFI_SSID);
  String pass = prefs.getString("pass", WIFI_PASS);
  WiFi.mode(WIFI_STA);
  WiFi.setHostname(HOSTNAME);
  WiFi.setSleep(false);  // latenza bassa: importante per lo streaming del G-code
  if (ssid.length()) {
    WiFi.begin(ssid.c_str(), pass.c_str());
    uint32_t t = millis();
    while (WiFi.status() != WL_CONNECTED && millis() - t < 20000) delay(200);
  }
  if (WiFi.status() == WL_CONNECTED) {
    configTzTime("CET-1CEST,M3.5.0,M10.5.0/3", "pool.ntp.org", "time.google.com");  // ora per le date dei file
    addLog("Wi-Fi connesso: " + WiFi.localIP().toString() + " (http://" HOSTNAME ".local)");
    return;
  }
  apMode = true;
  WiFi.mode(WIFI_AP_STA);
  WiFi.softAP(AP_SSID, AP_PASS);
  dns.start(53, "*", WiFi.softAPIP());
  addLog("Modalità configurazione: collegati a " AP_SSID " (password " AP_PASS ")");
}

void setup() {
  logMx = xSemaphoreCreateMutex();
  addLog("NeptuneLink " FW_VERSION " avvio");
  prefs.begin("neptune", false);

  if (!LittleFS.begin(true)) addLog("⚠ LittleFS non montato");
  if (!LittleFS.exists("/g")) LittleFS.mkdir("/g");

  startWifi();

  usb.begin(PRINTER_BAUD, addLog);
  printer.begin(&usb, addLog);

  setupRoutes();
  const char *hdrs[] = {"X-Api-Key"};
  server.collectHeaders(hdrs, 1);
  server.begin();

  if (!apMode) {
    MDNS.begin(HOSTNAME);
    MDNS.addService("http", "tcp", 80);
    MDNS.addService("octoprint", "tcp", 80);
    MDNS.addService("neptunelink", "tcp", 80);  // l'app Android la trova da sola
    MDNS.addServiceTxt("neptunelink", "tcp", "fw", FW_VERSION);
    ArduinoOTA.setHostname(HOSTNAME);
    ArduinoOTA.onStart([] { addLog("OTA in corso…"); });
    ArduinoOTA.begin();
  }
}

void loop() {
  server.handleClient();
  if (apMode) dns.processNextRequest();
  else {
    ArduinoOTA.handle();
    static uint32_t lastCheck = 0;
    if (millis() - lastCheck > 10000) {
      lastCheck = millis();
      if (WiFi.status() != WL_CONNECTED) WiFi.reconnect();
    }
  }
  delay(1);
}
