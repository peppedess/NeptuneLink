// GcodeFile.h — lettura in streaming di file G-code compressi (gzip) dalla flash,
// e scrittura compressa al volo per i file caricati non compressi.
#pragma once
#include <Arduino.h>
#include <FS.h>
#include "miniz.h"  // miniz nella ROM dell'ESP32-S3 (tinfl/tdefl)
#include "esp_rom_crc.h"

// ---------------- Lettore: gzip -> righe di G-code ----------------
class GcodeReader {
public:
  ~GcodeReader() { close(); }

  bool open(fs::FS &fs, const String &path) {
    close();
    _f = fs.open(path, "r");
    if (!_f) return false;
    _size = _f.size();
    _dict = (uint8_t *)malloc(TINFL_LZ_DICT_SIZE);
    _inf = (tinfl_decompressor *)malloc(sizeof(tinfl_decompressor));
    _inBuf = (uint8_t *)malloc(IN_SZ);
    if (!_dict || !_inf || !_inBuf) { close(); return false; }
    tinfl_init(_inf);
    _inPos = _inLen = 0; _inEof = false; _pos = _lim = 0; _done = false; _err = false;
    return skipGzipHeader();
  }

  void close() {
    if (_f) _f.close();
    free(_dict); free(_inf); free(_inBuf);
    _dict = nullptr; _inf = nullptr; _inBuf = nullptr;
  }

  // Legge la prossima riga (senza \n). false a fine file o errore.
  bool readLine(String &out) {
    out = "";
    for (;;) {
      if (_pos >= _lim) {
        if (!refill()) return out.length() > 0;
      }
      char c = (char)_dict[_pos++];
      if (c == '\n') return true;
      if (c != '\r') {
        if (out.length() < 255) out += c;
      }
    }
  }

  // Byte compressi già letti dal file (per la percentuale).
  size_t consumed() const { return _f ? (_f.position() - (_inLen - _inPos)) : 0; }
  size_t size() const { return _size; }
  bool error() const { return _err; }

private:
  static constexpr size_t IN_SZ = 4096;
  File _f;
  size_t _size = 0;
  uint8_t *_dict = nullptr, *_inBuf = nullptr;
  tinfl_decompressor *_inf = nullptr;
  size_t _inPos = 0, _inLen = 0, _pos = 0, _lim = 0;
  bool _inEof = false, _done = false, _err = false;

  int rawByte() {
    if (_inPos >= _inLen) {
      _inLen = _f.read(_inBuf, IN_SZ); _inPos = 0;
      if (_inLen == 0) { _inEof = true; return -1; }
    }
    return _inBuf[_inPos++];
  }

  bool skipGzipHeader() {
    uint8_t h[10];
    for (int i = 0; i < 10; i++) { int b = rawByte(); if (b < 0) return false; h[i] = b; }
    if (h[0] != 0x1F || h[1] != 0x8B || h[2] != 8) return false;
    uint8_t flg = h[3];
    if (flg & 4) { int l = rawByte(); l |= rawByte() << 8; while (l-- > 0) rawByte(); }
    if (flg & 8) { int b; while ((b = rawByte()) > 0) {} }
    if (flg & 16) { int b; while ((b = rawByte()) > 0) {} }
    if (flg & 2) { rawByte(); rawByte(); }
    return true;
  }

  bool refill() {
    if (_done || _err) return false;
    for (;;) {
      if (_inPos >= _inLen && !_inEof) {
        _inLen = _f.read(_inBuf, IN_SZ); _inPos = 0;
        if (_inLen == 0) _inEof = true;
      }
      size_t inBytes = _inLen - _inPos;
      size_t start = _lim & (TINFL_LZ_DICT_SIZE - 1);
      size_t outBytes = TINFL_LZ_DICT_SIZE - start;
      tinfl_status st = tinfl_decompress(_inf, _inBuf + _inPos, &inBytes, _dict, _dict + start, &outBytes,
                                         _inEof ? 0 : TINFL_FLAG_HAS_MORE_INPUT);
      _inPos += inBytes;
      _pos = start; _lim = start + outBytes;
      if (st == TINFL_STATUS_DONE) _done = true;
      else if (st < 0) { _err = true; }
      else if (st == TINFL_STATUS_NEEDS_MORE_INPUT && _inEof) { _err = true; }
      if (outBytes) return true;
      if (_done || _err) return false;
    }
  }
};

