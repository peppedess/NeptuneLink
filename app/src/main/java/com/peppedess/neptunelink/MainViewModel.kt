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
import java.util.Locale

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
    val temps: TempHistory = TempHistory(),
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
    private var lastTempsRefresh = 0L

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
        if (now - lastTempsRefresh > 4000) {
            lastTempsRefresh = now
            runCatching { a.temps() }.getOrNull()?.let { t -> _ui.update { it.copy(temps = t) } }
        }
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

    // ---------------- controlli ----------------
    private fun f(v: Float) = String.format(Locale.US, "%.2f", v).trimEnd('0').trimEnd('.')

    fun setNozzle(t: Int) = act(if (t == 0) "Ugello spento" else "Ugello → $t°") { it.command("M104 S$t") }
    fun setBed(t: Int) = act(if (t == 0) "Piatto spento" else "Piatto → $t°") { it.command("M140 S$t") }
    fun setFan(p: Int) = act(null) { it.command(if (p <= 0) "M107" else "M106 S${(p.coerceIn(0, 100) * 255 + 50) / 100}") }
    fun setFeed(p: Int) = act("Velocità $p%") { it.command("M220 S$p") }
    fun setFlow(p: Int) = act("Flusso $p%") { it.command("M221 S$p") }
    fun babystep(dz: Float) = act("Z-offset ${if (dz > 0) "+" else ""}${f(dz)} mm") { it.command("M290 Z${f(dz)}") }
    fun setLight(on: Boolean) = act(null) { it.command(if (on) "M355 S1 P255" else "M355 S0") }
    fun jog(axis: Char, d: Float) = act(null) {
        val feed = if (axis == 'Z') 600 else 3000
        it.command("G91\nG1 $axis${f(d)} F$feed\nG90")
    }
    fun home(axes: String = "") = act(if (axes.isEmpty()) "Home in corso" else null) { it.command("G28 $axes".trim()) }
    fun motorsOff() = act("Motori disattivati") { it.command("M84") }
    fun extrude(mm: Int) {
        if (_ui.value.status.tn < 170) { _ui.update { it.copy(toast = "Scalda l'ugello ad almeno 170° prima di estrudere") }; return }
        act(null) { it.command("M83\nG1 E$mm F${if (mm > 0) 180 else 1200}") }
    }
    fun saveSettings() = act("Impostazioni salvate nella stampante") { it.command("M500") }
    fun firmwareInfo() = act("Informazioni nella console") { it.command("M115\nM503") }
    fun levelBed() = act("Livellamento avviato: dura qualche minuto") { it.command("G28\nG29\nM500") }
    fun pidNozzle(t: Int = 210) = act("Calibrazione PID ugello avviata (~5 min)") { it.command("M303 E0 S$t C8 U1\nM500") }
    fun pidBed(t: Int = 60) = act("Calibrazione PID piatto avviata (~10 min)") { it.command("M303 E-1 S$t C8 U1\nM500") }

    /** Carica o scarica il filamento: scalda, aspetta la temperatura e poi estrude o ritrae. */
    fun filament(load: Boolean, temp: Int = 210) = viewModelScope.launch {
        val a = api ?: return@launch
        val title = if (load) "Carica filamento" else "Scarica filamento"
        runCatching {
            a.command("M104 S$temp")
            _ui.update { it.copy(task = Task(title, "Riscaldamento a $temp°…", 0f)) }
            val start = System.currentTimeMillis()
            while (true) {
                val s = a.status()
                _ui.update { it.copy(status = s, task = Task(title, "Riscaldamento: ${s.tn.toInt()}° / $temp°", (s.tn / temp).coerceIn(0f, 1f))) }
                if (s.tn >= temp - 3) break
                if (System.currentTimeMillis() - start > 300_000) error("L'ugello non raggiunge la temperatura")
                delay(1500)
            }
            if (load) {
                _ui.update { it.copy(task = Task(title, "Inserisci il filamento nell'estrusore: carico 80 mm…", null)) }
                a.command("M83\nG1 E50 F300\nG1 E30 F150")
                delay(25_000)
            } else {
                _ui.update { it.copy(task = Task(title, "Ritiro il filamento…", null)) }
                a.command("M83\nG1 E5 F300\nG1 E-80 F1500")
                delay(8_000)
            }
        }.onSuccess {
            _ui.update { it.copy(task = Task(title, if (load) "Fatto: il filamento esce dall'ugello? Se no, ripeti." else "Fatto: ora puoi estrarre il filamento.", done = true)) }
        }.onFailure { e ->
            _ui.update { it.copy(task = Task(title, "", done = true, error = e.message ?: "Errore")) }
        }
    }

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
