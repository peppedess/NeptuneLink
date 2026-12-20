// UsbSerialHost.h — XIAO ESP32-S3 come host USB verso la porta USB della stampante.
// Driver per chip CH340/CH341 (quello della Elegoo Neptune 3 Pro) + fallback CDC-ACM generico.
#pragma once
#include <Arduino.h>
#include "usb/usb_host.h"
#include "freertos/stream_buffer.h"

class UsbSerialHost {
public:
  using LogFn = void (*)(const String &);

  void begin(uint32_t baud, LogFn log) {
    _baud = baud;
    _log = log;
    _rx = xStreamBufferCreate(16384, 1);
    _ctrlDone = xSemaphoreCreateBinary();
    _outDone = xSemaphoreCreateBinary();
    _outMutex = xSemaphoreCreateMutex();
    _evt = xQueueCreate(8, sizeof(Evt));
    xTaskCreatePinnedToCore(libTask, "usb_lib", 4096, this, 20, nullptr, 0);
    xTaskCreatePinnedToCore(clientTask, "usb_cli", 4096, this, 19, nullptr, 0);
    xTaskCreatePinnedToCore(manageTask, "usb_mgr", 6144, this, 10, nullptr, 0);
  }

  bool connected() const { return _ready; }
  String deviceInfo() const { return _info; }

  // Scrive dati verso la stampante. Ritorna false se non collegata o timeout.
  bool write(const uint8_t *data, size_t len) {
    if (!_ready || !_out) return false;
    if (xSemaphoreTake(_outMutex, pdMS_TO_TICKS(2000)) != pdTRUE) return false;
    bool ok = true;
    while (len && ok) {
      size_t n = len > _outMps * 4 ? _outMps * 4 : len;
      if (n > _out->data_buffer_size) n = _out->data_buffer_size;
      memcpy(_out->data_buffer, data, n);
      _out->num_bytes = n;
      xSemaphoreTake(_outDone, 0);
      if (!_ready || usb_host_transfer_submit(_out) != ESP_OK) { ok = false; break; }
      if (xSemaphoreTake(_outDone, pdMS_TO_TICKS(3000)) != pdTRUE) { ok = false; break; }
      if (_out->status != USB_TRANSFER_STATUS_COMPLETED) { ok = false; break; }
      data += n; len -= n;
    }
    xSemaphoreGive(_outMutex);
    return ok;
  }
  bool write(const String &s) { return write((const uint8_t *)s.c_str(), s.length()); }

  // Legge byte ricevuti (non bloccante).
  size_t read(uint8_t *buf, size_t max) { return xStreamBufferReceive(_rx, buf, max, 0); }

private:
  enum EvtType : uint8_t { EV_NEW, EV_GONE };
  struct Evt { EvtType type; uint8_t addr; };
  enum Kind { K_NONE, K_CH340, K_CDC };

  uint32_t _baud = 115200;
  LogFn _log = nullptr;
  StreamBufferHandle_t _rx;
  SemaphoreHandle_t _ctrlDone, _outDone, _outMutex;
  QueueHandle_t _evt;
  usb_host_client_handle_t _client = nullptr;
  usb_device_handle_t _dev = nullptr;
  usb_transfer_t *_ctrl = nullptr, *_in = nullptr, *_out = nullptr;
  uint8_t _ifNum = 0, _dataIf = 0, _epIn = 0, _epOut = 0;
  uint16_t _outMps = 64, _inMps = 64;
  volatile bool _ready = false, _inBusy = false;
  bool _claimedCtrl = false, _claimedData = false;
  Kind _kind = K_NONE;
  uint16_t _ch340Ver = 0;
  String _info;

  void log(const String &s) { if (_log) _log("[USB] " + s); }

  // ---------------- task ----------------
  static bool enumFilter(const usb_device_desc_t *dev, uint8_t *bConfigurationValue) {
    *bConfigurationValue = 1;  // accetta tutti, prima configurazione
    return true;
  }

  static void libTask(void *arg) {
    usb_host_config_t cfg = {};
    cfg.skip_phy_setup = false;
    cfg.intr_flags = ESP_INTR_FLAG_LEVEL1;
    // Arduino-ESP32 >= 3.3.11 compila la libreria con il filtro di enumerazione attivo:
    // senza questa callback NESSUN dispositivo viene enumerato (in silenzio).
    cfg.enum_filter_cb = enumFilter;
    ESP_ERROR_CHECK(usb_host_install(&cfg));
    for (;;) {
      uint32_t flags;
      usb_host_lib_handle_events(portMAX_DELAY, &flags);
      if (flags & USB_HOST_LIB_EVENT_FLAGS_NO_CLIENTS) usb_host_device_free_all();
    }
  }

