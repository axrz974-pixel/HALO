package com.halo.music;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ConcurrentLinkedQueue;

/** Native generative synth: renders each track live to an AudioTrack, with seek and scrub support. */
public class AudioEngine implements Runnable {
    static final int SR = 44100, SINE = 0, SAW = 1, SQ = 2, TRI = 3, NOISE = 4, KICK = 5;
    static final int[] AT = {SAW, SQ, TRI, SINE}, PT = {SAW, TRI, TRI, SINE};
    static final double[] AV = {.07, .05, .16, .12}, AF = {2400, 1800, 1400, 3000}, AD = {2.5, 1.4, 3, 6};
    static final double[] PV = {.03, .05, .08, .1}, PF = {900, 1200, 900, 1600};
    static int rs = 12345;

    static final class Track { int bpm, root, kind; int[] scale, prog, arp; }

    static final class V {
        int type, n, age, attN; double f, ph, v, amp, dm, a, z; boolean send, raw;
        double next() {
            double s;
            switch (type) {
                case SINE: s = Math.sin(6.283185307 * ph); break;
                case SAW: s = 2 * ph - 1; break;
                case SQ: s = ph < .5 ? 1 : -1; break;
                case TRI: s = 4 * Math.abs(ph - .5) - 1; break;
                case NOISE: rs ^= rs << 13; rs ^= rs >>> 17; rs ^= rs << 5; s = rs / 2147483648.0; break;
                default: f = 45 + 105 * Math.exp(-age / 1764.0); s = Math.sin(6.283185307 * ph);
            }
            if (type == NOISE) { z += a * (s - z); s -= z; }
            else if (type != KICK) { z += a * (s - z); s = z; }
            ph += f / SR; if (ph >= 1) ph -= 1;
            double e;
            if (age < attN) e = v * age / attN;
            else { if (age == attN) amp = v; amp *= dm; e = amp; }
            age++;
            return s * e;
        }
        boolean done() { return age >= n; }
    }

    private Track[] lib = new Track[0];
    private volatile Track cur;
    private volatile boolean playing, scrubbing, reset, running = true;
    private volatile double seekT = -1, pos, vol = .8;
    private volatile float[] spec = new float[64];
    private final ConcurrentLinkedQueue<V> pend = new ConcurrentLinkedQueue<>();
    private final List<V> voices = new ArrayList<>();
    private final float[] dly = new float[65536];
    private int wi, dsamp;
    private long step;
    private double acc, gain;

    public void setLibrary(String json) {
        try {
            JSONArray a = new JSONArray(json);
            lib = new Track[a.length()];
            for (int i = 0; i < lib.length; i++) {
                JSONObject o = a.getJSONObject(i);
                Track t = new Track();
                t.bpm = o.getInt("bpm"); t.root = o.getInt("root"); t.kind = o.getInt("kind_id");
                t.scale = ints(o.getJSONArray("scale")); t.prog = ints(o.getJSONArray("prog")); t.arp = ints(o.getJSONArray("arp"));
                lib[i] = t;
            }
            cur = lib[0]; reset = true;
        } catch (Exception e) { throw new RuntimeException(e); }
    }
    private static int[] ints(JSONArray a) throws Exception {
        int[] r = new int[a.length()];
        for (int i = 0; i < r.length; i++) r[i] = a.getInt(i);
        return r;
    }

    public void start() { new Thread(this, "halo-audio").start(); }
    public void release() { running = false; }
    public void play() { playing = true; }
    public void pause() { playing = false; }
    public void load(int i) { cur = lib[i]; pos = 0; reset = true; }
    public void seek(double t) { pos = t; seekT = t; }
    public void setScrub(boolean on) { scrubbing = on; }
    public void setVolume(float v) { vol = v; }
    public double getPosition() { return pos; }

    public void scratch(double sp) {
        if (!scrubbing) return;
        V v = new V();
        v.type = NOISE; v.n = (int) (.06 * SR); v.v = Math.min(.25, .03 + sp / 3000);
        v.dm = Math.pow(1e-4, 1.0 / v.n); v.a = 1 - Math.exp(-2 * Math.PI * (600 + Math.min(sp * 8, 3500)) / SR); v.raw = true;
        pend.add(v);
    }

