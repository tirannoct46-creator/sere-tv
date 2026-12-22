package it.lettore

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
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

class MainActivity : Activity() {
    private lateinit var player: ExoPlayer
    private lateinit var panel: LinearLayout
    private lateinit var search: EditText
    private lateinit var adapter: ArrayAdapter<String>
    private var all = listOf<Item>()
    private var shown = listOf<Item>()
    private var group: String? = null
    private var host = ""; private var user = ""; private var pass = ""
    private var request = 0
    private val prefs by lazy { getSharedPreferences("p", MODE_PRIVATE) }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        player = ExoPlayer.Builder(this).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = say("Impossibile riprodurre il flusso")
        })
        val video = PlayerView(this).also { it.player = player }
        adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        val list = ListView(this)
        list.adapter = adapter
        list.setOnItemClickListener { _, _, i, _ -> open(shown[i]) }
        search = EditText(this).apply { hint = "Cerca"; setSingleLine() }
        search.addTextChangedListener(object : TextWatcher {
            override fun afterTextChanged(s: Editable?) = render()
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
        })
        val bar = LinearLayout(this)
        fun button(label: String, action: () -> Unit) = bar.addView(
            Button(this).apply { text = label; setOnClickListener { action() } },
            LinearLayout.LayoutParams(0, -2, 1f))
        button("M3U") { ask("Playlist M3U", listOf("url")) { loadM3u(it[0]) } }
        button("File") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), 1)
        }
        button("Xtream") { ask("Xtream Codes", listOf("server", "utente", "password")) {
            host = it[0].trimEnd('/'); user = it[1]; pass = it[2]; chooseKind()
        } }
        button("Categorie") {
            val groups = arrayOf("Tutte") + all.map { it.group }.distinct().sorted()
            AlertDialog.Builder(this).setItems(groups) { _, i ->
                group = if (i == 0) null else groups[i]; render()
            }.show()
        }
        panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(this@MainActivity).apply {
                text = "SERENA TV"; textSize = 26f; gravity = android.view.Gravity.CENTER
                setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(0xFFF2C14E.toInt())
            })
            addView(bar); addView(search); addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; fitsSystemWindows = true
            addView(video, LinearLayout.LayoutParams(-1, 0, 2f))
            addView(panel, LinearLayout.LayoutParams(-1, 0, 3f))
        }
        setContentView(root)
        checkUpdate()
    }

    // In orizzontale il video occupa lo schermo; in verticale torna l'elenco.
    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        panel.visibility = if (c.orientation == Configuration.ORIENTATION_LANDSCAPE) View.GONE else View.VISIBLE
    }
    override fun onStop() { super.onStop(); player.pause() }
    override fun onDestroy() { player.release(); super.onDestroy() }

    private fun say(t: String) = Toast.makeText(this, t, Toast.LENGTH_LONG).show()

    private fun ask(title: String, fields: List<String>, done: (List<String>) -> Unit) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val inputs = fields.map { f -> EditText(this).apply {
            hint = f; setSingleLine(); setText(prefs.getString(f, ""))
            if (f == "password") inputType = 129
            box.addView(this)
        } }
        AlertDialog.Builder(this).setTitle(title).setView(box).setPositiveButton("Carica") { _, _ ->
            val values = inputs.map { it.text.toString().trim() }
            val edit = prefs.edit()
            fields.zip(values).forEach { edit.putString(it.first, it.second) }
            edit.apply()
            done(values)
        }.show()
    }

    private fun <T> load(work: () -> T, done: (T) -> Unit) {
        val n = ++request
        say("Caricamento...")
        thread {
            val result = runCatching(work)
            runOnUiThread {
                if (n == request && !isDestroyed)
                    result.mapCatching(done).onFailure { say("Caricamento non riuscito. Controlla i dati.") }
            }
        }
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 60000
        return c.inputStream.bufferedReader().use { it.readText() }
    }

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

    private fun loadM3u(url: String) = load({ parse(get(url)) }) { show(it) }

    override fun onActivityResult(code: Int, result: Int, data: Intent?) {
        val uri = data?.data ?: return
        load({ parse(contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }) }) { show(it) }
    }

    private fun api(action: String) = "$host/player_api.php?username=${Uri.encode(user)}" +
        "&password=${Uri.encode(pass)}&action=$action"
    private fun stream(kind: String, id: String, ext: String) =
        "$host/$kind/${Uri.encode(user)}/${Uri.encode(pass)}/$id.$ext"
    private fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }

    private fun chooseKind() {
        AlertDialog.Builder(this).setItems(arrayOf("Canali TV", "Film", "Serie")) { _, i ->
            val kind = listOf("live", "vod", "series")[i]
            load({
                val names = JSONArray(get(api("get_${kind}_categories"))).objects()
                    .associate { it.getString("category_id") to it.getString("category_name") }
                val action = if (i == 2) "get_series" else "get_${kind}_streams"
                JSONArray(get(api(action))).objects().map {
                    val g = names[it.optString("category_id")] ?: "Altro"
                    val id = it.optString(if (i == 2) "series_id" else "stream_id")
                    val url = when (i) {
                        0 -> stream("live", id, "m3u8")
                        1 -> stream("movie", id, it.optString("container_extension", "mp4"))
                        else -> ""
                    }
                    Item(it.optString("name"), g, url, if (i == 2) id else "")
                }
            }) { show(it) }
        }.show()
    }

    private fun open(item: Item) {
        if (item.series.isEmpty()) {
            player.setMediaItem(MediaItem.fromUri(item.url)); player.prepare(); player.play()
            return
        }
        load({
            val seasons = JSONObject(get(api("get_series_info") + "&series_id=${item.series}")).getJSONObject("episodes")
            seasons.keys().asSequence().toList().flatMap { s ->
                seasons.getJSONArray(s).objects().map {
                    Item(it.optString("title"), "Stagione $s",
                        stream("series", it.getString("id"), it.optString("container_extension", "mp4")))
                }
            }
        }) { show(it) }
    }

    private fun show(items: List<Item>) {
        all = items; group = null; search.setText(""); render()
        say("${items.size} elementi")
    }

    private fun render() {
        val q = search.text.toString()
        shown = all.filter { (group == null || it.group == group) && it.name.contains(q, true) }
        adapter.clear(); adapter.addAll(shown.map { it.name })
    }

    private fun checkUpdate() {
        if (BuildConfig.REPO.isEmpty()) return
        thread {
            runCatching {
                val r = JSONObject(get("https://api.github.com/repos/${BuildConfig.REPO}/releases/latest"))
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