  static void clientCb(const usb_host_client_event_msg_t *msg, void *arg) {
    auto *self = (UsbSerialHost *)arg;
    Evt e;
    if (msg->event == USB_HOST_CLIENT_EVENT_NEW_DEV) { e.type = EV_NEW; e.addr = msg->new_dev.address; }
    else { e.type = EV_GONE; e.addr = 0; self->_ready = false; }
    xQueueSend(self->_evt, &e, 0);
  }

  static void clientTask(void *arg) {
    auto *self = (UsbSerialHost *)arg;
    vTaskDelay(pdMS_TO_TICKS(200));  // lascia installare la libreria
    usb_host_client_config_t c = {};
    c.is_synchronous = false;
    c.max_num_event_msg = 5;
    c.async.client_event_callback = clientCb;
    c.async.callback_arg = self;
    while (usb_host_client_register(&c, &self->_client) != ESP_OK) vTaskDelay(pdMS_TO_TICKS(100));
    for (;;) usb_host_client_handle_events(self->_client, portMAX_DELAY);
  }

  static void manageTask(void *arg) {
    auto *self = (UsbSerialHost *)arg;
    while (!self->_client) vTaskDelay(pdMS_TO_TICKS(50));
    self->log("in attesa della stampante sulla porta USB…");
    uint8_t rejected[8] = {0};   // indirizzi già scartati (hub, lettori SD…)
    int nRejected = 0;
    bool reportedEmpty = false;
    uint32_t startMs = millis();
    for (;;) {
      Evt e;
      if (xQueueReceive(self->_evt, &e, pdMS_TO_TICKS(3000)) == pdTRUE) {
        if (e.type == EV_NEW) {
          if (self->_dev) continue;
          if (!self->openDevice(e.addr)) {
            self->closeDevice();
            if (nRejected < 8) rejected[nRejected++] = e.addr;
          }
        } else {
          if (self->_dev) { self->log("stampante scollegata"); self->closeDevice(); }
          nRejected = 0;  // qualcosa è cambiato: riprova tutto
        }
        continue;
      }
      // Ogni 3 s, se non c'è una stampante aperta, guarda i dispositivi già presenti:
      // se la stampante era collegata prima dell'avvio, l'evento "nuovo dispositivo" può essere perso.
      if (self->_dev) continue;
      uint8_t addrs[8]; int n = 0;
      if (usb_host_device_addr_list_fill(sizeof addrs, addrs, &n) != ESP_OK) continue;
      if (n == 0) {
        if (!reportedEmpty && millis() - startMs > 6000) {
          reportedEmpty = true;
          self->log("nessun dispositivo USB rilevato: stampante accesa? cavo dati? adattatore OTG?");
        }
        nRejected = 0;
        continue;
      }
      reportedEmpty = false;
      for (int i = 0; i < n && !self->_dev; i++) {
        bool skip = false;
        for (int j = 0; j < nRejected; j++) if (rejected[j] == addrs[i]) skip = true;
        if (skip) continue;
        char b[48]; snprintf(b, sizeof b, "dispositivo già presente all'indirizzo %d", addrs[i]);
        self->log(b);
        if (!self->openDevice(addrs[i])) {
          self->closeDevice();
          if (nRejected < 8) rejected[nRejected++] = addrs[i];
        }
      }
    }
  }

  // ---------------- callback trasferimenti ----------------
  static void ctrlCb(usb_transfer_t *t) { xSemaphoreGive(((UsbSerialHost *)t->context)->_ctrlDone); }
  static void outCb(usb_transfer_t *t) { xSemaphoreGive(((UsbSerialHost *)t->context)->_outDone); }
  static void inCb(usb_transfer_t *t) {
    auto *self = (UsbSerialHost *)t->context;
    if (t->status == USB_TRANSFER_STATUS_COMPLETED) {
      if (t->actual_num_bytes) xStreamBufferSend(self->_rx, t->data_buffer, t->actual_num_bytes, 0);
      if (self->_ready && usb_host_transfer_submit(t) == ESP_OK) return;
    } else if (self->_ready && (t->status == USB_TRANSFER_STATUS_TIMED_OUT || t->status == USB_TRANSFER_STATUS_OVERFLOW)) {
      if (usb_host_transfer_submit(t) == ESP_OK) return;
    }
    self->_inBusy = false;
  }

