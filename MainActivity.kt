package it.lettore

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

data class Item(val name: String, val group: String, val url: String, val series: String = "")

private val RED = Color.rgb(204, 0, 0)
private val KINDS = listOf("live", "vod", "series")
private val TITLES = listOf("TV", "Film", "Serie")

class MainActivity : Activity() {
    private lateinit var player: ExoPlayer
    private lateinit var video: PlayerView
    private lateinit var stage: FrameLayout
    private lateinit var toolbar: LinearLayout
    private lateinit var catList: ListView
    private lateinit var formatButton: Button
    private lateinit var home: ScrollView
    private lateinit var browse: LinearLayout
    private lateinit var panel: LinearLayout
    private lateinit var title: TextView
    private lateinit var search: EditText
    private lateinit var list: ListView
    private lateinit var adapter: ArrayAdapter<String>
    private var all = listOf<Item>()
    private var shown = listOf<Item>()
    private var parent: List<Item>? = null
    private var playlist = listOf<Item>()
    private val cache = mutableMapOf<String, List<Item>>()
    private var group: String? = null
    private var playing: Item? = null
    private var full = false
    private var request = 0
    private val prefs by lazy { getSharedPreferences("p", MODE_PRIVATE) }
    private val isTv by lazy { packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK) }

    private fun pref(key: String) = prefs.getString(key, "") ?: ""
    private fun save(key: String, value: String) = prefs.edit().putString(key, value).apply()
    private val source get() = pref("source").ifEmpty { if (pref("server").isNotEmpty()) "x" else "" }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player = ExoPlayer.Builder(this).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = say("Impossibile riprodurre il flusso")
        })
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        video = PlayerView(this).also { it.player = player; it.setBackgroundColor(Color.BLACK) }
        stage = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        stage.addView(video)
        formatButton = button("Formato", 12f) { chooseFormat() }.apply { visibility = View.GONE; alpha = 0.7f }
        stage.addView(formatButton, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
        stage.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
            if (r - l != or - ol || b - t != ob - ot) stage.post { applyFormat() }
        }
        buildHome()
        buildBrowse()
        val root = FrameLayout(this).apply { background = Stripes(); fitsSystemWindows = true }
        root.addView(home); root.addView(browse)
        buildLoading()
        root.addView(loading, FrameLayout.LayoutParams(dp(360), -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        setContentView(root)
        showHome()
        if (lists().isEmpty() && source.isNotEmpty()) storeList("Lista 1")
        reload()
        checkUpdate()
    }

    private fun shape(from: Int, to: Int, stroke: Int) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(from, to)).apply {
            cornerRadius = dp(12).toFloat(); setStroke(dp(if (stroke == Color.WHITE) 4 else 1), stroke)
        }

    private fun button(label: String, size: Float, from: Int = 0xCC2B2B33.toInt(), to: Int = 0xCC0D0D10.toInt(),
                       action: () -> Unit) = Button(this).apply {
        text = label; textSize = size; isAllCaps = false; setTextColor(Color.WHITE)
        setPadding(dp(4), 0, dp(4), 0)
        background = StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_focused), shape(from, to, Color.WHITE))
            addState(intArrayOf(android.R.attr.state_pressed), shape(to, from, Color.WHITE))
            addState(intArrayOf(), shape(from, to, 0x55FFFFFF))
        }
        setOnClickListener { action() }
    }

    private fun row(height: Int, vararg views: View) = LinearLayout(this).apply {
        views.forEach { v ->
            addView(v, LinearLayout.LayoutParams(0, height, 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
        }
    }

    private fun buildHome() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val logo = ImageView(this).apply { setImageResource(R.drawable.logo); adjustViewBounds = true }
        top.addView(logo, LinearLayout.LayoutParams(dp(90), dp(64)))
        top.addView(TextView(this).apply {
            text = "  HYPER TV"; textSize = 24f; setTextColor(Color.WHITE)
            setTypeface(null, android.graphics.Typeface.BOLD_ITALIC)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        top.addView(TextClock(this).apply {
            format24Hour = "HH:mm  dd/MM/yyyy"; format12Hour = "HH:mm  dd/MM/yyyy"
            textSize = 14f; setTextColor(Color.WHITE)
        })
        top.addView(button("⟳", 24f) { refreshAll() }.apply { contentDescription = "Aggiorna liste" },
            LinearLayout.LayoutParams(dp(56), dp(48)).apply { leftMargin = dp(12) })
        box.addView(top)
        box.addView(row(dp(140),
            button("📺\nLIVE TV", 26f, 0xFFFF3B30.toInt(), 0xFF7A0000.toInt()) { section(0) },
            button("🎬\nFILM", 26f, 0xFF3A3A44.toInt(), 0xFF101014.toInt()) { section(1) },
            button("🎞\nSERIE", 26f, 0xFFB00000.toInt(), 0xFF2A0000.toInt()) { section(2) }))
        box.addView(row(dp(44), button("★ Preferiti", 14f) { favorites() },
            button("⏺ Registrazioni", 14f) { recordings() }, button("⏹ Ferma REC", 14f) { stopRecording() }))
        box.addView(row(dp(44), button("☰ Playlist", 13f) { playlists() }, button("+ Xtream", 13f) { login() },
            button("+ M3U", 13f) { askM3u() }, button("+ File", 13f) { pickFile() }))
        box.addView(TextView(this).apply {
            text = "Developed by NON SI PUO' FARE"; textSize = 12f
            setTextColor(Color.WHITE); gravity = Gravity.CENTER
        })
        home = ScrollView(this).apply { isFillViewport = true; addView(box) }
    }

    private lateinit var loading: LinearLayout
    private lateinit var loadingText: TextView
    private lateinit var bar: ProgressBar

    private fun buildLoading() {
        loadingText = TextView(this).apply { setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        bar.progressTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
        bar.indeterminateTintList = bar.progressTintList
        loading = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; visibility = View.GONE
            setPadding(dp(16), dp(10), dp(16), dp(10))
            background = shape(0xF0202026.toInt(), 0xF0000000.toInt(), Color.RED)
            addView(loadingText); addView(bar, LinearLayout.LayoutParams(-1, -2))
        }
    }

    // Percentuale se il server dichiara la dimensione, altrimenti i MB scaricati.
    private fun progress(done: Long, total: Long) = runOnUiThread {
        bar.isIndeterminate = total <= 0
        if (total > 0) bar.progress = (done * 100 / total).toInt()
        val mb = String.format("%.1f MB", done / 1048576.0)
        loadingText.text = if (total > 0) "Download lista: ${bar.progress}%  ($mb)" else "Download lista: $mb"
    }

    private fun buildBrowse() {
        title = TextView(this).apply { textSize = 22f; setTextColor(Color.WHITE); gravity = Gravity.CENTER }
        search = EditText(this).apply { hint = "Cerca"; setSingleLine() }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = render()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        list = ListView(this)
        list.adapter = adapter
        list.selector = ColorDrawable(0x80000000.toInt())
        list.isDrawSelectorOnTop = true
        list.setOnItemClickListener { _, _, i, _ -> open(shown[i]) }
        list.setOnItemLongClickListener { _, _, i, _ -> menu(shown[i]); true }
        catList = ListView(this)
        catList.selector = ColorDrawable(0x80000000.toInt())
        catList.isDrawSelectorOnTop = true
        catList.setOnItemClickListener { _, _, i, _ ->
            group = if (i == 0) null else groups[i]; render(); list.setSelection(0)
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(search)
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        title.maxLines = 1
        toolbar = row(dp(44), title, button("Home", 12f) { showHome() },
            button("Intero", 12f) { if (playing != null) setFull(true) },
            button("Formato", 12f) { chooseFormat() }, button("Ferma REC", 12f) { stopRecording() })
        listOf<View>(catList, panel, toolbar).forEach { it.setBackgroundColor(0x99000000.toInt()) }
        val columns = LinearLayout(this)
        columns.addView(catList, LinearLayout.LayoutParams(0, -1, 1.3f))
        columns.addView(panel, LinearLayout.LayoutParams(0, -1, 2f))
        columns.addView(stage, LinearLayout.LayoutParams(0, -1, 3f))
        browse = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(toolbar)
            addView(columns, LinearLayout.LayoutParams(-1, 0, 1f))
        }
    }

    private val formats = listOf("Originale", "16:9", "4:3", "21:9", "Esteso (riempi)", "Zoom (taglia i bordi)")

    private fun chooseFormat() {
        AlertDialog.Builder(this).setTitle("Formato video")
            .setSingleChoiceItems(formats.toTypedArray(), prefs.getInt("format", 0)) { dialog, i ->
                prefs.edit().putInt("format", i).apply()
                applyFormat()
                dialog.dismiss()
            }.show()
    }

    // 0 originale, 1-3 proporzioni fisse, 4 riempie il riquadro, 5 ingrandisce.
    private fun applyFormat() {
        val format = prefs.getInt("format", 0)
        var w = -1
        var h = -1
        val ratio = listOf(16f / 9f, 4f / 3f, 21f / 9f).getOrNull(format - 1)
        if (ratio != null && stage.width > 0 && stage.height > 0) {
            w = stage.width
            h = (w / ratio).toInt()
            if (h > stage.height) { h = stage.height; w = (h * ratio).toInt() }
        }
        video.resizeMode = when (format) { 0 -> 0; 5 -> 4; else -> 3 }
        video.layoutParams = FrameLayout.LayoutParams(w, h, Gravity.CENTER)
    }

    private fun setFull(value: Boolean) {
        full = value
        formatButton.visibility = if (value) View.VISIBLE else View.GONE
        val visibility = if (value) View.GONE else View.VISIBLE
        panel.visibility = visibility; catList.visibility = visibility; toolbar.visibility = visibility
        if (value) video.requestFocus() else list.requestFocus()
    }

    private fun showHome() {
        request++; loading.visibility = View.GONE
        player.stop(); playing = null; setFull(false)
        browse.visibility = View.GONE; home.visibility = View.VISIBLE
    }

    override fun onBackPressed() {
        val up = parent
        when {
            full -> setFull(false)
            up != null -> show(title.tag as String, up)
            browse.visibility == View.VISIBLE -> showHome()
            else -> super.onBackPressed()
        }
    }

    // A schermo intero: su e giù cambiano canale, OK mette in pausa.
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (full && e.action == KeyEvent.ACTION_DOWN) when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP -> { zap(-1); return true }
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN -> { zap(1); return true }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                if (e.repeatCount == 0) { if (player.isPlaying) player.pause() else player.play() }
                return true
            }
        }
        return super.dispatchKeyEvent(e)
    }

    private fun zap(step: Int) {
        val i = shown.indexOf(playing)
        if (i < 0) return
        val next = shown[(i + step + shown.size) % shown.size]
        if (next.series.isEmpty()) { play(next); say(next.name) }
    }

    override fun onStop() { super.onStop(); player.pause() }
    override fun onDestroy() { player.release(); super.onDestroy() }
    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_SHORT).show()

    // All'avvio ricarica la lista salvata.
    private fun reload() {
        when (source) {
            "x" -> fetch("live") {}
            "m3u" -> load({ parse(get(pref("url"))) }) { playlist = it; say("Lista aggiornata") }
            "file" -> load({ readFile(Uri.parse(pref("file"))) }) { playlist = it; say("Lista aggiornata") }
        }
    }

    private fun section(i: Int) {
        current = i
        if (source.isEmpty()) { say("Prima inserisci l'accesso o una lista"); return }
        if (source == "x") { fetch(KINDS[i]) { show(TITLES[i], it) }; return }
        val items = playlist.filter {
            val u = it.url.lowercase()
            val kind = when {
                "/series/" in u -> 2
                "/movie/" in u || u.endsWith(".mp4") || u.endsWith(".mkv") || u.endsWith(".avi") -> 1
                else -> 0
            }
            kind == i
        }
        if (playlist.isEmpty()) reload() else show(TITLES[i], items)
    }

    private fun ask(heading: String, fields: List<String>, done: (List<String>) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val inputs = fields.map { f -> EditText(this).apply {
            hint = f; setSingleLine()
            if (f == "password") inputType = 129
            box.addView(this)
        } }
        AlertDialog.Builder(this).setTitle(heading).setView(box).setPositiveButton("Salva") { _, _ ->
            val values = inputs.map { it.text.toString().trim() }
            fields.zip(values).forEach { save(it.first, it.second) }
            done(values)
        }.show()
    }

    private var current = -1
    private val keys = listOf("source", "nome", "server", "utente", "password", "url", "file")

    private fun lists(): List<JSONObject> = JSONArray(pref("lists").ifEmpty { "[]" }).objects()
    private fun writeLists(items: List<JSONObject>) = save("lists", JSONArray(items).toString())

    private fun storeList(name: String) {
        val items = lists().toMutableList()
        val title = name.ifEmpty { "Lista ${items.size + 1}" }
        save("nome", title); save("source", source)
        val entry = JSONObject()
        keys.forEach { entry.put(it, pref(it)) }
        val i = items.indexOfFirst { it.optString("nome") == title }
        if (i < 0) items.add(entry) else items[i] = entry
        writeLists(items)
    }

    private fun forget() {
        request++; loading.visibility = View.GONE
        cache.clear(); playlist = listOf(); player.stop(); playing = null
    }

    private fun activate(entry: JSONObject) {
        forget()
        keys.forEach { save(it, entry.optString(it)) }
        reload()
        say("Playlist: ${entry.optString("nome")}")
    }

    private fun playlists() {
        val items = lists()
        if (items.isEmpty()) { say("Aggiungi una playlist con i pulsanti +"); return }
        val names = items.map {
            val n = it.optString("nome")
            if (n == pref("nome")) "● $n" else n
        }
        AlertDialog.Builder(this).setTitle("Cambia playlist")
            .setItems(names.toTypedArray()) { _, i -> activate(items[i]) }
            .setNeutralButton("Elimina...") { _, _ ->
                AlertDialog.Builder(this).setTitle("Quale eliminare?")
                    .setItems(names.toTypedArray()) { _, i ->
                        val rest = items.filterIndexed { n, _ -> n != i }
                        writeLists(rest)
                        if (items[i].optString("nome") == pref("nome")) {
                            if (rest.isNotEmpty()) activate(rest[0])
                            else { forget(); keys.forEach { save(it, "") } }
                        }
                    }.show()
            }.show()
    }

    private fun added(type: String, name: String) {
        forget()
        save("source", type); storeList(name); reload()
    }
    private fun login() = ask("Nuova playlist Xtream", listOf("nome", "server", "utente", "password")) {
        added("x", it[0])
    }
    private fun askM3u() = ask("Nuova playlist M3U", listOf("nome", "url")) { added("m3u", it[0]) }
    private fun pickFile() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
    }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        runCatching { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        save("file", uri.toString())
        added("file", "File ${lists().size + 1}")
    }

    private fun <T> load(work: () -> T, done: (T) -> Unit) {
        val n = ++request
        loadingText.text = "Connessione..."; bar.isIndeterminate = true
        loading.visibility = View.VISIBLE
        thread {
            val result = runCatching(work)
            runOnUiThread {
                if (n == request && !isDestroyed) loading.visibility = View.GONE
                if (n == request && !isDestroyed)
                    result.mapCatching(done).onFailure { say("Caricamento non riuscito. Controlla i dati.") }
            }
        }
    }

    private fun get(url: String, report: Boolean = true): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000
        val total = c.contentLength.toLong()
        val out = java.io.ByteArrayOutputStream()
        c.inputStream.use { input ->
            val buffer = ByteArray(65536)
            var shownAt = 0L
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (report && System.currentTimeMillis() - shownAt > 200) {
                    shownAt = System.currentTimeMillis()
                    progress(out.size().toLong(), total)
                }
            }
        }
        return out.toString("UTF-8")
    }

    private fun readFile(uri: Uri) =
        parse(contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() })

    private fun parse(text: String): List<Item> {
        val out = mutableListOf<Item>()
        var info: String? = null
        for (line in text.lineSequence().map { it.trim() }) {
            if (line.startsWith("#EXTINF")) info = line
            else if (info != null && line.isNotEmpty() && !line.startsWith("#")) {
                val name = info.replace(Regex("\"[^\"]*\""), "").substringAfter(',', "Senza nome")
                val g = Regex("group-title=\"([^\"]*)\"").find(info)?.groupValues?.get(1) ?: "Altro"
                out.add(Item(name, g, line)); info = null
            }
        }
        return out
    }

    private val host get() = pref("server").trimEnd('/')
    private fun api(action: String) = "$host/player_api.php?username=${Uri.encode(pref("utente"))}" +
        "&password=${Uri.encode(pref("password"))}&action=$action"
    private fun stream(kind: String, id: String, ext: String) =
        "$host/$kind/${Uri.encode(pref("utente"))}/${Uri.encode(pref("password"))}/$id.$ext"
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private fun download(kind: String): List<Item> {
        val names = JSONArray(get(api("get_${kind}_categories"))).objects()
            .associate { it.getString("category_id") to it.getString("category_name") }
        val action = if (kind == "series") "get_series" else "get_${kind}_streams"
        return JSONArray(get(api(action))).objects().map {
            val g = names[it.optString("category_id")] ?: "Altro"
            val id = it.optString(if (kind == "series") "series_id" else "stream_id")
            val url = when (kind) {
                "live" -> stream("live", id, "m3u8")
                "vod" -> stream("movie", id, it.optString("container_extension", "mp4"))
                else -> ""
            }
            Item(it.optString("name"), g, url, if (kind == "series") id else "")
        }
    }

    private fun fetch(kind: String, done: (List<Item>) -> Unit) {
        val saved = cache[kind]
        if (saved != null) { done(saved); return }
        load({ download(kind) }) { cache[kind] = it; done(it) }
    }

    private fun refreshAll() {
        when (source) {
            "" -> say("Prima aggiungi una playlist")
            "x" -> load({ KINDS.associateWith { download(it) } }) { cache.clear(); cache.putAll(it); say("Liste aggiornate") }
            else -> reload()
        }
    }

    private val adult = Regex("adult|xxx|porn|erotic|18\\s*\\+|\\+\\s*18", RegexOption.IGNORE_CASE)
    private fun isAdult(group: String) = adult.containsMatchIn(group)

    private fun play(item: Item) {
        playing = item
        player.setMediaItem(MediaItem.fromUri(item.url)); player.prepare(); player.play()
    }

    private fun open(item: Item) {
        if (item.series.isEmpty()) {
            if (item == playing) setFull(true) else play(item)
            return
        }
        val back = all
        val heading = title.text.toString()
        load({
            val seasons = JSONObject(get(api("get_series_info") + "&series_id=${item.series}")).getJSONObject("episodes")
            seasons.keys().asSequence().toList().flatMap { s ->
                seasons.getJSONArray(s).objects().map {
                    Item(it.optString("title"), "Stagione $s",
                        stream("series", it.getString("id"), it.optString("container_extension", "mp4")))
                }
            }
        }) { show(item.name, it); parent = back; title.tag = heading }
    }

    private fun show(heading: String, items: List<Item>) {
        title.text = heading; all = items; parent = null; group = null
        home.visibility = View.GONE; browse.visibility = View.VISIBLE
        search.setText(""); showCategories(); render(); list.requestFocus()
    }

    private fun favoriteItems(): List<Item> {
        val a = JSONArray(pref("fav").ifEmpty { "[]" })
        return a.objects().map {
            Item(it.getString("n"), it.getString("g"), it.getString("u"), it.optString("s"))
        }
    }
    private fun favorites() { current = -1; show("Preferiti", favoriteItems()) }

    private fun toggleFavorite(item: Item) {
        val items = favoriteItems().toMutableList()
        val removed = items.removeAll { it.url == item.url && it.series == item.series }
        if (!removed) items.add(item)
        save("fav", JSONArray(items.map {
            JSONObject().put("n", it.name).put("g", it.group).put("u", it.url).put("s", it.series)
        }).toString())
        say(if (removed) "Rimosso dai preferiti" else "Aggiunto ai preferiti")
        if (title.text.toString() == "Preferiti") all = items
        render()
    }

    private fun menu(item: Item) {
        if (title.text.toString() == "Registrazioni") {
            AlertDialog.Builder(this).setTitle("Eliminare la registrazione?")
                .setPositiveButton("Elimina") { _, _ ->
                    player.stop(); playing = null
                    Uri.parse(item.url).path?.let { java.io.File(it).delete() }
                    recordings()
                }.setNegativeButton("Annulla", null).show()
            return
        }
        AlertDialog.Builder(this).setTitle(item.name)
            .setItems(arrayOf("Preferiti: aggiungi o togli", "Registra")) { _, i ->
                when {
                    i == 0 -> toggleFavorite(item)
                    item.url.isEmpty() -> say("Apri prima la serie")
                    else -> record(item)
                }
            }.show()
    }

    private fun record(item: Item) {
        val path = item.url.substringBefore('?').lowercase()
        if (listOf(".mp4", ".mkv", ".avi").any { path.endsWith(it) }) { say("Si registrano solo i canali in diretta"); return }
        if (Recorder.active) { say("C'è già una registrazione in corso"); return }
        // Per i canali Xtream si registra il flusso .ts.
        val url = if (source == "x" && item.url.startsWith("$host/live/")) item.url.removeSuffix(".m3u8") + ".ts" else item.url
        val minutes = listOf(30, 60, 120, 180)
        AlertDialog.Builder(this).setItems(minutes.map { "$it minuti" }.toTypedArray()) { _, i ->
            player.stop(); playing = null
            val intent = Intent(this, Recorder::class.java)
                .putExtra("url", url).putExtra("name", item.name).putExtra("minutes", minutes[i])
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            say("Registrazione avviata")
        }.show()
    }

    private fun stopRecording() {
        if (Recorder.active) { Recorder.stop = true; say("Chiusura della registrazione...") }
        else say("Nessuna registrazione in corso")
    }

    private fun recordings() {
        current = -1
        val files = getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES)?.listFiles().orEmpty()
        show("Registrazioni", files.sortedByDescending { it.lastModified() }
            .map { Item(it.nameWithoutExtension, "Registrazioni", Uri.fromFile(it).toString()) })
    }

    private var groups = listOf<String>()

    private fun showCategories() {
        val counts = all.groupingBy { it.group }.eachCount()
        val sorted = counts.keys.sorted().sortedBy { isAdult(it) }
        groups = listOf("Tutte") + sorted
        catList.adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1,
            listOf("Tutte (${all.size})") + sorted.map { "$it (${counts[it]})" })
    }

    private fun render() {
        val q = search.text.toString()
        shown = all.filter { (group == null || it.group == group) && it.name.contains(q, true) }.sortedBy { isAdult(it.group) }
        val fav = favoriteItems().map { it.url + it.series }.toSet()
        val position = list.firstVisiblePosition
        adapter.clear()
        adapter.addAll(shown.map { if (it.url + it.series in fav) "★ ${it.name}" else it.name })
        list.setSelection(position)
    }

    private fun checkUpdate() {
        if (BuildConfig.REPO.isEmpty()) return
        thread {
            runCatching {
                val r = JSONObject(get("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest", false))
                val tag = r.getString("tag_name")
                if (tag == "v${BuildConfig.VERSION_NAME}") return@thread
                val apk = r.getJSONArray("assets").getJSONObject(0).getString("browser_download_url")
                runOnUiThread {
                    if (!isFinishing) AlertDialog.Builder(this).setTitle("È disponibile la versione $tag")
                        .setPositiveButton("Scarica") { _, _ -> startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(apk))) }
                        .setNegativeButton("Più tardi", null).show()
                }
            }
        }
    }
}

// Sfondo rosso con fasce diagonali in stile sportivo.
class Stripes : android.graphics.drawable.Drawable() {
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun draw(canvas: android.graphics.Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        paint.shader = android.graphics.LinearGradient(0f, 0f, w, h,
            intArrayOf(0xFF2A0000.toInt(), RED, 0xFF4A0000.toInt()), null, android.graphics.Shader.TileMode.CLAMP)
        canvas.drawRect(bounds, paint)
        paint.shader = null
        fun band(x: Float, width: Float, color: Int) {
            paint.color = color
            val path = android.graphics.Path()
            path.moveTo(x, h); path.lineTo(x + h * 0.7f, 0f)
            path.lineTo(x + h * 0.7f + width, 0f); path.lineTo(x + width, h); path.close()
            canvas.drawPath(path, paint)
        }
        band(w * 0.52f, w * 0.12f, 0x55000000)
        band(w * 0.66f, w * 0.025f, 0x40FFFFFF)
        band(w * 0.71f, w * 0.008f, 0x40FFFFFF)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(filter: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}
