package com.halo.music

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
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
        return b.setSmallIcon(R.drawable.ic_halo)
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
        session.setMetadata(MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, o?.optString("name") ?: "Halo")
            .putString(MediaMetadata.METADATA_KEY_ARTIST, o?.optString("artist") ?: "").build())
        session.setPlaybackState(PlaybackState.Builder()
            .setActions(PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS)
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
                    setOnPreparedListener { ready = true; if (wantPlay) it.start() }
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
