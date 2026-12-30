package com.halo.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.SweepGradient
import android.graphics.Typeface
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.chaquo.python.Python
import com.chaquo.python.android.AndroidPlatform
import org.json.JSONArray
import org.json.JSONObject

/** Owns all playback so music keeps going when the screen is off or the app is closed. */
class PlaybackService : Service() {
    inner class LocalBinder : Binder() { val service: PlaybackService get() = this@PlaybackService }

    private val binder = LocalBinder()
    val engine = AudioEngine()
    var onEvent: ((String) -> Unit)? = null
    private var tracks = JSONArray()
    private var uris = mapOf<Int, String>()
    private var queue = listOf<Int>()
    private var shuffle = false
    private var cur = -1
    private var mp: MediaPlayer? = null
    private var fileMode = false
    private var ready = true
    private var wantPlay = false
    private var scrubbing = false
    private var vol = .8f
    private var playing = false
    private var bound = false
    private var notifShown = false
    private lateinit var session: MediaSession
    private val handler = Handler(Looper.getMainLooper())
    private val am by lazy { getSystemService(AudioManager::class.java) }
    private val focus = AudioManager.OnAudioFocusChangeListener { c ->
        if (c == AudioManager.AUDIOFOCUS_LOSS || c == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) pause(true)
    }