  // ---------------- control transfer ----------------
  bool control(uint8_t reqType, uint8_t req, uint16_t value, uint16_t index, uint8_t *data, uint16_t len) {
    usb_setup_packet_t *s = (usb_setup_packet_t *)_ctrl->data_buffer;
    s->bmRequestType = reqType;
    s->bRequest = req;
    s->wValue = value;
    s->wIndex = index;
    s->wLength = len;
    bool in = reqType & 0x80;
    if (!in && len && data) memcpy(_ctrl->data_buffer + 8, data, len);
    _ctrl->num_bytes = 8 + len;
    _ctrl->device_handle = _dev;
    _ctrl->bEndpointAddress = 0;
    _ctrl->callback = ctrlCb;
    _ctrl->context = this;
    _ctrl->timeout_ms = 1000;
    xSemaphoreTake(_ctrlDone, 0);
    if (usb_host_transfer_submit_control(_client, _ctrl) != ESP_OK) return false;
    if (xSemaphoreTake(_ctrlDone, pdMS_TO_TICKS(1500)) != pdTRUE) return false;
    if (_ctrl->status != USB_TRANSFER_STATUS_COMPLETED) return false;
    if (in && len && data) memcpy(data, _ctrl->data_buffer + 8, len);
    return true;
  }

  // ---------------- apertura dispositivo ----------------
  bool openDevice(uint8_t addr) {
    if (usb_host_device_open(_client, addr, &_dev) != ESP_OK) { _dev = nullptr; log("open fallita"); return false; }
    const usb_device_desc_t *dd;
    usb_host_get_device_descriptor(_dev, &dd);
    const usb_config_desc_t *cd;
    if (usb_host_get_active_config_descriptor(_dev, &cd) != ESP_OK) return false;
    char b[96];
    snprintf(b, sizeof b, "dispositivo VID=%04X PID=%04X", dd->idVendor, dd->idProduct);
    log(b);

    _kind = K_NONE;
    if (dd->idVendor == 0x1A86) _kind = K_CH340;

    // Cerca un'interfaccia con bulk IN + bulk OUT.
    int off = 0;
    const usb_standard_desc_t *d = (const usb_standard_desc_t *)cd;
    int ctrlIf = -1;
    int curIf = -1, curClass = -1;
    uint8_t in = 0, out = 0; uint16_t inMps = 64, outMps = 64; int bulkIf = -1;
    while ((d = usb_parse_next_descriptor(d, cd->wTotalLength, &off)) != nullptr) {
      if (d->bDescriptorType == USB_B_DESCRIPTOR_TYPE_INTERFACE) {
        const usb_intf_desc_t *i = (const usb_intf_desc_t *)d;
        curIf = i->bInterfaceNumber; curClass = i->bInterfaceClass;
        if (curClass == 0x02 && ctrlIf < 0) ctrlIf = curIf;  // CDC control
        if (i->bAlternateSetting != 0) curIf = -1;
      } else if (d->bDescriptorType == USB_B_DESCRIPTOR_TYPE_ENDPOINT && curIf >= 0) {
        const usb_ep_desc_t *ep = (const usb_ep_desc_t *)d;
        if ((ep->bmAttributes & 0x03) != 0x02) continue;  // solo bulk
        if (bulkIf >= 0 && bulkIf != curIf) continue;
        bulkIf = curIf;
        if (ep->bEndpointAddress & 0x80) { in = ep->bEndpointAddress; inMps = ep->wMaxPacketSize; }
        else { out = ep->bEndpointAddress; outMps = ep->wMaxPacketSize; }
        if (_kind == K_NONE && curClass == 0x0A) _kind = K_CDC;
      }
    }
    if (!in || !out || bulkIf < 0) { log("dispositivo ignorato (hub o senza porta seriale)"); return false; }
    // Accetta solo convertitori seriali: CH340 oppure CDC-ACM. Così, con un hub USB in mezzo,
    // lettori di schede, schede di rete ecc. vengono ignorati e si aspetta la stampante.
    if (_kind == K_NONE) { log("dispositivo ignorato (non è una porta seriale)"); return false; }
    _dataIf = bulkIf;
    _ifNum = (_kind == K_CDC && ctrlIf >= 0) ? ctrlIf : bulkIf;
    _epIn = in; _epOut = out; _inMps = inMps ? inMps : 64; _outMps = outMps ? outMps : 64;

    if (usb_host_interface_claim(_client, _dev, _dataIf, 0) != ESP_OK) { log("claim fallito"); return false; }
    _claimedData = true;
    if (_ifNum != _dataIf && usb_host_interface_claim(_client, _dev, _ifNum, 0) == ESP_OK) _claimedCtrl = true;

    usb_host_transfer_alloc(64, 0, &_ctrl);
    usb_host_transfer_alloc(_inMps * 8, 0, &_in);
    usb_host_transfer_alloc(_outMps * 8, 0, &_out);

    bool ok = (_kind == K_CH340) ? initCh340() : initCdc();
    if (!ok) { log("configurazione seriale fallita"); return false; }

    _in->device_handle = _dev; _in->bEndpointAddress = _epIn; _in->callback = inCb; _in->context = this;
    _in->num_bytes = _inMps * 8; _in->timeout_ms = 0;
    _out->device_handle = _dev; _out->bEndpointAddress = _epOut; _out->callback = outCb; _out->context = this;
    _out->timeout_ms = 2000;

    xStreamBufferReset(_rx);
    _ready = true;
    _inBusy = true;
    if (usb_host_transfer_submit(_in) != ESP_OK) { _inBusy = false; _ready = false; return false; }
    snprintf(b, sizeof b, "%s %04X:%04X @ %lu baud", _kind == K_CH340 ? "CH340" : "CDC-ACM", dd->idVendor, dd->idProduct, (unsigned long)_baud);
    _info = b;
    log("collegata: " + _info);
    return true;
  }