// ---------------- Scrittore: accetta gzip già pronto oppure testo e lo comprime ----------------
class GcodeWriter {
public:
  ~GcodeWriter() { abort(); }

  bool begin(fs::FS &fs, const String &path) {
    abort();
    _path = path; _fs = &fs;
    _f = fs.open(path, "w");
    _first = true; _passthrough = false; _ok = (bool)_f; _in = 0; _crc = 0;
    return _ok;
  }

  bool write(const uint8_t *data, size_t len) {
    if (!_ok) return false;
    if (_first) {
      _first = false;
      if (len >= 2 && data[0] == 0x1F && data[1] == 0x8B) {
        _passthrough = true;
      } else {
        _defl = (tdefl_compressor *)heap_caps_malloc(sizeof(tdefl_compressor), MALLOC_CAP_SPIRAM | MALLOC_CAP_8BIT);
        if (!_defl) _defl = (tdefl_compressor *)malloc(sizeof(tdefl_compressor));
        _outBuf = (uint8_t *)malloc(OUT_SZ);
        if (!_defl || !_outBuf) return fail();
        // livello ~3: veloce, compressione G-code tipicamente 4-6x
        if (tdefl_init(_defl, nullptr, nullptr, 32) != TDEFL_STATUS_OKAY) return fail();
        static const uint8_t hdr[10] = {0x1F, 0x8B, 8, 0, 0, 0, 0, 0, 0, 3};
        if (_f.write(hdr, 10) != 10) return fail();
      }
    }
    if (_passthrough) {
      if (_f.write(data, len) != len) return fail();
      return true;
    }
    _in += len;
    _crc = esp_rom_crc32_le(_crc, data, len);
    return deflate(data, len, TDEFL_NO_FLUSH);
  }

  // Chiude il file. Ritorna false se qualcosa è andato storto (file rimosso).
  bool end() {
    if (!_ok) { abort(); return false; }
    if (!_passthrough && !_first) {
      if (!deflate(nullptr, 0, TDEFL_FINISH)) { abort(); return false; }
      uint8_t tr[8] = {(uint8_t)_crc, (uint8_t)(_crc >> 8), (uint8_t)(_crc >> 16), (uint8_t)(_crc >> 24), (uint8_t)_in, (uint8_t)(_in >> 8), (uint8_t)(_in >> 16), (uint8_t)(_in >> 24)};
      _f.write(tr, 8);
    }
    _f.close();
    freeBufs();
    if (_first) { _fs->remove(_path); return false; }  // file vuoto
    return true;
  }

  void abort() {
    if (_f) { _f.close(); if (_fs) _fs->remove(_path); }
    freeBufs();
    _ok = false;
  }

private:
  static constexpr size_t OUT_SZ = 8192;
  fs::FS *_fs = nullptr;
  String _path;
  File _f;
  bool _first = true, _passthrough = false, _ok = false;
  uint32_t _in = 0, _crc = 0;
  tdefl_compressor *_defl = nullptr;
  uint8_t *_outBuf = nullptr;

  bool fail() { _ok = false; return false; }
  void freeBufs() {
    if (_defl) heap_caps_free(_defl), _defl = nullptr;
    if (_outBuf) free(_outBuf), _outBuf = nullptr;
  }

  bool deflate(const uint8_t *data, size_t len, tdefl_flush flush) {
    for (;;) {
      size_t inBytes = len, outBytes = OUT_SZ;
      tdefl_status st = tdefl_compress(_defl, data, &inBytes, _outBuf, &outBytes, flush);
      if (st < 0) return fail();
      if (outBytes && _f.write(_outBuf, outBytes) != outBytes) return fail();
      data += inBytes; len -= inBytes;
      if (flush == TDEFL_FINISH) { if (st == TDEFL_STATUS_DONE) return true; }
      else if (len == 0) return true;
    }
  }
};