    /** Generative tracks have no completion callback, so check their clock twice a second. */
    private val tick = object : Runnable {
        override fun run() {
            val dur = tracks.optJSONObject(cur)?.optDouble("dur", 180.0) ?: 180.0
            if (playing && !fileMode && !scrubbing && cur >= 0 && engine.position >= dur - .25) advance(1)
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate() {
        super.onCreate()
        if (!Python.isStarted()) Python.start(AndroidPlatform(this))
        engine.setLibrary(Python.getInstance().getModule("tracks").callAttr("library").toString())
        engine.start()
        session = MediaSession(this, "halo").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = play(true)
                override fun onPause() = pause(true)
                override fun onSkipToNext() = advance(1)
                override fun onSkipToPrevious() = advance(-1)
                override fun onSeekTo(pos: Long) {
                    seek(pos / 1000.0)
                    event("window.onSeek&&onSeek(" + pos / 1000.0 + ")")
                    refresh()
                }
            })
            isActive = true
        }
        if (Build.VERSION.SDK_INT >= 26) {
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(NotificationChannel("play", "Playback", NotificationManager.IMPORTANCE_LOW))
        }
        handler.post(tick)
    }

    override fun onBind(i: Intent?): IBinder { bound = true; return binder }

    override fun onUnbind(i: Intent?): Boolean {
        bound = false
        onEvent = null
        if (!playing) shutdown()
        return false
    }

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        when (i?.action) {
            "PLAY" -> play(true)
            "PAUSE" -> pause(true)
            "NEXT" -> advance(1)
            "PREV" -> advance(-1)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        session.release()
        engine.release()
        mp?.release()
        super.onDestroy()
    }

    private fun event(js: String) { onEvent?.invoke(js) }
    private fun quote(s: String) = JSONObject.quote(s)

    private fun shutdown() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        notifShown = false
        stopSelf()
    }

    private fun applyVolume() {
        val v = if (scrubbing) vol * .12f else vol
        mp?.setVolume(v, v)
    }

    // ---- artwork: the Halo record, with the song's own cover on the label when the file has one ----
    private var artId = -2
    private var artBmp: Bitmap? = null

    private fun artFor(id: Int): Bitmap? {
        if (id < 0) return null
        if (artId == id) return artBmp
        val o = tracks.optJSONObject(id) ?: return null
        artBmp = record(o.optString("color", "#888888"), o.optString("mood", ""), cover(uris[id]))
        artId = id
        return artBmp
    }

    private fun cover(u: String?): Bitmap? {
        if (u == null || u.startsWith("http")) return null
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(this, Uri.parse(u))
            r.embeddedPicture?.let { b ->
                val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(b, 0, b.size, o)
                o.inSampleSize = maxOf(1, o.outWidth / 512)
                o.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(b, 0, b.size, o)
            }
        } catch (_: Exception) { null } finally { r.release() }
    }

    private fun record(hex: String, mood: String, cover: Bitmap?): Bitmap {
        val s = 512
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val cx = s / 2f
        val r = s * .46f
        val accent = try { Color.parseColor(hex) } catch (_: Exception) { Color.GRAY }
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        c.drawColor(Color.parseColor("#0D0F11"))
        p.color = Color.parseColor("#0A0A0B"); c.drawCircle(cx, cx, r, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f; p.color = Color.parseColor("#1E1E22")
        var g = r * .4f
        while (g < r - 4) { c.drawCircle(cx, cx, g, p); g += 5f }
        p.style = Paint.Style.FILL
        p.shader = SweepGradient(cx, cx,
            intArrayOf(0x00FFFFFF, 0x30FFFFFF, 0x00FFFFFF, 0x00FFFFFF, 0x22FFFFFF, 0x00FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, .06f, .16f, .5f, .6f, .7f, 1f))
        c.drawCircle(cx, cx, r, p)
        p.shader = null
        val lr = r * .36f
        if (cover != null) {
            val sq = minOf(cover.width, cover.height)
            val src = Rect((cover.width - sq) / 2, (cover.height - sq) / 2, (cover.width + sq) / 2, (cover.height + sq) / 2)
            c.save()
            c.clipPath(Path().apply { addCircle(cx, cx, lr, Path.Direction.CW) })
            c.drawBitmap(cover, src, RectF(cx - lr, cx - lr, cx + lr, cx + lr), p)
            c.restore()
        } else {
            p.color = accent; c.drawCircle(cx, cx, lr, p)
            p.color = Color.parseColor("#15110E"); p.textAlign = Paint.Align.CENTER; p.textSize = 34f
            p.typeface = Typeface.create(Typeface.SERIF, Typeface.ITALIC)
            c.drawText(mood, cx, cx - 24f, p)
        }
        p.color = Color.parseColor("#0D0F11"); c.drawCircle(cx, cx, 8f, p)
        return bmp
    }

    // ---- notification and lock-screen controls ----
    private fun pi(action: String): PendingIntent = PendingIntent.getService(
        this, action.hashCode(), Intent(this, PlaybackService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun action(res: Int, label: String, a: String): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource("android", res), label, pi(a)).build()

    private fun notif(): Notification {
        val o = tracks.optJSONObject(cur)
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, "play") else Notification.Builder(this)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE)
        val accent = try { Color.parseColor(o?.optString("color") ?: "#888888") } catch (_: Exception) { Color.GRAY }
        return b.setSmallIcon(R.drawable.ic_halo).setLargeIcon(artFor(cur)).setColor(accent)
            .setContentTitle(o?.optString("name") ?: "Halo").setContentText(o?.optString("artist") ?: "")
            .setContentIntent(open).setOngoing(playing).setShowWhen(false).setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(android.R.drawable.ic_media_previous, "Previous", "PREV"))
            .addAction(if (playing) action(android.R.drawable.ic_media_pause, "Pause", "PAUSE") else action(android.R.drawable.ic_media_play, "Play", "PLAY"))
            .addAction(action(android.R.drawable.ic_media_next, "Next", "NEXT"))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun refresh() {
        val o = tracks.optJSONObject(cur)
        val dur = duration().takeIf { it > 0 } ?: o?.optDouble("dur", 0.0) ?: 0.0
        val art = artFor(cur)
        val mb = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, o?.optString("name") ?: "Halo")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, o?.optString("artist") ?: "")
            .putLong(MediaMetadata.METADATA_KEY_DURATION, (dur * 1000).toLong())
        if (art != null) { mb.putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, art); mb.putBitmap(MediaMetadata.METADATA_KEY_ART, art) }
        session.setMetadata(mb.build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or PlaybackState.ACTION_SEEK_TO)
            .setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (position() * 1000).toLong(), 1f).build())
        if (cur < 0 || (!playing && !notifShown)) return
        try {
            val n = notif()
            if (playing) {
                notifShown = true
                if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(1, n)
            } else {
                stopForeground(STOP_FOREGROUND_DETACH)
                getSystemService(NotificationManager::class.java).notify(1, n)
            }
        } catch (_: Exception) {}
    }

    // ---- library and queue, pushed from the UI ----
    @Synchronized fun setLibrary(json: String) {
        tracks = JSONArray(json)
        artId = -2; artBmp = null
        uris = (0 until tracks.length()).mapNotNull {
            val o = tracks.getJSONObject(it)
            if (o.has("uri")) o.getInt("id") to o.getString("uri") else null
        }.toMap()
    }
    fun setQueue(json: String) { val a = JSONArray(json); queue = (0 until a.length()).map { a.getInt(it) } }
    fun setShuffle(on: Boolean) { shuffle = on }
    fun state(): String = JSONObject().put("id", cur).put("playing", playing).toString()

    // ---- playback ----
    @Synchronized fun load(i: Int) {
        mp?.release(); mp = null; fileMode = false; ready = true; wantPlay = false; cur = i
        val u = uris[i]
        if (u == null) { engine.load(i); refresh(); return }
        engine.pause()
        try {
            mp = MediaPlayer().apply {
                setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                setDataSource(this@PlaybackService, Uri.parse(u))
                setOnCompletionListener { advance(1) }
                if (u.startsWith("http")) {
                    ready = false
                    setOnPreparedListener { ready = true; if (wantPlay) it.start(); refresh() }
                    setOnErrorListener { _, _, _ ->
                        event("window.onError&&onError(" + quote("Could not play that link. Use a direct audio link, or a public Drive or Dropbox file.") + ")")
                        true
                    }
                    prepareAsync()
                } else prepare()
            }
            fileMode = true
            applyVolume()
        } catch (e: Exception) {
            mp?.release(); mp = null
            event("window.onError&&onError(" + quote("Could not open that file. Remove it and add it again.") + ")")
        }
        refresh()
    }

    @Synchronized fun play(notify: Boolean = false) {
        am.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
        if (fileMode) { wantPlay = true; if (ready) mp?.start() } else engine.play()
        playing = true
        refresh()
        if (notify) event("window.setP&&setP(true)")
    }

    @Synchronized fun pause(notify: Boolean = false) {
        if (fileMode) { wantPlay = false; if (ready) mp?.pause() } else engine.pause()
        playing = false
        refresh()
        if (notify) event("window.setP&&setP(false)")
        if (!bound) shutdown()
    }

    /** Next or previous track from the notification, lock screen, or end of song, even with the app closed. */
    @Synchronized fun advance(d: Int) {
        val q = if (queue.isEmpty()) (0 until tracks.length()).toList() else queue
        if (q.isEmpty()) return
        val k = q.indexOf(cur)
        val n = if (shuffle) q.random() else q[(k + d + q.size).mod(q.size)]
        load(n)
        play()
        event("window.onTrack&&onTrack($n)")
    }

    fun seek(t: Double) { if (fileMode) { if (ready) mp?.seekTo((t * 1000).toInt()) } else engine.seek(t) }
    fun scrub(on: Boolean) { scrubbing = on; engine.setScrub(on); applyVolume() }
    fun scratch(speed: Double) = engine.scratch(speed)
    fun volume(v: Int) { vol = v / 100f; engine.setVolume(vol); applyVolume() }
    fun position(): Double = if (fileMode) (if (ready) (mp?.currentPosition ?: 0) else 0) / 1000.0 else engine.position
    fun duration(): Double = if (fileMode && ready) (mp?.duration ?: 0) / 1000.0 else 0.0
    fun spectrum(): String = if (fileMode) "" else engine.spectrumCsv()
}