  void closeDevice() {
    _ready = false;
    if (_in) { for (int i = 0; i < 100 && _inBusy; i++) vTaskDelay(pdMS_TO_TICKS(10)); }
    if (_dev) {
      if (_in && _inBusy) usb_host_endpoint_halt(_dev, _epIn), usb_host_endpoint_flush(_dev, _epIn), vTaskDelay(pdMS_TO_TICKS(50));
      if (_claimedData) usb_host_interface_release(_client, _dev, _dataIf);
      if (_claimedCtrl) usb_host_interface_release(_client, _dev, _ifNum);
    }
    _claimedData = _claimedCtrl = false;
    xSemaphoreTake(_outMutex, pdMS_TO_TICKS(3000));
    if (_ctrl) usb_host_transfer_free(_ctrl), _ctrl = nullptr;
    if (_in) usb_host_transfer_free(_in), _in = nullptr;
    if (_out) usb_host_transfer_free(_out), _out = nullptr;
    xSemaphoreGive(_outMutex);
    if (_dev) usb_host_device_close(_client, _dev), _dev = nullptr;
    _info = "";
    _inBusy = false;
  }

  // ---------------- CH340 (sequenza come il driver Linux ch341.c) ----------------
  bool ch340Divisor(uint32_t baud, uint16_t &val) {
    const uint32_t CLK = 48000000;
    for (int ps = 3; ps >= 0; ps--) {
      uint32_t fact = 1u << (12 - 3 * ps);
      uint32_t base = CLK / fact;
      uint32_t div = (base + baud / 2) / baud;  // arrotondamento
      if (div >= 2 && div <= 256) {
        // preferisci il prescaler più grande che ci sta (come Linux)
        val = ((256 - div) << 8) | ps;
        return true;
      }
    }
    return false;
  }

  bool initCh340() {
    uint8_t ver[2] = {0, 0};
    if (!control(0xC0, 0x5F, 0, 0, ver, 2)) return false;
    _ch340Ver = ver[0];
    if (!control(0x40, 0xA1, 0, 0, nullptr, 0)) return false;  // serial init
    uint16_t v;
    if (!ch340Divisor(_baud, v)) return false;
    if (_ch340Ver > 0x27) v |= 0x80;  // niente buffering a pacchetto intero
    if (!control(0x40, 0x9A, 0x1312, v, nullptr, 0)) return false;
    // LCR: abilita RX/TX, 8N1
    if (!control(0x40, 0x9A, 0x2518, 0x00C3, nullptr, 0)) return false;
    // DTR+RTS attivi (logica invertita)
    if (!control(0x40, 0xA4, (uint16_t)~(0x20 | 0x40) & 0xFF, 0, nullptr, 0)) return false;
    char b[48]; snprintf(b, sizeof b, "CH340 versione 0x%02X", _ch340Ver); log(b);
    return true;
  }

  bool initCdc() {
    uint8_t lc[7] = {(uint8_t)_baud, (uint8_t)(_baud >> 8), (uint8_t)(_baud >> 16), (uint8_t)(_baud >> 24), 0, 0, 8};
    control(0x21, 0x20, 0, _ifNum, lc, 7);       // SET_LINE_CODING (alcuni device non lo supportano: ignora)
    control(0x21, 0x22, 0x03, _ifNum, nullptr, 0);  // DTR|RTS
    return true;
  }
};
