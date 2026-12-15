package com.peppedess.neptunelink

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Un'operazione lunga in corso (upload, aggiornamento…) mostrata in un dialog. */
data class Task(val title: String, val step: String, val progress: Float? = null, val done: Boolean = false, val error: String? = null)

/** Proposta di stampa dopo un upload. */
data class PrintOffer(val name: String)

data class UpdateInfo(
    val release: GhRelease,
    val firmwareNewer: Boolean,
    val appNewer: Boolean,
)

data class UiState(
    val host: String? = null,
    val searching: Boolean = false,
    val reachable: Boolean = false,
    val status: PrinterStatus = PrinterStatus(),
    val files: FileList = FileList(),
    val log: List<String> = emptyList(),
    val task: Task? = null,
    val offer: PrintOffer? = null,
    val update: UpdateInfo? = null,
    val toast: String? = null,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val ctx get() = getApplication<Application>()
    private val _ui = MutableStateFlow(UiState(host = Prefs.host(app)))
    val ui: StateFlow<UiState> = _ui.asStateFlow()

    private var api: NeptuneApi? = Prefs.host(app)?.let { NeptuneApi(it) }
    private var logSeq = 0L
    private var pollJob: Job? = null
    private var lastFilesRefresh = 0L
    private var lastUpdateCheck = 0L

    init {
        if (api == null) search()
    }

    // ---------------- ciclo di aggiornamento (solo con app in primo piano) ----------------
    fun setForeground(fg: Boolean) {
        pollJob?.cancel()
        if (fg) pollJob = viewModelScope.launch {
            while (true) {
                poll()
                delay(2000)
            }
        }
    }

    private suspend fun poll() {
        val a = api ?: return
        val s = runCatching { a.status() }.getOrNull()
        if (s == null) {
            _ui.update { it.copy(reachable = false) }
            return
        }
        val wasActive = _ui.value.status.active
        _ui.update { it.copy(reachable = true, status = s) }
        Notifications.handleTransition(ctx, s)
        if (s.active) PrintMonitorService.start(ctx)
        runCatching { a.log(logSeq) }.getOrNull()?.let { chunk ->
            logSeq = chunk.next
            if (chunk.lines.isNotEmpty()) _ui.update { it.copy(log = (it.log + chunk.lines).takeLast(300)) }
        }
        val now = System.currentTimeMillis()
        if (now - lastFilesRefresh > 15000 || wasActive != s.active) refreshFiles()
        if (s.fw.isNotEmpty() && now - lastUpdateCheck > 6 * 3600_000L) checkUpdates(silent = true)
    }

    fun refreshFiles() = viewModelScope.launch {
        lastFilesRefresh = System.currentTimeMillis()
        runCatching { api?.files() }.getOrNull()?.let { f -> _ui.update { it.copy(files = f) } }
    }

    // ---------------- ricerca / impostazione stampante ----------------
    fun search() = viewModelScope.launch {
        _ui.update { it.copy(searching = true) }
        val found = Discovery.find(ctx)
        if (found != null) setHost(found) else _ui.update { it.copy(searching = false, toast = if (it.host == null) null else "Stampante non trovata in rete") }
        _ui.update { it.copy(searching = false) }
    }

    fun setHost(h: String?) {
        val norm = h?.trim()?.let { if (it.startsWith("http")) it.trimEnd('/') else "http://${it.trimEnd('/')}" }
        Prefs.setHost(ctx, norm)
        api = norm?.let { NeptuneApi(it) }
        logSeq = 0
        _ui.update { UiState(host = norm) }
        if (norm != null) viewModelScope.launch { poll(); refreshFiles() }
    }

    fun provision(ssid: String, pass: String) = viewModelScope.launch {
        _ui.update { it.copy(task = Task("Configurazione Wi-Fi", "Avvio…")) }
        runCatching {
            Provisioner.provision(ctx, ssid, pass) { step -> _ui.update { it.copy(task = it.task?.copy(step = step)) } }
        }.onSuccess {
            _ui.update { it.copy(task = it.task?.copy(step = "Collegata! Cerco la stampante sulla rete di casa…")) }
            delay(12000)  // riavvio della XIAO + connessione al Wi-Fi di casa
            var found: String? = null
            repeat(4) { if (found == null) found = Discovery.find(ctx, 8000) }
            if (found != null) {
                setHost(found)
                _ui.update { it.copy(task = Task("Configurazione Wi-Fi", "Tutto pronto ✔", done = true)) }
            } else {
                _ui.update { it.copy(task = Task("Configurazione Wi-Fi", "", done = true, error = "La XIAO non si vede ancora in rete. Controlla nome e password del Wi-Fi (solo 2,4 GHz) e riprova con \"Cerca\".")) }
            }
        }.onFailure { e ->
            _ui.update { it.copy(task = Task("Configurazione Wi-Fi", "", done = true, error = e.message ?: "Errore")) }
        }
    }

    // ---------------- file e stampa ----------------
    fun upload(uri: Uri, thenAsk: Boolean = true) = viewModelScope.launch {
        val a = api ?: run { _ui.update { it.copy(toast = "Prima collega la stampante") }; return@launch }
        val name = NeptuneApi.displayName(ctx.contentResolver, uri)
        _ui.update { it.copy(task = Task("Caricamento", name, 0f)) }
        runCatching {
            a.uploadGcode(ctx.contentResolver, ctx.cacheDir, uri, name) { step, p ->
                _ui.update { it.copy(task = Task("Caricamento", "$step\n$name", p)) }
            }
        }.onSuccess {
            refreshFiles()
            val idle = _ui.value.status.state == "idle"
            _ui.update {
                it.copy(
                    task = null,
                    offer = if (thenAsk && idle) PrintOffer(NeptuneApi.safeName(name)) else null,
                    toast = if (thenAsk && idle) null else "Caricato: $name",
                )
            }
        }.onFailure { e ->
            _ui.update { it.copy(task = Task("Caricamento", name, done = true, error = e.message ?: "Errore")) }
        }
    }

    fun print(name: String) = act("Stampa avviata") { it.print(name); PrintMonitorService.start(ctx) }
    fun delete(name: String) = act("Eliminato") { it.delete(name); refreshFiles() }
    fun pause() = act(null) { it.pause() }
    fun resume() = act(null) { it.resume() }
    fun cancel() = act("Stampa annullata") { it.cancel() }
    fun emergency() = act("Arresto di emergenza inviato") { it.emergency() }
    fun preheat(n: Int, b: Int) = act(if (n == 0) "Riscaldamento spento" else "Preriscaldo $n°/$b°") { it.preheat(n, b) }
    fun command(g: String) = act(null) { it.command(g) }

    private fun act(ok: String?, block: suspend (NeptuneApi) -> Unit) = viewModelScope.launch {
        val a = api ?: return@launch
        runCatching { block(a) }
            .onSuccess { if (ok != null) _ui.update { it.copy(toast = ok) }; poll() }
            .onFailure { e -> _ui.update { it.copy(toast = e.message ?: "Errore") } }
    }

    fun dismissOffer() = _ui.update { it.copy(offer = null) }
    fun dismissTask() = _ui.update { it.copy(task = null) }
    fun toastShown() = _ui.update { it.copy(toast = null) }

    // ---------------- aggiornamenti ----------------
    fun checkUpdates(silent: Boolean = false) = viewModelScope.launch {
        lastUpdateCheck = System.currentTimeMillis()
        runCatching { Updater.latest() }
            .onSuccess { r ->
                val fw = _ui.value.status.fw
                val info = UpdateInfo(
                    release = r,
                    firmwareNewer = fw.isNotEmpty() && r.firmware != null && Updater.newer(r.version, fw),
                    appNewer = r.apk != null && Updater.newer(r.version, BuildConfig.VERSION_NAME),
                )
                _ui.update { it.copy(update = info, toast = if (!silent && !info.firmwareNewer && !info.appNewer) "È tutto aggiornato" else it.toast) }
            }
            .onFailure { e -> if (!silent) _ui.update { it.copy(toast = "Controllo aggiornamenti: ${e.message}") } }
    }

    fun updateFirmware() = viewModelScope.launch {
        val a = api ?: return@launch
        val r = _ui.value.update?.release ?: return@launch
        val asset = r.firmware ?: return@launch
        if (_ui.value.status.active) { _ui.update { it.copy(toast = "Aspetta la fine della stampa") }; return@launch }
        val t = "Aggiornamento firmware ${r.version}"
        runCatching {
            val bin = Updater.download(asset.url, File(ctx.cacheDir, "fw.bin")) { p -> _ui.update { it.copy(task = Task(t, "Download…", p)) } }
            a.uploadFirmware(bin) { p -> _ui.update { it.copy(task = Task(t, "Invio alla XIAO…", p)) } }
            bin.delete()
            _ui.update { it.copy(task = Task(t, "Riavvio della XIAO…", null)) }
            delay(8000)
            var ok = false
            repeat(15) { if (!ok) { ok = runCatching { a.status().fw == r.version }.getOrDefault(false); if (!ok) delay(2000) } }
            if (!ok) error("La XIAO non risponde ancora: riprova tra poco")
        }.onSuccess {
            _ui.update { it.copy(task = Task(t, "Firmware aggiornato ✔", done = true), update = it.update?.copy(firmwareNewer = false)) }
        }.onFailure { e ->
            _ui.update { it.copy(task = Task(t, "", done = true, error = e.message ?: "Errore")) }
        }
    }
}