    public String spectrumCsv() {
        float[] s = spec; StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length; i++) { if (i > 0) b.append(','); b.append(String.format(Locale.US, "%.2f", s[i])); }
        return b.toString();
    }

    @Override public void run() {
        int bytes = Math.max(AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), 8192);
        AudioTrack at = new AudioTrack.Builder()
            .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(bytes).build();
        at.play();
        short[] buf = new short[512];
        while (running) { render(buf); at.write(buf, 0, buf.length); }
        at.stop(); at.release();
    }

    private void render(short[] buf) {
        Track t = cur;
        if (reset) { voices.clear(); step = 0; acc = 0; pos = 0; dsamp = (int) (60.0 / t.bpm * .75 * SR); reset = false; }
        double st = seekT;
        if (st >= 0) { seekT = -1; voices.clear(); step = (long) (st / (60.0 / t.bpm / 4)); acc = 0; pos = st; }
        V p;
        while ((p = pend.poll()) != null) voices.add(p);
        boolean run = playing && !scrubbing;
        double stepN = SR * 60.0 / t.bpm / 4, target = (scrubbing ? .12 : playing ? 1 : 0) * vol * .7;
        for (int i = 0; i < buf.length; i++) {
            if (run) { if (acc <= 0) { play16(t, step++); acc += stepN; } acc--; }
            double dry = 0, snd = 0, raw = 0;
            for (int k = voices.size() - 1; k >= 0; k--) {
                V v = voices.get(k); double x = v.next();
                if (v.raw) raw += x; else { dry += x; if (v.send) snd += x; }
                if (v.done()) voices.remove(k);
            }
            gain += (target - gain) * .0015;
            double r = dly[(wi - dsamp) & 65535];
            dly[wi] = (float) (snd + r * .38); wi = (wi + 1) & 65535;
            buf[i] = (short) (Math.tanh(((dry + r * .45) * gain + raw) * 1.1) * 30000);
        }
        if (run) pos += buf.length / (double) SR;
        analyze(buf);
    }

    private void analyze(short[] b) {
        float[] o = new float[64];
        if (playing && !scrubbing) {
            for (int k = 0; k < 64; k++) {
                double w = 2 * Math.PI * 60 * Math.pow(133, k / 63.0) / SR, c = 2 * Math.cos(w), s1 = 0, s2 = 0;
                for (int i = 0; i < b.length; i++) { double s = b[i] / 32768.0 + c * s1 - s2; s2 = s1; s1 = s; }
                double pw = s1 * s1 + s2 * s2 - c * s1 * s2;
                o[k] = (float) Math.min(1, Math.sqrt(Math.max(0, pw)) / (b.length / 2.0) * 5 * (1 + k / 40.0));
            }
        }
        spec = o;
    }

    private static double nm(Track c, int g, int o) {
        int L = c.scale.length;
        return c.root + c.scale[Math.floorMod(g, L)] + 12 * (Math.floorDiv(g, L) + o);
    }

    private void play16(Track c, long i) {
        int s = (int) (i & 15), d = c.prog[(int) ((i >> 4) & 3)], k = c.kind;
        double sd = 60.0 / c.bpm / 4;
        switch (k) {
            case 0:
                if (s == 0 || s == 8 || s == 10) kick(.85);
                if (s == 4 || s == 12) noise(.16, .3, 1400);
                if (s % 2 == 0) { noise(.04, .09, 8000); tone(nm(c, d, -1), sd * 1.8, SAW, .2, 600, false, .005); }
                break;
            case 1:
                if (s % 4 == 0) kick(.9);
                if (s == 4 || s == 12) noise(.12, .3, 1800);
                if (s % 4 == 2) { noise(.06, .16, 7000); tone(nm(c, d, -1), sd * 1.8, SAW, .2, 500, false, .005); }
                break;
            case 2:
                if (s == 0 || s == 9) kick(.6);
                if (s == 4 || s == 12) noise(.14, .16, 1200);
                if (s % 2 == 0) noise(.03, .05, 6500);
                if (s == 0 || s == 6 || s == 10) tone(nm(c, d, -1), sd * 3, SINE, .38, 400, false, .005);
                break;
            default:
                if (s == 0) tone(nm(c, d, -1), sd * 16, SINE, .3, 400, false, sd * 2);
        }
        if (c.arp[s] >= 0) tone(nm(c, c.arp[s] + d, 0), sd * AD[k], AT[k], AV[k], AF[k], true, .005);
        if (s == 0) for (int o = 0; o <= 4; o += 2) tone(nm(c, d + o, 0), sd * 16, PT[k], PV[k], PF[k], true, sd * 4);
    }

    private void tone(double midi, double dur, int type, double vol, double fc, boolean send, double att) {
        V v = new V();
        v.type = type; v.f = 440 * Math.pow(2, (midi - 69) / 12); v.n = (int) (dur * SR); v.attN = (int) (att * SR) + 1;
        v.v = vol; v.a = 1 - Math.exp(-2 * Math.PI * fc / SR); v.send = send;
        v.dm = Math.pow(1e-4, 1.0 / Math.max(1, v.n - v.attN));
        voices.add(v);
    }
    private void noise(double dur, double vol, double hp) {
        V v = new V();
        v.type = NOISE; v.n = (int) (dur * SR); v.v = vol; v.a = 1 - Math.exp(-2 * Math.PI * hp / SR);
        v.dm = Math.pow(1e-4, 1.0 / v.n);
        voices.add(v);
    }
    private void kick(double vol) {
        V v = new V();
        v.type = KICK; v.n = (int) (.35 * SR); v.v = vol; v.dm = Math.pow(1e-3, 1.0 / v.n);
        voices.add(v);
    }
}
