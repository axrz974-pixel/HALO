package com.halo.music

import android.Manifest
import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.provider.OpenableColumns
import android.view.InputDevice
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.webkit.JavascriptInterface
import android.webkit.WebView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Shows the HTML/CSS UI and handles imports. Playback lives in PlaybackService so it survives leaving the app. */
class MainActivity : AppCompatActivity() {
    private val prefs by lazy { getSharedPreferences("halo", Context.MODE_PRIVATE) }
    private lateinit var web: WebView
    private lateinit var libJson: String
    private var svc: PlaybackService? = null
    private var loaded = false

    private val notifPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(n: ComponentName?, b: IBinder?) {
            val s = (b as PlaybackService.LocalBinder).service
            svc = s
            s.setLibrary(libJson)
            s.onEvent = { js -> runOnUiThread { web.evaluateJavascript(js, null) } }
            if (!loaded) { loaded = true; web.loadUrl("file:///android_asset/index.html") }
        }
        override fun onServiceDisconnected(n: ComponentName?) { svc = null }
    }

    private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        if (picked.isNotEmpty()) Thread { importAll(picked) }.start()
    }

    /** Local files are played in place; files from cloud providers such as Google Drive are copied into app storage. */
    private fun importAll(picked: List<Uri>) {
        val saved = JSONArray(prefs.getString("songs", "[]"))
        val have = (0 until saved.length()).map { val o = saved.getJSONObject(it); o.optString("src", o.getString("uri")) }.toSet()
        val failed = mutableListOf<String>()
        picked.forEachIndexed { n, u ->
            if (u.toString() in have) return@forEachIndexed
            val name = displayName(u)
            status("Adding " + (n + 1) + " of " + picked.size + ": " + name)
            var play = u
            try {
                val cloud = u.authority?.startsWith("com.android.") != true
                if (cloud) {
                    play = copyLocal(u, name)
                } else {
                    try { contentResolver.takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
                }
                val d = describe(play, name).put("src", u.toString())
                if (d.getDouble("dur") > 0) saved.put(d) else { deleteCopy(play); failed.add(name) }
            } catch (e: Exception) {
                deleteCopy(play); failed.add(name)
            }
        }
        prefs.edit().putString("songs", saved.toString()).apply()
        runOnUiThread { pushLibrary() }
        if (failed.isNotEmpty()) toast("Could not add: " + failed.joinToString(", "))
    }

    private fun copyLocal(u: Uri, name: String): Uri {
        val dir = File(filesDir, "songs").apply { mkdirs() }
        val f = File(dir, UUID.randomUUID().toString() + "_" + name.replace(Regex("[^A-Za-z0-9._-]"), "_"))
        try {
            contentResolver.openInputStream(u)!!.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        } catch (e: Exception) { f.delete(); throw e }
        return Uri.fromFile(f)
    }

    private fun deleteCopy(u: Uri) {
        if (u.scheme == "file") u.path?.let { if (it.startsWith(filesDir.path)) File(it).delete() }
    }

    private fun status(msg: String) = runOnUiThread {
        web.evaluateJavascript("window.onStatus&&onStatus(" + JSONObject.quote(msg) + ")", null)
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        libJson = buildLibrary()
        web = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            addJavascriptInterface(Bridge(), "Android")
        }
        setContentView(web)
        val intent = Intent(this, PlaybackService::class.java)
        startService(intent)
        bindService(intent, conn, Context.BIND_AUTO_CREATE)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notifPerm.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    /** The rotary crown arrives as a scroll event; hand it to the page so it can scroll the song list. */
    override fun onGenericMotionEvent(ev: MotionEvent): Boolean {
        if (Build.VERSION.SDK_INT >= 26 && ev.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER) && ev.action == MotionEvent.ACTION_SCROLL) {
            val px = -ev.getAxisValue(MotionEvent.AXIS_SCROLL) * ViewConfiguration.get(this).scaledVerticalScrollFactor
            web.evaluateJavascript("window.onCrown&&onCrown($px)", null)
            return true
        }
        return super.onGenericMotionEvent(ev)
    }

    /** Some watches report a phone-sized density, so also look at the real diagonal when the device reports a plausible dpi. */
    private fun smallPhysicalScreen(): Boolean {
        val dm = resources.displayMetrics
        if (dm.xdpi < 100f || dm.ydpi < 100f) return false
        return Math.hypot((dm.widthPixels / dm.xdpi).toDouble(), (dm.heightPixels / dm.ydpi).toDouble()) < 3.6
    }

    override fun onDestroy() {
        svc?.onEvent = null
        unbindService(conn)
        web.destroy()
        super.onDestroy()
    }

    private fun buildLibrary(): String =
        Python.getInstance().getModule("tracks").callAttr("library", prefs.getString("songs", "[]")).toString()

    private fun pushLibrary() {
        libJson = buildLibrary()
        svc?.setLibrary(libJson)
        web.evaluateJavascript("window.onLibrary(" + JSONObject.quote(libJson) + ")", null)
    }

    private fun toast(msg: String) = runOnUiThread {
        web.evaluateJavascript("window.onError&&onError(" + JSONObject.quote(msg) + ")", null)
    }

    private fun displayName(u: Uri): String {
        var name = ""
        contentResolver.query(u, null, null, null, null)?.use { c ->
            val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && i >= 0) name = c.getString(i) ?: ""
        }
        return name.ifBlank { u.lastPathSegment ?: "song" }
    }

    private fun describe(u: Uri, name: String): JSONObject {
        var title = ""; var artist = ""; var dur = 0.0
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(this, u)
            title = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE) ?: ""
            artist = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST) ?: ""
            dur = (r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toDoubleOrNull() ?: 0.0) / 1000
        } catch (_: Exception) {
        } finally { r.release() }
        return JSONObject().put("uri", u.toString()).put("name", name).put("title", title).put("artist", artist).put("dur", dur)
    }

    inner class Bridge {
        @JavascriptInterface fun library(): String = libJson
        @JavascriptInterface fun state(): String = svc?.state() ?: """{"id":-1,"playing":false}"""
        @JavascriptInterface fun isWatch(): Boolean =
            (getSystemService(Context.UI_MODE_SERVICE) as UiModeManager).currentModeType == Configuration.UI_MODE_TYPE_WATCH ||
                resources.configuration.smallestScreenWidthDp < 300 || smallPhysicalScreen()
        @JavascriptInterface fun addSongs() { runOnUiThread { picker.launch(arrayOf("audio/*")) } }
        @JavascriptInterface fun addLink(raw: String) {
            Thread {
                val n = JSONObject(Python.getInstance().getModule("tracks").callAttr("normalize_link", raw).toString())
                if (n.has("error")) { toast(n.getString("error")); return@Thread }
                val url = n.getString("url")
                val saved = JSONArray(prefs.getString("songs", "[]"))
                val known = (0 until saved.length()).any { saved.getJSONObject(it).getString("uri") == url }
                if (!known) {
                    saved.put(JSONObject().put("uri", url).put("src", url).put("name", n.getString("title"))
                        .put("title", n.getString("title")).put("artist", n.getString("artist")).put("dur", 0))
                    prefs.edit().putString("songs", saved.toString()).apply()
                }
                runOnUiThread {
                    pushLibrary()
                    web.evaluateJavascript("window.onLinkAdded&&onLinkAdded(" + JSONObject.quote(url) + ")", null)
                }
            }.start()
        }
        @JavascriptInterface fun remove(uri: String) {
            val saved = JSONArray(prefs.getString("songs", "[]")); val keep = JSONArray()
            for (i in 0 until saved.length()) if (saved.getJSONObject(i).getString("uri") != uri) keep.put(saved.getJSONObject(i))
            prefs.edit().putString("songs", keep.toString()).apply()
            deleteCopy(Uri.parse(uri))
            try { contentResolver.releasePersistableUriPermission(Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: Exception) {}
            runOnUiThread { pushLibrary() }
        }
        @JavascriptInterface fun queue(json: String) { svc?.setQueue(json) }
        @JavascriptInterface fun shuffle(on: Boolean) { svc?.setShuffle(on) }
        @JavascriptInterface fun load(i: Int) { svc?.load(i) }
        @JavascriptInterface fun play() { svc?.play() }
        @JavascriptInterface fun pause() { svc?.pause() }
        @JavascriptInterface fun seek(t: Double) { svc?.seek(t) }
        @JavascriptInterface fun scrub(on: Boolean) { svc?.scrub(on) }
        @JavascriptInterface fun scratch(speed: Double) { svc?.scratch(speed) }
        @JavascriptInterface fun volume(v: Int) { svc?.volume(v) }
        @JavascriptInterface fun position(): Double = svc?.position() ?: 0.0
        @JavascriptInterface fun duration(): Double = svc?.duration() ?: 0.0
        @JavascriptInterface fun spectrum(): String = svc?.spectrum() ?: ""
    }
}
