package com.gtv.play.r;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceView;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.core.content.res.ResourcesCompat;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.hls.DefaultHlsExtractorFactory;
import androidx.media3.exoplayer.hls.HlsMediaSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;
import androidx.tvprovider.media.tv.TvContractCompat;
import androidx.tvprovider.media.tv.WatchNextProgram;

import com.bumptech.glide.Glide;
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.PlayerConstants;
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.YouTubePlayer;
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.listeners.AbstractYouTubePlayerListener;
import com.pierfrancescosoffritti.androidyoutubeplayer.core.player.views.YouTubePlayerView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Locale;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * GTV Play R - MainActivity (reescrita)
 *
 * Reglas de oro:
 *  1) Hay UN solo motor activo a la vez: NINGUNO / EXO / MPV / YT / WEB.
 *  2) Todo cambio de canal pasa por reproducirCanal() -> apagarTodo() -> iniciarXxx().
 *     apagarTodo() frena TODO lo demás antes de arrancar el nuevo (cero audio/imagen pisados).
 *  3) 'sesion' es un token que se incrementa en cada apagarTodo(); cualquier callback tardío
 *     (hilos, postDelayed, eventos de MPV) comprueba que sigue siendo su sesión antes de actuar.
 *  4) Motores directos: EXO (por defecto) y MPV (enlaces complicados o elegido en el menú).
 *     Si uno falla, prueba el otro una vez. YouTube nativo y WebView (Kick, Twitch...) van aparte.
 */
public class MainActivity extends AppCompatActivity {

    private static final String TAG = "GTV_R_DEBUG";

    private static final String WORKER_URL = "https://gtv-portero.abrel03.workers.dev/";
    private static final String CONFIG_URL = "https://gtv-portero.abrel03.workers.dev/api/config";
    private static final String ESTADO_URL = "https://gtv-portero.abrel03.workers.dev/api/estado-canales";
    private static final String VALIDAR_URL = "https://gtv-portero.abrel03.workers.dev/api/reproductor/validar";
    private static final String SELLO = "gtv_app_2026_secreto_xyz789";
    private static final String UA = "Mozilla/5.0 (Linux; Android 13; SM-S908B) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    private static final String PREFS = "gtv_r_prefs";
    private static final String PREF_MOTOR = "motor"; // "e_plus" (Exo + MPV en complicados) | "eme_plus" (todo MPV)

    private enum Motor { NINGUNO, EXO, MPV, YT, WEB }
    private enum Tipo { YT, WEB, DIRECTO }

    // ---- vistas ----
    private WebView myWebView;
    private ExoPlayer exoPlayer;
    private PlayerView playerView;
    private TextureView videoTexture;      // textura de Exo
    private TextureView mpvTextureView;    // textura de MPV (una sola, vive en rotWrapper)
    private FrameLayout playerContainer, rotWrapper;
    private LinearLayout infoCanal;
    private ImageView logoCanal;
    private TextView nombreCanal, numeroCanal, exoLoader, exoLoaderError;
    private Button btnPrev, btnNext, btnClose, btnRotate, btnMic;
    private TextView vozEstado;
    private View sinEmision;
    private ImageView seImg, marcaAgua;
    private PlayerView seVid;          // video opcional de la pantalla "sin emisión"
    private ExoPlayer seExo;           // su reproductor propio (no toca el del canal)
    private TextView seTxt;
    private View btnShield, overlayControls;
    private YouTubePlayerView youtubePlayerView;
    private YouTubePlayer ytPlayer = null;
    private String ytVideoPendiente = null;

    private MpvEngine mpv;

    // ---- estado de reproducción ----
    private volatile Motor motorActivo = Motor.NINGUNO;
    private volatile int sesion = 0;
    private Canal canalActual;
    private boolean fallbackProbado = false;
    private boolean modoPelis = false, pelisConCaps = false;
    private String pelisEtiqueta = "";
    private int reintentos = 0;       // Exo
    private int mpvReintentos = 0;    // MPV
    private boolean mpvCargado = false;

    private final ArrayList<Canal> canales = new ArrayList<>();
    private int indiceActual = -1;
    private int zapPend = -1;

    private boolean rotado = false;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Handler loaderHandler = new Handler(Looper.getMainLooper());
    private Runnable ocultarControlesRunnable, loaderAnim, timeoutCanalCaido;
    private int loaderPunto = 0;

    private String deviceIdCache = null;

    // ---- publicidad nativa ----
    private FrameLayout pubTickerBox;
    private TextView pubTickerTxt;
    private boolean pubTickerRunning = false;
    private int pubTickerGen = 0;
    private int pubTickerDurMs = 20000;
    private long pubTickerT0 = 0;
    private float pubTickerFrom = 0f, pubTickerTo = 0f;
    private FrameLayout pubModal;
    private ImageView pubModalImg;
    private VideoView pubModalVid;
    private final Handler pubHandler = new Handler(Looper.getMainLooper());
    private Runnable pubModalClose;

    private volatile boolean webViewListo = false;
    private volatile boolean indexListo = false;
    private volatile String listaLegada = null;
    private volatile int listaToken = 0;

    // ---- watch next ----
    private static final String WATCH_NEXT_CHANNEL_NAME = "GTV Play R Recientes";
    private long watchNextChannelId = -1;
    private final ArrayList<String> historialCanales = new ArrayList<>();
    private static final int MAX_HISTORIAL = 10;

    // ---- updates / listas ----
    private static final String UPDATE_PREFS = "gtv_r_update";
    private static final String UPDATE_TRIES_PREFIX = "gtv_r_update_tries_";
    private static final String VERSION_URL = "https://gtv-portero.abrel03.workers.dev/api/version-r";
    private static final int MAX_SKIPS = 3;
    private static final String LISTAS_PREFS = "gtv_r_listas";
    private static final String LISTAS_KEY = "listas_guardadas";
    private static final String ULTIMA_LISTA_KEY = "ultima_lista";

    private final ExecutorService ytExec = Executors.newSingleThreadExecutor();

    // =====================================================================
    //  MODELO
    // =====================================================================
    static class Canal {
        final String url, nombre, logo, referer;
        final float gain;
        boolean oculto, esPeliculas;
        String urlPeliculasM3U;
        String motor; // null | "mpv" | "exo"  (atributo tvg-player en la M3U)

        Canal(String url, String nombre, String logo, String referer, float gain, boolean oculto) {
            this.url = url;
            this.nombre = nombre;
            this.logo = logo;
            this.referer = (referer != null) ? referer : "";
            this.gain = (gain > 0f && gain <= 2f) ? gain : 1.0f;
            this.oculto = oculto;
        }
        Canal(String url, String nombre, String logo, String referer, float gain) {
            this(url, nombre, logo, referer, gain, false);
        }
    }

    // =====================================================================
    //  MPV (envoltorio reflexivo: compila sin importar si la lib expone
    //  MPVLib como object de Kotlin, con @JvmStatic o con INSTANCE)
    // =====================================================================
    private final class MpvEngine {
        private static final int EV_START_FILE = 6, EV_END_FILE = 7, EV_FILE_LOADED = 8;

        private Class<?> cls;
        private Object inst;
        private boolean listo = false;
        private boolean apiInstancia = false;

        /** Crea la instancia de is.xyz.mpv.MPV. Devuelve true si el constructor ya dejó el player iniciado. */
        private boolean crearInstancia() throws Exception {
            Context ctx = getApplicationContext();
            java.io.File conf = new java.io.File(getFilesDir(), "mpv"); conf.mkdirs();
            java.io.File cache = new java.io.File(getCacheDir(), "mpv"); cache.mkdirs();
            for (java.lang.reflect.Constructor<?> k : cls.getConstructors()) {
                Class<?>[] p = k.getParameterTypes();
                if (p.length == 3 && p[0] == Context.class && p[1] == String.class && p[2] == String.class) {
                    inst = k.newInstance(ctx, conf.getPath(), cache.getPath());
                    return true;
                }
            }
            for (java.lang.reflect.Constructor<?> k : cls.getConstructors()) {
                Class<?>[] p = k.getParameterTypes();
                if (p.length == 1 && p[0] == Context.class) { inst = k.newInstance(ctx); return true; }
            }
            for (java.lang.reflect.Constructor<?> k : cls.getConstructors()) {
                if (k.getParameterTypes().length == 0) {
                    inst = k.newInstance();
                    try { call("create", ctx); } catch (NoSuchMethodException ignored) {}
                    return false;
                }
            }
            throw new NoSuchMethodException("MPV: ningún constructor conocido -> " + resumenApiMpv());
        }

        /** Constructores y métodos públicos de la clase de MPV (para diagnosticar si la API es otra). */
        private String resumenApiMpv() {
            StringBuilder sb = new StringBuilder("API ").append(cls.getName()).append(" ctors: ");
            try {
                for (java.lang.reflect.Constructor<?> k : cls.getConstructors()) sb.append(java.util.Arrays.toString(k.getParameterTypes())).append(' ');
                sb.append("| metodos: ");
                java.util.TreeSet<String> ms = new java.util.TreeSet<>();
                for (Method m : cls.getMethods()) if (m.getDeclaringClass() != Object.class) ms.add(m.getName());
                int n = 0;
                for (String s : ms) { if (n++ >= 45) break; sb.append(s).append(' '); }
            } catch (Throwable t) { sb.append("(error ").append(causa(t)).append(")"); }
            return sb.toString();
        }
        private Surface surface;
        private boolean surfaceOk = false, attached = false;
        private Canal pendiente = null;
        private volatile boolean armado = false; // true entre START_FILE del canal actual y su END_FILE

        boolean iniciar() {
            if (listo) return true;
            try {
                cls = null; inst = null; apiInstancia = false;
                boolean yaIniciado = false;
                try {
                    // API clásica (estática): is.xyz.mpv.MPVLib
                    cls = Class.forName("is.xyz.mpv.MPVLib");
                    try { inst = cls.getField("INSTANCE").get(null); } catch (NoSuchFieldException e) { inst = null; }
                    traza("API clásica MPVLib");
                } catch (ClassNotFoundException e) {
                    // API nueva (la de mpv-android-lib 0.1.12): clase is.xyz.mpv.MPV, se crea e inicia en el constructor
                    cls = Class.forName("is.xyz.mpv.MPV");
                    apiInstancia = true;
                    yaIniciado = crearInstancia();
                    traza("API de instancia MPV (iniciado en el constructor=" + yaIniciado + ")");
                }
                if (!apiInstancia) call("create", getApplicationContext());
                opt("msg-level", "all=info");
                opt("vo", "gpu");
                opt("gpu-context", "android");
                opt("opengl-es", "yes");
                // "mediacodec" directo (sin -copy): el modo -copy mostraba el video verde/corrido en varios equipos.
                // Si el hardware no lo puede usar, MPV decodifica por software solo (nunca cae al modo -copy).
                opt("hwdec", "mediacodec");
                opt("hwdec-codecs", "h264,hevc,mpeg4,mpeg2video,vp8,vp9,av1");
                opt("ao", "audiotrack,opensles");
                opt("tls-verify", "no");
                opt("idle", "yes");
                opt("keep-open", "no");
                opt("cache", "yes");
                opt("demuxer-max-bytes", "16MiB");
                opt("demuxer-max-back-bytes", "4MiB");
                opt("network-timeout", "10");
                opt("volume-max", "200");
                opt("framedrop", "vo");
                opt("video-sync", "audio");
                opt("stream-lavf-o", "reconnect=1,reconnect_streamed=1,reconnect_delay_max=5");
                if (apiInstancia) {
                    // el constructor deja "idle=once" y "pause": estas dos sí se pueden cambiar con el player ya iniciado
                    try { prop("idle", "yes"); } catch (Throwable ignored) {}
                    try { prop("keep-open", "no"); } catch (Throwable ignored) {}
                }
                if (!yaIniciado) call("init");
                registrarObservador();
                registrarLog();
                listo = true;
                traza("MPV init OK (surfaceOk=" + surfaceOk + ")");
                if (surfaceOk) attach();
                return true;
            } catch (Throwable t) {
                Log.e(TAG, "MPV no pudo iniciar: " + t);
                traza("MPV NO pudo iniciar: " + causa(t));
                if (cls != null) traza(resumenApiMpv());
                traza(libsMpvEnApk());
                new Thread(() -> traza("clases de MPV dentro de la APK: " + clasesMpvEnDex()), "gtv-dex-scan").start();
                listo = false;
                return false;
            }
        }

        private void registrarObservador() throws Exception {
            Class<?> oc = Class.forName(cls.getName() + "$EventObserver");
            Object obs = Proxy.newProxyInstance(oc.getClassLoader(), new Class<?>[]{oc}, (proxy, m, a) -> {
                if (m.getDeclaringClass() == Object.class) {
                    switch (m.getName()) {
                        case "equals": return proxy == a[0];
                        case "hashCode": return System.identityHashCode(proxy);
                        default: return "MpvObserver";
                    }
                }
                if ("event".equals(m.getName()) && a != null && a.length > 0 && a[0] instanceof Integer) {
                    onEvento((Integer) a[0]);
                }
                return null;
            });
            call("addObserver", obs);
        }

        /** Escucha los mensajes internos de MPV (errores y todo lo que diga de audio/decodificador). */
        private void registrarLog() {
            try {
                Class<?> lc = Class.forName(cls.getName() + "$LogObserver");
                Object obs = Proxy.newProxyInstance(lc.getClassLoader(), new Class<?>[]{lc}, (proxy, m, a) -> {
                    if (m.getDeclaringClass() == Object.class) {
                        switch (m.getName()) {
                            case "equals": return proxy == a[0];
                            case "hashCode": return System.identityHashCode(proxy);
                            default: return "MpvLog";
                        }
                    }
                    try {
                        if ("logMessage".equals(m.getName()) && a != null && a.length >= 3) {
                            String pref = String.valueOf(a[0]);
                            int nivel = (a[1] instanceof Integer) ? (Integer) a[1] : 99;
                            String txt = String.valueOf(a[2]).trim();
                            String bajo = txt.toLowerCase(Locale.ROOT);
                            if (nivel <= 30 || bajo.contains("audio") || bajo.contains("decoder") || bajo.contains("codec") || bajo.startsWith("ao") || pref.equals("ao")) {
                                if (txt.length() > 150) txt = txt.substring(0, 150);
                                synchronized (mpvLog) {
                                    mpvLog.addLast("[" + pref + "] " + txt);
                                    while (mpvLog.size() > 16) mpvLog.removeFirst();
                                }
                            }
                        }
                    } catch (Throwable ignored) {}
                    return null;
                });
                call("addLogObserver", obs);
            } catch (Throwable t) { traza("sin log de MPV: " + causa(t)); }
        }

        private void onEvento(int id) {
            traza("evento MPV " + id + (id == EV_START_FILE ? " (inicio)" : id == EV_FILE_LOADED ? " (archivo cargado)" : id == EV_END_FILE ? " (fin)" : ""));
            if (id == EV_START_FILE) {
                armado = true;
            } else if (id == EV_FILE_LOADED) {
                if (armado) handler.post(MainActivity.this::onMpvCargado);
            } else if (id == EV_END_FILE) {
                if (armado) {
                    armado = false;
                    handler.post(MainActivity.this::onMpvFin);
                }
            }
        }

        // Superficie
        private int surfW = 0, surfH = 0;

        /** Le avisa a MPV el tamaño real de la superficie de video (si no, dibuja con el tamaño viejo y estira la imagen). */
        void tamano(int w, int h) {
            if (w <= 0 || h <= 0) return;
            surfW = w; surfH = h;
            if (!listo) return;
            try { prop("android-surface-size", w + "x" + h); traza("tamaño de superficie " + w + "x" + h); }
            catch (Throwable t) { traza("tamaño de superficie falló: " + causa(t)); }
        }

        void onSurface(SurfaceTexture st) {
            if (surface != null) { try { surface.release(); } catch (Exception ignored) {} }
            surface = new Surface(st);
            surfaceOk = true;
            traza("superficie de video lista (listo=" + listo + ")");
            if (listo) attach();
        }

        void onSurfaceDestruida() {
            if (listo && attached) detach();
            surfaceOk = false;
            if (surface != null) { try { surface.release(); } catch (Exception ignored) {} surface = null; }
        }

        private void attach() {
            try {
                call("attachSurface", surface);
                if (surfW > 0 && surfH > 0) { try { prop("android-surface-size", surfW + "x" + surfH); } catch (Throwable ignored) {} }
                opt("force-window", "yes");
                prop("vo", "gpu");
                attached = true;
                traza("attach OK (pendiente=" + (pendiente != null) + ")");
                if (pendiente != null) { Canal c = pendiente; pendiente = null; lanzar(c); }
            } catch (Throwable t) { Log.e(TAG, "MPV attach: " + t); traza("attach FALLÓ: " + causa(t)); }
        }

        private void detach() {
            try {
                prop("vo", "null");
                opt("force-window", "no");
                call("detachSurface");
            } catch (Throwable t) { Log.e(TAG, "MPV detach: " + t); }
            attached = false;
        }

        // Reproducción
        void cargar(Canal c) {
            armado = false;
            traza("cargar (listo=" + listo + ", attached=" + attached + ", surfaceOk=" + surfaceOk + ")");
            if (listo && attached) lanzar(c); else pendiente = c;
        }

        private void lanzar(Canal c) {
            try {
                armado = false;
                prop("user-agent", UA);
                String hdr = "";
                if (c.referer != null && !c.referer.isEmpty()) {
                    hdr = "Referer: " + c.referer;
                    try {
                        URL u = new URL(c.referer);
                        hdr += ",Origin: " + u.getProtocol() + "://" + u.getHost();
                    } catch (Exception ignored) {}
                }
                prop("http-header-fields", hdr);
                prop("volume", String.valueOf(Math.round(c.gain * 100f)));
                prop("pause", "no");
                call("command", (Object) new String[]{"loadfile", c.url, "replace"});
                traza("loadfile enviado");
            } catch (Throwable t) { Log.e(TAG, "MPV loadfile: " + t); traza("loadfile FALLÓ: " + causa(t)); }
        }

        void parar() {
            armado = false;
            pendiente = null;
            if (!listo) return;
            try {
                call("command", (Object) new String[]{"stop"});
                prop("pause", "yes");
            } catch (Throwable ignored) {}
        }

        void pausa(boolean p) {
            if (!listo) return;
            try { prop("pause", p ? "yes" : "no"); } catch (Throwable ignored) {}
        }

        void destruir() {
            if (!listo) return;
            try {
                if (attached) detach();
                try { call("destroy"); } catch (NoSuchMethodException e) { call("close"); }
            } catch (Throwable ignored) {}
            listo = false;
        }

        /** Volumen (1.0 = 100%). */
        void volumen(float g) {
            if (!listo) return;
            try { prop("volume", String.valueOf(Math.round(g * 100f))); } catch (Throwable ignored) {}
        }

        // Reflexión
        private void opt(String k, String v) { try { call("setOptionString", k, v); } catch (Throwable t) { traza("opcion " + k + " falló: " + causa(t)); } }
        private void prop(String k, String v) throws Exception { call("setPropertyString", k, v); }

        /** Cambia la salida de audio y la reabre. */
        void setAo(String ao) throws Exception {
            prop("ao", ao);
            call("command", (Object) new String[]{"ao-reload"});
        }

        /** Lee una propiedad de MPV como texto (null si no existe o todavía no tiene valor). */
        String leer(String k) {
            if (!listo) return null;
            try {
                Object r = call("getPropertyString", k);
                return (r instanceof String && !((String) r).isEmpty()) ? (String) r : null;
            } catch (Throwable t) { return null; }
        }

        private Object call(String name, Object... args) throws Exception {
            for (Method m : cls.getMethods()) {
                if (!m.getName().equals(name)) continue;
                Class<?>[] p = m.getParameterTypes();
                if (p.length != args.length || !compatible(p, args)) continue;
                return m.invoke(Modifier.isStatic(m.getModifiers()) ? null : inst, args);
            }
            throw new NoSuchMethodException("MPVLib." + name);
        }

        private boolean compatible(Class<?>[] p, Object[] a) {
            for (int i = 0; i < p.length; i++) {
                if (a[i] == null) { if (p[i].isPrimitive()) return false; continue; }
                if (!wrap(p[i]).isInstance(a[i])) return false;
            }
            return true;
        }

        private Class<?> wrap(Class<?> c) {
            if (!c.isPrimitive()) return c;
            if (c == int.class) return Integer.class;
            if (c == long.class) return Long.class;
            if (c == boolean.class) return Boolean.class;
            if (c == double.class) return Double.class;
            if (c == float.class) return Float.class;
            return c;
        }
    }

    // Callbacks de MPV (siempre en el hilo principal)
    private void onMpvCargado() {
        if (motorActivo != Motor.MPV) return;
        mpvCargado = true;
        if (enPubli) publiEmpezo = true;
        handler.removeCallbacks(mpvTimeoutRunnable);
        detenerLoaderAnim();
        ocultarLoaders();
        avisarAlWebView("window.gtv&&window.gtv.onNativoListo&&window.gtv.onNativoListo();");
        diagnosticarAudioMpv();
    }

    /** true = muestra siempre un cartel con lo que ve cada motor del audio (para diagnosticar). Ponerlo en false cuando ya no haga falta. */
    private static final boolean DIAG_AUDIO_SIEMPRE = false;

    // ---- Traza de MPV: qué pasó paso a paso (para saber por qué no arranca o no suena) ----
    private final StringBuilder mpvTraza = new StringBuilder();
    private final java.util.ArrayDeque<String> mpvLog = new java.util.ArrayDeque<>();
    private long mpvTrazaT0 = 0;
    private android.app.AlertDialog diagDialog;

    private void traza(String s) {
        synchronized (mpvTraza) {
            long dt = mpvTrazaT0 == 0 ? 0 : (android.os.SystemClock.elapsedRealtime() - mpvTrazaT0) / 100;
            if (mpvTraza.length() < 2500) mpvTraza.append(dt / 10).append('.').append(dt % 10).append("s ").append(s).append('\n');
        }
        Log.i(TAG, "MPV-TRAZA " + s);
    }

    private String trazaTexto() {
        StringBuilder sb = new StringBuilder();
        synchronized (mpvTraza) { sb.append(mpvTraza); }
        synchronized (mpvLog) {
            if (!mpvLog.isEmpty()) {
                sb.append("--- log de MPV ---\n");
                for (String l : mpvLog) sb.append(l).append('\n');
            }
        }
        return sb.toString();
    }

    /** Dice si la APK instalada trae las librerías nativas de MPV (para distinguir "falta la librería" de "R8 le borró la clase"). */
    private String libsMpvEnApk() {
        StringBuilder sb = new StringBuilder("libs nativas de MPV en la APK: ");
        int n = 0;
        try {
            java.util.List<String> apks = new java.util.ArrayList<>();
            apks.add(getApplicationInfo().sourceDir);
            if (getApplicationInfo().splitSourceDirs != null) java.util.Collections.addAll(apks, getApplicationInfo().splitSourceDirs);
            for (String apk : apks) {
                try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) {
                    java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
                    while (en.hasMoreElements()) {
                        String nom = en.nextElement().getName();
                        if (nom.startsWith("lib/") && nom.contains("mpv")) { if (n++ < 6) sb.append(nom).append(' '); }
                    }
                }
            }
        } catch (Throwable t) { sb.append("(no se pudo leer: ").append(causa(t)).append(")"); }
        if (n == 0) sb.append("NINGUNA");
        return sb.toString();
    }

    /** Busca en los classes*.dex de la APK los nombres de clase que tengan "mpv" (sin cargar nada en memoria de más). */
    private String clasesMpvEnDex() {
        java.util.TreeSet<String> hallados = new java.util.TreeSet<>();
        try {
            java.util.List<String> apks = new java.util.ArrayList<>();
            apks.add(getApplicationInfo().sourceDir);
            if (getApplicationInfo().splitSourceDirs != null) java.util.Collections.addAll(apks, getApplicationInfo().splitSourceDirs);
            final byte[] clave = "is/xyz/mpv/".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
            final byte[] clave2 = "MPVLib".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1);
            for (String apk : apks) {
                try (java.util.zip.ZipFile z = new java.util.zip.ZipFile(apk)) {
                    java.util.Enumeration<? extends java.util.zip.ZipEntry> en = z.entries();
                    while (en.hasMoreElements()) {
                        java.util.zip.ZipEntry e = en.nextElement();
                        if (!e.getName().endsWith(".dex")) continue;
                        java.io.InputStream in = z.getInputStream(e);
                        java.io.ByteArrayOutputStream bo = new java.io.ByteArrayOutputStream(1 << 20);
                        byte[] buf = new byte[65536]; int r;
                        while ((r = in.read(buf)) > 0) bo.write(buf, 0, r);
                        in.close();
                        byte[] d = bo.toByteArray();
                        for (byte[] k : new byte[][]{clave, clave2}) {
                            for (int i = 0; i + k.length < d.length && hallados.size() < 40; i++) {
                                if (d[i] != k[0]) continue;
                                int j = 0;
                                while (j < k.length && d[i + j] == k[j]) j++;
                                if (j < k.length) continue;
                                int ini = i; while (ini > 0 && d[ini - 1] > 32 && d[ini - 1] != ';' && i - ini < 80) ini--;
                                int fin = i + k.length; while (fin < d.length && d[fin] > 32 && d[fin] != ';' && fin - i < 120) fin++;
                                String s = new String(d, ini, fin - ini, java.nio.charset.StandardCharsets.ISO_8859_1);
                                if (s.matches("[A-Za-z0-9_$/;]+")) hallados.add(s);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) { return "(no se pudo leer: " + causa(t) + ")"; }
        return hallados.isEmpty() ? "NINGUNA" : hallados.toString();
    }

    private static String causa(Throwable t) {
        Throwable x = t;
        for (int i = 0; i < 6 && x.getCause() != null && x.getCause() != x; i++) x = x.getCause();
        return x.getClass().getSimpleName() + ": " + x.getMessage();
    }

    /** Cuadro de diagnóstico que se queda en pantalla hasta apretar OK (para sacarle captura). */
    private void mostrarDiag(String titulo, String texto) {
        if (!DIAG_AUDIO_SIEMPRE) return;
        runOnUiThread(() -> {
            try {
                if (isFinishing()) return;
                if (diagDialog != null && diagDialog.isShowing()) diagDialog.dismiss();
                diagDialog = new android.app.AlertDialog.Builder(MainActivity.this)
                    .setTitle(titulo).setMessage(texto).setPositiveButton("OK", null).create();
                diagDialog.show();
            } catch (Throwable ignored) {}
        });
    }
    private int diagExoSesion = -1;

    /** Exo: a los 3,5 s de estar reproduciendo, muestra qué audio detectó y si lo está decodificando. */
    private void diagnosticarAudioExo() {
        if (!DIAG_AUDIO_SIEMPRE || diagExoSesion == sesion || enPubli) return;
        diagExoSesion = sesion;
        final int ses = sesion;
        handler.postDelayed(() -> {
            if (ses != sesion || motorActivo != Motor.EXO || exoPlayer == null) return;
            StringBuilder pistas = new StringBuilder();
            int grupos = 0, soportados = 0;
            try {
                for (Tracks.Group g : exoPlayer.getCurrentTracks().getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
                    grupos++;
                    if (g.isSupported(true)) soportados++;
                    Format f = g.getTrackFormat(0);
                    if (pistas.length() > 0) pistas.append(", ");
                    pistas.append(f.sampleMimeType).append(g.isSupported(true) ? "(ok)" : "(SIN decodificador)");
                }
            } catch (Throwable ignored) {}
            Format activo = null;
            try { activo = exoPlayer.getAudioFormat(); } catch (Throwable ignored) {}
            String msg = "Motor: EXO\nPistas de audio: " + (grupos == 0 ? "NINGUNA" : pistas)
                + "\nSonando: " + (activo == null ? "NO" : activo.sampleMimeType)
                + "\nVolumen: " + exoPlayer.getVolume()
                + "\nURL: " + (canalActual == null ? "-" : canalActual.url)
                + "\n\nTraza de MPV (si se intentó antes):\n" + trazaTexto();
            Log.i(TAG, "DIAG-AUDIO " + msg);
            mostrarDiag("Diagnóstico de audio", msg);
        }, 3500);
    }

    /** Último resultado del chequeo de audio de MPV (para soporte / depuración). */
    private volatile String ultimoDiagAudio = "";

    /**
     * Unos segundos después de cargar, mira qué hizo MPV con el audio: pistas que trae el canal,
     * si hay decodificador andando, salida de audio y canales. Si hay audio pero no se pudo
     * decodificar, lo avisa con un cartel corto y lo deja en el log (tag GTV, "DIAG-AUDIO").
     */
    private void diagnosticarAudioMpv() {
        final int ses = sesion;
        handler.postDelayed(() -> {
            if (ses != sesion || motorActivo != Motor.MPV || mpv == null || enPubli) return;
            String cantidad = mpv.leer("track-list/count");
            int n = 0;
            try { n = cantidad == null ? 0 : Integer.parseInt(cantidad.trim()); } catch (Exception ignored) {}
            StringBuilder pistas = new StringBuilder();
            for (int i = 0; i < n && i < 24; i++) {
                if ("audio".equals(mpv.leer("track-list/" + i + "/type"))) {
                    String cod = mpv.leer("track-list/" + i + "/codec");
                    if (pistas.length() > 0) pistas.append(", ");
                    pistas.append(cod == null ? "?" : cod);
                }
            }
            String dec = mpv.leer("audio-codec-name");
            String ao = mpv.leer("current-ao");
            String ch = mpv.leer("audio-params/channel-count");
            String vol = mpv.leer("volume");
            String mute = mpv.leer("mute");
            ultimoDiagAudio = "pistas=[" + pistas + "] decodificando=" + dec + " ao=" + ao + " canales=" + ch + " volumen=" + vol + " mute=" + mute;
            Log.i(TAG, "DIAG-AUDIO " + ultimoDiagAudio);
            if (pistas.length() > 0 && dec != null && ao == null) {
                // decodifica pero no logró abrir la salida: reintenta con la otra API de audio de Android
                try { mpv.setAo("opensles"); } catch (Throwable ignored) {}
                ultimoDiagAudio += " (reintento ao=opensles)";
            }
            if (DIAG_AUDIO_SIEMPRE) {
                mostrarDiag("Diagnóstico de audio", "Motor: MPV\nPistas de audio: " + (pistas.length() == 0 ? "NINGUNA" : pistas)
                    + "\nDecodifica: " + (dec == null ? "NO" : dec)
                    + "\nSalida de audio: " + (ao == null ? "NO" : ao)
                    + "\nCanales: " + (ch == null ? "-" : ch)
                    + "\nVolumen: " + vol + "  mute: " + mute
                    + "\n\n" + trazaTexto());
            }
        }, 4000);
    }

    /**
     * Respaldo por si los eventos de MPV no llegan: cada 0,6 s mira si ya hay posición de reproducción o
     * imagen decodificada, y en ese caso da el canal por cargado (hasta 25 s).
     */
    private void iniciarSondeoMpv() {
        final int ses = sesion;
        final long limite = android.os.SystemClock.elapsedRealtime() + 25000;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                if (ses != sesion || motorActivo != Motor.MPV || mpvCargado || mpv == null) return;
                String tp = mpv.leer("time-pos");
                String w = mpv.leer("video-params/w");
                String ac = mpv.leer("audio-codec-name");
                if (tp != null || w != null || ac != null) {
                    traza("detectado por sondeo (time-pos=" + tp + ", ancho=" + w + ", audio=" + ac + ")");
                    onMpvCargado();
                    return;
                }
                if (android.os.SystemClock.elapsedRealtime() < limite) handler.postDelayed(this, 600);
            }
        }, 1500);
    }

    private void onMpvFin() {
        if (motorActivo != Motor.MPV || canalActual == null) return;
        if (enPubli && mpvCargado) { terminarPubli(); return; }   // el video publicitario terminó
        if (modoPelis && mpvCargado) {   // terminó la película/capítulo: pasa al siguiente si es serie
            if (pelisConCaps) avisarAlWebView("window.zapPeliculas&&window.zapPeliculas(1,true);");
            return;
        }
        if (mpvReintentos < 2) {
            mpvReintentos++;
            mpvCargado = false;
            mostrarLoaderSintonizando();
            final int ses = sesion;
            handler.postDelayed(() -> {
                if (ses != sesion || motorActivo != Motor.MPV || canalActual == null) return;
                mpv.cargar(canalActual);
                programarTimeoutMpv();
            }, 1500L * mpvReintentos);
        } else {
            fallaMotor(Motor.MPV);
        }
    }

    private final Runnable mpvTimeoutRunnable = new Runnable() {
        @Override public void run() {
            if (motorActivo == Motor.MPV && !mpvCargado) fallaMotor(Motor.MPV);
        }
    };

    private void programarTimeoutMpv() {
        handler.removeCallbacks(mpvTimeoutRunnable);
        handler.postDelayed(mpvTimeoutRunnable, 20000);
    }

    // =====================================================================
    //  ELECCIÓN DE MOTOR
    // =====================================================================
    private Tipo tipoDe(String url) {
        if (url == null) return Tipo.DIRECTO;
        String u = url.toLowerCase();
        if (u.contains("youtube.com") || u.contains("youtu.be")) return Tipo.YT;
        if (u.contains("kick.com") || u.contains("twitch.tv") || u.contains("ok.ru")
            || u.contains("odnoklassniki.ru") || u.contains("dailymotion.com") || u.contains("tokyvideo.com")) return Tipo.WEB;
        return Tipo.DIRECTO;
    }

    private boolean esEnlaceComplicado(String url) {
        if (url == null) return false;
        String u = url.toLowerCase();
        if (!u.startsWith("http://")) return false;
        if (u.contains(":8000/play/") || u.contains(":8080/play/")
            || u.contains(":25461/play/") || u.contains(":9000/play/")) return true;
        if (u.contains("45.170.130.224")) return true;
        if (u.contains(".m3u8")) {
            try {
                int port = new URL(url).getPort();
                if (port > 0 && port != 80 && port != 443) return true;
            } catch (Exception ignored) {}
        }
        return false;
    }

    /** Devuelve "e_plus" o "eme_plus". Acepta valores viejos ("mpv"/"exo"/"auto") ya guardados. */
    private String motorPreferido() {
        String m = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_MOTOR, "e_plus");
        return ("eme_plus".equals(m) || "mpv".equals(m)) ? "eme_plus" : "e_plus";
    }

    private Motor elegirMotor(Canal c) {
        if ("mpv".equals(c.motor)) return Motor.MPV;   // tvg-player="mpv" en la M3U
        if (mpvPorAudio(c.url)) return Motor.MPV;      // Exo no puede decodificar el audio de este canal (ej. MP2)
        if ("exo".equals(c.motor)) return Motor.EXO;   // tvg-player="exo"
        if ("eme_plus".equals(motorPreferido())) return Motor.MPV;
        return esEnlaceComplicado(c.url) ? Motor.MPV : Motor.EXO;
    }

    private static final String PREF_MPV_AUDIO = "mpv_por_audio";

    /** true si ya comprobamos que Exo no puede decodificar el audio de esta URL: va directo a MPV. */
    private boolean mpvPorAudio(String url) {
        if (url == null) return false;
        try {
            Set<String> s = getSharedPreferences(PREFS, MODE_PRIVATE).getStringSet(PREF_MPV_AUDIO, null);
            return s != null && s.contains(url);
        } catch (Exception e) { return false; }
    }

    private void marcarMpvPorAudio(String url) {
        if (url == null) return;
        try {
            SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
            Set<String> s = new HashSet<>(sp.getStringSet(PREF_MPV_AUDIO, new HashSet<String>()));
            if (s.size() >= 300) s.clear();   // tope: no crece sin límite
            s.add(url);
            sp.edit().putStringSet(PREF_MPV_AUDIO, s).apply();
        } catch (Exception ignored) {}
    }

    private boolean nativoActivo() {
        Motor m = motorActivo;
        return m == Motor.EXO || m == Motor.MPV || m == Motor.YT;
    }

    // =====================================================================
    //  NÚCLEO: apagar todo / arrancar uno
    // =====================================================================
    /** Frena absolutamente todos los motores y invalida callbacks pendientes. */
    private void apagarTodo() {
        sesion++;
        handler.removeCallbacks(reintentoRunnable);
        handler.removeCallbacks(mpvTimeoutRunnable);
        if (timeoutCanalCaido != null) { handler.removeCallbacks(timeoutCanalCaido); timeoutCanalCaido = null; }
        motorActivo = Motor.NINGUNO;
        try {
            if (exoPlayer != null) { exoPlayer.setPlayWhenReady(false); exoPlayer.stop(); exoPlayer.clearMediaItems(); }
        } catch (Exception ignored) {}
        if (mpv != null) mpv.parar();
        try { if (ytPlayer != null) ytPlayer.pause(); } catch (Exception ignored) {}
        ytVideoPendiente = null;
        if (playerView != null) playerView.setVisibility(View.GONE);
        if (mpvTextureView != null) mpvTextureView.setVisibility(View.INVISIBLE);
        if (youtubePlayerView != null) youtubePlayerView.setVisibility(View.GONE);
        ocultarSinEmision();
        if (!enPubli) ocultarAvisoCard();   // con video de aviso en curso el cartel se queda (aunque cambie de motor)
    }

    /** true mientras se entra o se sale de una publicidad/aviso: no se muestra el cartel "Sintonizando". */
    private boolean sinCartel = false;

    /** Punto único de entrada para reproducir cualquier canal (con cartel "Sintonizando"). */
    private void reproducirCanal(Canal c) { reproducirCanal(c, false); }

    /** @param silencioso true = sin cartel "Sintonizando" (entrada y salida de la publicidad / avisos). */
    private void reproducirCanal(Canal c, boolean silencioso) {
        if (c == null) return;
        sinCartel = silencioso;
        fallbackProbado = false;
        switch (tipoDe(c.url)) {
            case YT: iniciarYouTube(c); break;
            case WEB: iniciarWeb(c); break;
            default:
                if (elegirMotor(c) == Motor.MPV) iniciarMpv(c); else iniciarExo(c);
        }
    }

    private void mostrarCapaNativa(Canal c) {
        myWebView.setVisibility(View.GONE);
        myWebView.onPause();
        playerContainer.setVisibility(View.VISIBLE);
        playerContainer.bringToFront();
        nombreCanal.setText(c.nombre);
        numeroCanal.setText(modoPelis ? pelisEtiqueta : ((indiceActual + 1) + "/" + canales.size()));
        if (c.logo != null && !c.logo.isEmpty()) Glide.with(this).load(c.logo).into(logoCanal);
        aplicarMarca();
        publiIniciarTick();
    }

    private void finalizarUI() {
        mostrarControles();
        playerContainer.post(() -> { aplicarRotacion(); reposicionarBotones(); });
        enfocarOverlay();
    }

    private void enfocarOverlay() {
        overlayControls.setVisibility(View.VISIBLE);
        overlayControls.bringToFront();
        overlayControls.setFocusable(true);
        overlayControls.setFocusableInTouchMode(true);
        overlayControls.requestFocus();
    }

    // ---------- EXO ----------
    private void iniciarExo(Canal c) {
        apagarTodo();
        motorActivo = Motor.EXO;
        canalActual = c;
        reintentos = 0;
        mostrarCapaNativa(c);
        playerView.setVisibility(View.VISIBLE);
        mostrarLoaderSintonizando();
        exoPlayer.setMediaSource(construirMediaSource(c));
        exoPlayer.prepare();
        exoPlayer.setPlayWhenReady(true);
        try { exoPlayer.setVolume(c.gain); } catch (Exception ignored) {}
        programarTimeoutCanal();
        avisarAlWebView("window.gtv&&window.gtv.onNativoIniciado&&window.gtv.onNativoIniciado();");
        handler.postDelayed(this::actualizarWatchNext, 5000);
        finalizarUI();
    }

    private final Runnable reintentoRunnable = new Runnable() {
        @Override public void run() {
            if (motorActivo != Motor.EXO || exoPlayer == null || canalActual == null) return;
            exoPlayer.setMediaSource(construirMediaSource(canalActual));
            exoPlayer.prepare();
            exoPlayer.play();
            programarTimeoutCanal();
        }
    };

    private boolean reintentar() {
        if (reintentos >= 2 || canalActual == null || motorActivo != Motor.EXO) return false;
        reintentos++;
        mostrarLoaderSintonizando();
        handler.removeCallbacks(reintentoRunnable);
        handler.postDelayed(reintentoRunnable, 1500L * reintentos);
        return true;
    }

    private void programarTimeoutCanal() {
        if (timeoutCanalCaido != null) handler.removeCallbacks(timeoutCanalCaido);
        timeoutCanalCaido = () -> {
            if (motorActivo == Motor.EXO && exoPlayer != null && exoPlayer.getPlaybackState() != Player.STATE_READY) {
                if (!reintentar()) fallaMotor(Motor.EXO);
            }
        };
        handler.postDelayed(timeoutCanalCaido, 15000);
    }

    // ---------- MPV ----------
    private void iniciarMpv(Canal c) {
        apagarTodo();
        motorActivo = Motor.MPV;
        canalActual = c;
        mpvReintentos = 0;
        mpvCargado = false;
        synchronized (mpvTraza) { mpvTraza.setLength(0); }
        synchronized (mpvLog) { mpvLog.clear(); }
        mpvTrazaT0 = android.os.SystemClock.elapsedRealtime();
        traza("iniciarMpv url=" + c.url);
        mostrarCapaNativa(c);
        mpvTextureView.setVisibility(View.VISIBLE);
        mostrarLoaderSintonizando();
        if (!mpv.iniciar()) { fallaMotor(Motor.MPV); return; }
        mpv.cargar(c);
        programarTimeoutMpv();
        iniciarSondeoMpv();
        avisarAlWebView("window.gtv&&window.gtv.onNativoIniciado&&window.gtv.onNativoIniciado();");
        handler.postDelayed(this::actualizarWatchNext, 5000);
        finalizarUI();
    }

    /** Un motor falló: prueba el otro una sola vez; si también falla, muestra error. */
    private void fallaMotor(Motor fallo) {
        if (canalActual == null) return;
        if (enPubli && fallbackProbado) { terminarPubli(); return; }   // el video publicitario no anda: vuelve el canal
        if (!fallbackProbado) {
            fallbackProbado = true;
            Canal c = canalActual;
            Log.e(TAG, "Falló " + fallo + ", probando el otro motor: " + c.url);
            if (fallo == Motor.MPV) {
                traza("=> MPV falló (cargado=" + mpvCargado + "), se pasa a Exo");
                mostrarDiag("MPV no pudo reproducir este canal", trazaTexto());
            }
            if (fallo == Motor.EXO) iniciarMpv(c); else iniciarExo(c);
            return;
        }
        detenerLoaderAnim();
        mostrarLoaderError();
        avisarAlWebView("window.gtv&&window.gtv.onNativoError&&window.gtv.onNativoError();");
        final int ses = sesion;
        handler.postDelayed(() -> { if (ses == sesion) ocultarLoaders(); }, 5000);
    }

    // ---------- YOUTUBE NATIVO ----------
    private void iniciarYouTube(Canal c) {
        apagarTodo();
        motorActivo = Motor.YT;
        canalActual = c;
        final int ses = sesion;
        mostrarCapaNativa(c);
        youtubePlayerView.setVisibility(View.VISIBLE);
        mostrarLoaderSintonizando();

        String handle = null, channelId = null, videoId = null;
        ytEsLive = false;
        Matcher mCh = Pattern.compile("channel/(UC[\\w-]{22})").matcher(c.url);
        if (mCh.find()) channelId = mCh.group(1);
        Matcher mVid = Pattern.compile("(?:watch\\?v=|youtu\\.be/|/live/|/embed/|/shorts/)([\\w-]{11})").matcher(c.url);
        if (mVid.find()) videoId = mVid.group(1);
        Matcher mH = Pattern.compile("youtube\\.com/(@[\\w.-]+)").matcher(c.url);
        if (mH.find()) handle = mH.group(1);

        if (videoId != null) {
            cargarVideoEnYoutubeNativo(videoId, ses);
        } else if (channelId != null || handle != null) {
            ytEsLive = true;
            final String chId = channelId, h = handle;
            ytExec.execute(() -> {
                String vid = resolverVideoIdLive(chId, h);
                runOnUiThread(() -> {
                    if (ses != sesion) return;
                    if (vid != null) cargarVideoEnYoutubeNativo(vid, ses);
                    else mostrarSinEmision();   // no hay vivo: mensaje claro en vez de "señal con problemas"
                });
            });
        } else {
            detenerLoaderAnim();
            mostrarLoaderError();
        }
        youtubePlayerView.setFocusable(false);
        youtubePlayerView.setFocusableInTouchMode(false);
        finalizarUI();
        handler.postDelayed(() -> { if (ses == sesion && motorActivo == Motor.YT) { enfocarOverlay(); mostrarControles(); } }, 800);
    }

    private void cargarVideoEnYoutubeNativo(final String videoId, final int ses) {
        runOnUiThread(() -> {
            if (ses != sesion) return;
            try {
                if (ytPlayer != null) {
                    ytPlayer.loadVideo(videoId, 0f);
                    if (enPubli) publiEmpezo = true;
                    detenerLoaderAnim();
                    ocultarLoaders();
                    avisarAlWebView("window.gtv&&window.gtv.onNativoListo&&window.gtv.onNativoListo();");
                } else {
                    ytVideoPendiente = videoId;
                }
            } catch (Exception e) {
                detenerLoaderAnim();
                mostrarLoaderError();
            }
        });
    }

    /**
     * Devuelve el id del video EN VIVO del canal, o null si ahora no está transmitiendo.
     * Verifica que la página diga "isLive": así no se carga la grabación del último stream.
     * Si no se puede verificar (YouTube cambió la página, falla de red) se conserva el comportamiento
     * anterior: se usa el id de la redirección.
     */
    private String resolverVideoIdLive(String channelId, String handle) {
        HttpURLConnection conn = null;
        try {
            String url = (channelId != null)
                ? "https://www.youtube.com/channel/" + channelId + "/live"
                : "https://www.youtube.com/" + handle + "/live";
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", UA);
            if (conn.getResponseCode() == 200) {
                Matcher m = Pattern.compile("[?&]v=([\\w-]{11})").matcher(conn.getURL().toString());
                String idUrl = m.find() ? m.group(1) : null;
                String html;
                try { html = leerPaginaYT(conn.getInputStream()); } catch (Exception e) { return idUrl; }
                int idx = html.indexOf("\"videoDetails\"");
                if (idx != -1) {
                    String block = html.substring(idx, Math.min(idx + 8000, html.length()));
                    boolean vivo = Pattern.compile("\"isLive\"\\s*:\\s*true").matcher(block).find()
                        || Pattern.compile("\"isLiveNow\"\\s*:\\s*true").matcher(html).find();
                    if (!vivo) return null;                       // video que NO está en vivo (stream terminado / próximo)
                    if (idUrl != null) return idUrl;
                    Matcher vm = Pattern.compile("\"videoId\":\"([\\w-]{11})\"").matcher(block);
                    return vm.find() ? vm.group(1) : null;
                }
                return idUrl;   // sin datos para verificar: comportamiento de siempre
            }
        } catch (Exception ignored) {
        } finally {
            if (conn != null) conn.disconnect();
        }
        return null;
    }

    /** Lee la página de YouTube solo hasta pasar el bloque videoDetails (no hace falta bajar todo). */
    private String leerPaginaYT(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        char[] buf = new char[16384];
        int n, marca = -1;
        BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"));
        try {
            while ((n = br.read(buf)) > 0) {
                int desde = Math.max(0, sb.length() - 20);
                sb.append(buf, 0, n);
                if (marca < 0) marca = sb.indexOf("\"videoDetails\"", desde);
                if (marca >= 0 && sb.length() - marca > 9000) break;
                if (sb.length() > 3000000) break;
            }
        } finally { try { br.close(); } catch (Exception ignored) {} }
        return sb.toString();
    }

    // ---------- WEBVIEW (Kick, Twitch, ok.ru, ...) ----------
    private void iniciarWeb(Canal c) {
        apagarTodo();
        motorActivo = Motor.WEB;
        canalActual = c;
        playerContainer.setVisibility(View.GONE);
        ocultarControlesNativos();
        detenerLoaderAnim();
        ocultarLoaders();
        myWebView.setVisibility(View.VISIBLE);
        myWebView.onResume();
        myWebView.resumeTimers();
        irACanalWebView(indiceActual);
    }

    // ---------- CERRAR / VOLVER A LA LISTA ----------
    private void cerrarReproductor() {
        vozCancelar();
        publiLimpiar();
        tickerDetener(true);
        apagarTodo();
        modoPelis = false; pelisConCaps = false;
        canalActual = null;
        handler.removeCallbacks(zapRun);
        zapPend = -1;
        playerContainer.setVisibility(View.GONE);
        ocultarControlesNativos();
        detenerLoaderAnim();
        ocultarLoaders();
        myWebView.setVisibility(View.VISIBLE);
        myWebView.onResume();
        myWebView.resumeTimers();
        myWebView.postDelayed(() -> {
            try {
                myWebView.evaluateJavascript(
                    "javascript:window.sincronizarIndiceJS&&window.sincronizarIndiceJS(" + indiceActual + ");"
                  + "window.volverDelExo&&window.volverDelExo();", null);
            } catch (Exception ignored) {}
        }, 32);
    }

    // =====================================================================
    //  ZAPPING
    // =====================================================================
    private final Runnable zapRun = new Runnable() {
        @Override public void run() {
            if (zapPend < 0 || zapPend >= canales.size()) { zapPend = -1; return; }
            indiceActual = zapPend;
            zapPend = -1;
            reproducirCanal(canales.get(indiceActual));
        }
    };

    private void navegar(int delta) {
        if (enPubli) return;   // durante la publicidad no se cambia de canal
        vozCancelar();
        if (modoPelis) {   // películas: no se hace zapping de canales; en series pasa de capítulo
            if (pelisConCaps) avisarAlWebView("window.zapPeliculas&&window.zapPeliculas(" + delta + ",false);");
            return;
        }
        if (canales.isEmpty()) return;
        int n = canales.size();
        int i = (zapPend >= 0 ? zapPend : indiceActual);
        if (i < 0) i = 0;
        for (int k = 0; k < n; k++) {
            i = ((i + delta) % n + n) % n;
            if (!canales.get(i).oculto) break;
        }
        zapPend = i;
        Canal c = canales.get(i);
        nombreCanal.setText(c.nombre);
        numeroCanal.setText((i + 1) + "/" + n);
        handler.removeCallbacks(zapRun);
        handler.postDelayed(zapRun, 300);
    }

    // =====================================================================
    //  BUSCADOR: botón MENU (3 rayitas) + voz (ver VozBuscador.java)
    //  HTML -> nativo : AndroidPlayer.vozDisponible() / iniciarVoz() / detenerVoz()
    //  nativo -> HTML : window.gtvBuscadorToggle()  y  window.gtvVoz(estado, texto)
    // =====================================================================
    private VozBuscador voz;

    private boolean esTeclaBuscador(int k) {
        return k == KeyEvent.KEYCODE_MENU || k == 257;   // 257 = KEYCODE_TV_CONTEXT_MENU (no existe en todos los SDK, se usa el número)
    }

    /** MENU llega acá antes que a cualquier vista (el WebView no se lo come). */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        if (esTeclaBuscador(e.getKeyCode()) && !nativoActivo()) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) {
                avisarAlWebView("window.gtvBuscadorToggle&&window.gtvBuscadorToggle();");
            }
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] res) {
        super.onRequestPermissionsResult(req, perms, res);
        if (req == VozBuscador.REQ_AUDIO && vozPidiendoPermiso) {   // pedido desde el reproductor
            vozPidiendoPermiso = false;
            boolean ok = res != null && res.length > 0 && res[0] == android.content.pm.PackageManager.PERMISSION_GRANTED;
            if (ok) handler.postDelayed(() -> { if (nativoActivo() && !vozActiva) vozAlternar(); }, 500);
            else vozMensaje("Sin permiso de micrófono (se activa en Ajustes > Apps > GTV Play R > Permisos)", 5000);
            return;
        }
        if (voz != null) voz.onPermiso(req, res);
    }

    // =====================================================================
    //  VOZ EN EL REPRODUCTOR: buscar otro canal hablando
    //  Control remoto: OK (aparecen los controles) y después flecha ARRIBA.
    //  Táctil: botón del micrófono al lado del nombre del canal.
    //  El WebView está pausado mientras se mira un canal, por eso la búsqueda
    //  se hace acá en Java (BuscadorCanales, misma lógica que el index).
    // =====================================================================
    private boolean vozActiva = false;
    private boolean vozPidiendoPermiso = false;
    private Runnable vozOcultarRunnable;
    private Boolean vozSoportadaCache = null;

    private boolean vozOk() {
        if (vozSoportadaCache == null) vozSoportadaCache = (voz != null && voz.soportada());
        return vozSoportadaCache;
    }

    /** Hay micrófono en pantalla solo en canales (no en películas/series). */
    private boolean vozPosible() { return nativoActivo() && !modoPelis; }

    /** ARRIBA: con los controles a la vista activa el micrófono; si no, solo los muestra. */
    private void teclaArriba(KeyEvent e) {
        if (e != null && e.getRepeatCount() > 0) return;
        if (infoCanal.getVisibility() == View.VISIBLE && !modoPelis) vozAlternar();
        else mostrarControles();
    }

    private void vozAlternar() {
        if (vozActiva) { vozCancelar(); return; }
        if (!nativoActivo() || modoPelis || enPubli) return;
        if (!vozOk()) { vozMensaje("🎤 " + (voz != null ? voz.motivoNoSoportada() : "Voz no disponible"), 5000); return; }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            // primera vez: se pide el permiso y, si lo aceptan, arranca solo (ver onRequestPermissionsResult)
            vozPidiendoPermiso = true;
            vozMensaje("🎤 Aceptá el permiso del micrófono", 0);
            requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, VozBuscador.REQ_AUDIO);
            return;
        }
        vozActiva = true;
        bajarVolumen(true);
        pintarMic();
        vozMensaje("🎤 Escuchando… decí el canal", 0);
        mostrarControles();
        voz.iniciarNativo(this::vozEstadoNativo);
    }

    /** Corta la escucha sin buscar nada (BACK, ABAJO, cambio de canal, cierre). */
    private void vozCancelar() {
        if (!vozActiva) return;
        if (voz != null) voz.detener();
        vozActiva = false;
        bajarVolumen(false);
        pintarMic();
        vozEstado.setVisibility(View.GONE);
        mostrarControles();
    }

    private void vozTerminar() {
        vozActiva = false;
        bajarVolumen(false);
        pintarMic();
        mostrarControles();   // reinicia los 5 s de los controles
    }

    private void vozEstadoNativo(String estado, String texto) {
        if (!vozActiva) return;
        switch (estado) {
            case "escuchando": vozMensaje("🎤 Escuchando… decí el canal", 0); break;
            case "parcial": vozMensaje("🎤 " + texto, 0); break;
            case "final": vozTerminar(); vozResolver(texto); break;
            case "sin-voz": vozTerminar(); vozMensaje("No te escuché, probá de nuevo", 2500); break;
            case "red": vozTerminar(); vozMensaje("La voz necesita internet", 3000); break;
            case "permiso-denegado": vozTerminar(); vozMensaje("Falta el permiso del micrófono", 3500); break;
            case "no-soportado": vozTerminar(); vozMensaje(voz != null ? voz.motivoNoSoportada() : "Voz no disponible", 5000); break;
            case "ocupado": vozTerminar(); vozMensaje("El micrófono está ocupado, probá de nuevo", 3000); break;
            default: vozTerminar(); vozMensaje("No se pudo usar la voz" + (texto != null && !texto.isEmpty() ? " (" + texto + ")" : ""), 4000);
        }
    }

    private void vozResolver(String texto) {
        ArrayList<BuscadorCanales.Item> cands = new ArrayList<>();
        for (int i = 0; i < canales.size(); i++) {
            Canal c = canales.get(i);
            if (c.oculto || c.esPeliculas) continue;
            cands.add(new BuscadorCanales.Item(i, c.nombre));
        }
        final BuscadorCanales.Resultado r = BuscadorCanales.buscar(cands, texto);
        if (r.items.isEmpty()) {
            vozMensaje("No encontré “" + (r.consulta.isEmpty() ? texto : r.consulta) + "”", 3500);
        } else if (r.claro) {
            vozIrA(r.mejor());
        } else {
            vozElegir(texto, r);
        }
    }

    private void vozIrA(BuscadorCanales.Item it) {
        if (it == null || it.idx < 0 || it.idx >= canales.size()) return;
        Canal c = canales.get(it.idx);
        if (canalActual != null && c.url.equals(canalActual.url)) {
            vozMensaje("Ya estás viendo " + c.nombre, 2500);
            return;
        }
        vozMensaje("▶ " + c.nombre, 1800);
        indiceActual = it.idx;
        zapPend = it.idx;
        handler.removeCallbacks(zapRun);
        handler.post(zapRun);
    }

    /** Varias coincidencias parecidas: lista para elegir (hasta 8). */
    private void vozElegir(String dicho, BuscadorCanales.Resultado r) {
        final int n = Math.min(8, r.items.size());
        final ArrayList<BuscadorCanales.Item> its = new ArrayList<>(r.items.subList(0, n));
        String[] nombres = new String[n];
        for (int i = 0; i < n; i++) nombres[i] = its.get(i).nombre;
        try {
            new AlertDialog.Builder(this)
                .setTitle("¿Cuál canal? (“" + (r.consulta.isEmpty() ? dicho : r.consulta) + "”)")
                .setItems(nombres, (d, which) -> vozIrA(its.get(which)))
                .setOnDismissListener(d -> { if (nativoActivo()) { enfocarOverlay(); mostrarControles(); } })
                .show();
        } catch (Exception e) {
            vozIrA(its.get(0));
        }
    }

    /** Texto de estado debajo del nombre del canal. ms = 0: se queda hasta que cambie. */
    private void vozMensaje(String txt, int ms) {
        if (vozEstado == null) return;
        vozEstado.setText(txt);
        vozEstado.setVisibility(View.VISIBLE);
        vozEstado.bringToFront();
        if (vozOcultarRunnable != null) handler.removeCallbacks(vozOcultarRunnable);
        if (ms > 0) {
            vozOcultarRunnable = () -> { if (!vozActiva) vozEstado.setVisibility(View.GONE); };
            handler.postDelayed(vozOcultarRunnable, ms);
        }
    }

    private void pintarMic() {
        if (btnMic == null) return;
        if (vozActiva) {
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(0xFFE53935);
            btnMic.setBackground(g);
        } else {
            btnMic.setBackgroundResource(R.drawable.btn_rotate_bg);
        }
    }

    /** Baja el audio del canal mientras se escucha (para que el micrófono no capte la tele). */
    private void bajarVolumen(boolean bajar) {
        float g = (canalActual != null) ? canalActual.gain : 1.0f;
        float f = bajar ? 0.12f : 1.0f;
        try {
            if (motorActivo == Motor.EXO && exoPlayer != null) exoPlayer.setVolume(g * f);
            else if (motorActivo == Motor.MPV && mpv != null) mpv.volumen(g * f);
            else if (motorActivo == Motor.YT && ytPlayer != null) { if (bajar) ytPlayer.mute(); else ytPlayer.unMute(); }
        } catch (Throwable ignored) {}
    }

    // =====================================================================
    //  EXTRAS DEL REPRODUCTOR (vienen del panel del Worker, pestaña Canal Oficial)
    //   - publicidad que tapa el canal (cada X minutos o a horarios)
    //   - logo / GIF arriba a la derecha
    //   - pantalla "sin emisión" para YouTube en vivo
    // =====================================================================
    private static final String PREF_EXTRAS = "extras_rep";
    private static final String FRASE_SIN_EMISION =
        "Este canal no está transmitiendo en vivo en este momento.\nVolvé a intentar más tarde o consultá los horarios de su programación.";
    private JSONObject extras = null;
    private boolean ytEsLive = false;
    private String marcaUrlCargada = "";

    private void cargarExtras() {
        try {
            String j = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_EXTRAS, null);
            if (j != null) extras = new JSONObject(j);
        } catch (Exception e) { extras = null; }
    }

    private void guardarExtras(String json) {
        try {
            JSONObject o = new JSONObject(json);
            // el contador de minutos solo se reinicia si cambió la programación (el index reenvía la config al entrar a cada canal)
            String antes = String.valueOf(extObj("publi"));
            extras = o;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_EXTRAS, json).apply();
            if (!antes.equals(String.valueOf(o.optJSONObject("publi")))) publiResetAcum();
            aplicarMarca();
            publiPrecargar();
        } catch (Exception e) { Log.e(TAG, "extras inválidos: " + e.getMessage()); }
    }

    private JSONObject extObj(String k) { return extras == null ? null : extras.optJSONObject(k); }

    private boolean esOficialActual() {
        if (extras == null || canalActual == null) return false;
        String u = extras.optString("oficialUrl", "");
        return !u.isEmpty() && u.equals(canalActual.url);
    }

    // ---------- logo / marca de agua ----------
    private void aplicarMarca() {
        if (marcaAgua == null) return;
        JSONObject m = extObj("marca");
        boolean ver = m != null && m.optBoolean("activa", false) && !m.optString("url", "").isEmpty()
            && !modoPelis && !enPubli && canalActual != null && motorActivo != Motor.WEB
            && (!"oficial".equals(m.optString("destino", "todos")) || esOficialActual());
        if (!ver) { marcaAgua.setVisibility(View.GONE); return; }
        try {
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) marcaAgua.getLayoutParams();
            int mg = dp(Math.max(0, Math.min(100, m.optInt("margen", 12))));
            lp.width = dp(Math.max(16, Math.min(600, m.optInt("ancho", 72))));
            lp.height = FrameLayout.LayoutParams.WRAP_CONTENT;
            String pos = m.optString("posicion", "ad");   // ad=arriba der, bd=abajo der, ai=arriba izq, bi=abajo izq
            int vert = pos.startsWith("b") ? android.view.Gravity.BOTTOM : android.view.Gravity.TOP;
            int horiz = pos.endsWith("i") ? android.view.Gravity.START : android.view.Gravity.END;
            lp.gravity = vert | horiz;
            lp.setMargins(mg, mg, mg, mg);
            marcaAgua.setLayoutParams(lp);
            marcaAgua.setAlpha(Math.max(10, Math.min(100, m.optInt("opacidad", 90))) / 100f);
            String url = m.optString("url", "");
            if (!url.equals(marcaUrlCargada)) {
                marcaUrlCargada = url;
                Glide.with(this).load(url).into(marcaAgua);   // Glide anima los GIF solo
            }
            marcaAgua.setVisibility(View.VISIBLE);
        } catch (Throwable t) {
            Log.e(TAG, "marca: " + t);
            marcaAgua.setVisibility(View.GONE);
        }
    }

    // ---------- YouTube sin emisión ----------
    private void mostrarSinEmision() {
        if (motorActivo != Motor.YT) return;
        detenerLoaderAnim();
        ocultarLoaders();
        try { if (ytPlayer != null) ytPlayer.pause(); } catch (Exception ignored) {}
        youtubePlayerView.setVisibility(View.INVISIBLE);   // esconde la miniatura del último stream
        JSONObject se = extObj("sinEmision");
        String frase = se != null ? se.optString("frase", "").trim() : "";
        String img = se != null ? se.optString("imagen", "").trim() : "";
        String ajuste = se != null ? se.optString("ajuste", "cubrir") : "cubrir";
        String vid = se != null ? se.optString("video", "").trim() : "";
        if (!vid.isEmpty()) iniciarVideoSinEmision(vid, ajuste, se.optBoolean("silenciar", false));
        else detenerVideoSinEmision();
        boolean hayImg = false;
        if (!img.isEmpty()) {
            try {
                seImg.setScaleType("entero".equals(ajuste) ? ImageView.ScaleType.FIT_CENTER
                    : "estirar".equals(ajuste) ? ImageView.ScaleType.FIT_XY : ImageView.ScaleType.CENTER_CROP);
                Glide.with(this).load(img).into(seImg);   // ocupa el 100% del reproductor, rotado o no
                seImg.setVisibility(View.VISIBLE);
                hayImg = true;
            } catch (Throwable t) { seImg.setVisibility(View.GONE); }
        } else {
            seImg.setVisibility(View.GONE);
        }
        // Texto: con imagen y sin frase no se muestra nada (solo la imagen). Sin imagen y sin frase, la frase de siempre.
        boolean hayMedia = hayImg || !vid.isEmpty();
        String texto = !frase.isEmpty() ? frase : (hayMedia ? "" : FRASE_SIN_EMISION);
        if (texto.isEmpty()) {
            seTxt.setVisibility(View.GONE);
        } else {
            seTxt.setText(texto);
            FrameLayout.LayoutParams tl = (FrameLayout.LayoutParams) seTxt.getLayoutParams();
            if (hayMedia) {   // franja oscura abajo, la imagen/video se sigue viendo entero
                tl.width = ViewGroup.LayoutParams.MATCH_PARENT;
                tl.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
                seTxt.setBackgroundColor(0xB3000000);
                seTxt.setPadding(dp(24), dp(12), dp(24), dp(14));
            } else {
                tl.width = ViewGroup.LayoutParams.WRAP_CONTENT;
                tl.gravity = android.view.Gravity.CENTER;
                seTxt.setBackgroundColor(0x00000000);
                seTxt.setPadding(dp(32), dp(32), dp(32), dp(32));
            }
            seTxt.setLayoutParams(tl);
            seTxt.setVisibility(View.VISIBLE);
        }
        sinEmision.setVisibility(View.VISIBLE);
    }

    /** Video de "sin señal": se reproduce una vez y queda congelado en el último cuadro (no se repite). */
    private void iniciarVideoSinEmision(String url, String ajuste, boolean silenciar) {
        try {
            detenerVideoSinEmision();
            seVid.setResizeMode("entero".equals(ajuste) ? AspectRatioFrameLayout.RESIZE_MODE_FIT
                : "estirar".equals(ajuste) ? AspectRatioFrameLayout.RESIZE_MODE_FILL : AspectRatioFrameLayout.RESIZE_MODE_ZOOM);
            seExo = new ExoPlayer.Builder(this).build();
            seExo.setRepeatMode(Player.REPEAT_MODE_OFF);
            seExo.setVolume(silenciar ? 0f : 1f);
            seExo.addListener(new Player.Listener() {
                @Override public void onPlayerError(PlaybackException error) {
                    Log.e(TAG, "video sin emisión: " + error.getMessage());
                    if (seVid != null) seVid.setVisibility(View.GONE);   // si falla, quedan la imagen y/o la frase
                }
            });
            seVid.setPlayer(seExo);
            seVid.setVisibility(View.VISIBLE);
            seExo.setMediaItem(MediaItem.fromUri(url));
            seExo.setPlayWhenReady(true);
            seExo.prepare();
        } catch (Throwable t) {
            Log.e(TAG, "video sin emisión: " + t);
            detenerVideoSinEmision();
        }
    }

    private void detenerVideoSinEmision() {
        try { if (seVid != null) { seVid.setPlayer(null); seVid.setVisibility(View.GONE); } } catch (Throwable ignored) {}
        if (seExo != null) { try { seExo.stop(); seExo.release(); } catch (Throwable ignored) {} seExo = null; }
    }

    private void ocultarSinEmision() {
        detenerVideoSinEmision();
        if (sinEmision != null) sinEmision.setVisibility(View.GONE);
    }

    // ---------- publicidad que tapa el canal ----------
    private boolean enPubli = false, publiEmpezo = false, publiTickOn = false;
    // Aviso de vencimiento (lo arma el index: {activo, video, texto, maxSeg, tramos[], nombre, vence})
    private JSONObject avisoCfg = null;
    private FrameLayout avisoCard;
    private TextView avisoTxt;
    private boolean avisoCardVisible = false;
    private long avisoVistoMs = 0;        // tiempo mirando un canal desde que se abrió el reproductor
    private long ultCartelMs = 0;         // última publicidad o aviso (elapsedRealtime): para no apilarlos
    private final Runnable avisoCardCap = () -> ocultarAvisoCard();
    private String licEstado = "";        // "full" | "demo" | "caducada" ("" = el index todavía no avisó)
    private long licHasta = 0;            // solo demo: cuándo termina (ms). Se vuelve "caducada" aunque el index esté pausado
    private String publiUltEstado = "";

    private String estadoLicVigente() {
        if ("demo".equals(licEstado) && licHasta > 0 && System.currentTimeMillis() >= licHasta) return "caducada";
        return licEstado;
    }
    private Canal publiVolver = null;
    private int publiIdx = 0;
    private long publiAcumMs = 0;
    private String publiUltHorario = "";

    private final Runnable publiTick = new Runnable() {
        @Override public void run() {
            try { publiRevisar(); } catch (Throwable t) { Log.e(TAG, "publi: " + t); }
            if (publiTickOn) handler.postDelayed(this, 10000);
        }
    };
    private final Runnable publiCapRunnable = this::terminarPubli;
    private final Runnable publiArranqueRunnable = () -> { if (enPubli && !publiEmpezo) terminarPubli(); };

    private void publiIniciarTick() {
        if (publiTickOn) return;
        publiCargarAcum();
        publiTickOn = true;
        handler.postDelayed(publiTick, 10000);
    }

    private void publiDetenerTick() { publiTickOn = false; publiUltTickMs = 0; handler.removeCallbacks(publiTick); }

    // El contador usa el reloj real (no "10 s por tick"): si el equipo anda lento y los ticks se atrasan, los minutos igual son minutos.
    // Se guarda cada minuto, así un intervalo largo (ej. 30 min) no se pierde si Android cierra la app en segundo plano.
    private long publiUltTickMs = 0;
    private boolean publiAcumCargado = false;

    private void publiResetAcum() {
        if (publiAcumMs != 0) {
            publiAcumMs = 0;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putLong("publi_acum", 0).apply();
        }
    }

    private void publiGuardarAcum() {
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
            .putLong("publi_acum", publiAcumMs).putLong("publi_acum_ts", System.currentTimeMillis()).apply();
    }

    private void publiCargarAcum() {
        if (publiAcumCargado) return;
        publiAcumCargado = true;
        long v = getSharedPreferences(PREFS, MODE_PRIVATE).getLong("publi_acum", 0);
        long ts = getSharedPreferences(PREFS, MODE_PRIVATE).getLong("publi_acum_ts", 0);
        if (v > 0 && System.currentTimeMillis() - ts < 6 * 3600 * 1000L) publiAcumMs = v;   // si pasó mucho, arranca de cero
    }

    // ---------- aviso de vencimiento de la licencia ----------
    /** Días que faltan para la fecha "YYYY-MM-DD" (0 = vence hoy). -1 si la fecha no sirve o ya venció. */
    private int diasParaVencer(String vence) {
        try {
            String[] p = vence.substring(0, 10).split("-");
            Calendar v = Calendar.getInstance();
            v.set(Integer.parseInt(p[0]), Integer.parseInt(p[1]) - 1, Integer.parseInt(p[2]), 0, 0, 0);
            v.set(Calendar.MILLISECOND, 0);
            Calendar h = Calendar.getInstance();
            h.set(h.get(Calendar.YEAR), h.get(Calendar.MONTH), h.get(Calendar.DAY_OF_MONTH), 0, 0, 0);
            h.set(Calendar.MILLISECOND, 0);
            long diff = v.getTimeInMillis() - h.getTimeInMillis();
            if (diff < 0) return -1;
            return (int) Math.round(diff / 86400000.0);
        } catch (Exception e) { return -1; }
    }

    private String armarTextoAviso(JSONObject a, int dias) {
        String t = a.optString("texto", "").trim();
        if (t.isEmpty()) t = "Hola {nombre}, tu licencia de acceso vence el {fecha} ({dias}). Para renovarla, contactá al administrador.";
        String nombre = a.optString("nombre", "").trim();
        if (nombre.isEmpty()) {   // sin nombre cargado: se omite el saludo
            t = t.replaceAll("(?i)hola\\s*\\{nombre\\}\\s*[,!.:]?\\s*", "").replace("{nombre}", "");
        } else {
            t = t.replace("{nombre}", nombre);
        }
        String v = a.optString("vence", "");
        String fecha = v.length() >= 10 ? v.substring(8, 10) + "/" + v.substring(5, 7) + "/" + v.substring(0, 4) : v;
        String cuando = dias == 0 ? "hoy" : (dias == 1 ? "mañana" : "en " + dias + " días");
        t = t.replace("{fecha}", fecha).replace("{dias}", cuando).replaceAll("\\s{2,}", " ").trim();
        if (!t.isEmpty()) t = Character.toUpperCase(t.charAt(0)) + t.substring(1);
        return t;
    }

    /** ¿Toca avisar? Solo licencias FULL vigentes, mirando un canal, con el tramo que corresponda a los días que faltan. */
    private boolean avisoRevisar(long delta) {
        avisoVistoMs += delta;
        JSONObject a = avisoCfg;
        if (a == null || !a.optBoolean("activo", false)) return false;
        if (!"full".equals(estadoLicVigente())) return false;
        if (avisoCardVisible) return false;
        String vence = a.optString("vence", "");
        int dias = diasParaVencer(vence);
        if (dias < 0) return false;
        JSONArray tr = a.optJSONArray("tramos");
        if (tr == null) return false;
        // el tramo más cercano al vencimiento que ya aplica (ej. faltan 4 días: vale el de "hasta 5")
        int mejor = Integer.MAX_VALUE;
        double cadaH = -1;
        for (int i = 0; i < tr.length(); i++) {
            JSONObject t = tr.optJSONObject(i);
            if (t == null) continue;
            int d = t.optInt("dias", -1);
            if (d >= dias && d < mejor) { mejor = d; cadaH = t.optDouble("cadaHoras", 24); }
        }
        if (cadaH <= 0) return false;
        if (avisoVistoMs < 45000) return false;                                   // nunca apenas se sintoniza
        if (SystemClock.elapsedRealtime() - ultCartelMs < 120000) return false;   // ni pegado a una publicidad u otro aviso
        android.content.SharedPreferences sp = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (!vence.equals(sp.getString("aviso_vence", ""))) {   // renovó (o es la primera vez): se empieza de cero
            sp.edit().putString("aviso_vence", vence).putLong("aviso_ult", 0).apply();
        }
        long ult = sp.getLong("aviso_ult", 0);
        long ahora = System.currentTimeMillis();
        if (ult > ahora) ult = 0;   // reloj movido hacia atrás
        if (ult != 0 && ahora - ult < (long) (cadaH * 3600000L)) return false;
        sp.edit().putLong("aviso_ult", ahora).apply();
        lanzarAviso(a, dias);
        return true;
    }

    private void lanzarAviso(JSONObject a, int dias) {
        String texto = armarTextoAviso(a, dias);
        String video = a.optString("video", "").trim();
        int maxSeg = Math.max(5, Math.min(300, a.optInt("maxSeg", 20)));
        ultCartelMs = SystemClock.elapsedRealtime();
        Log.d(TAG, "aviso de vencimiento: faltan " + dias + " días");
        if (!video.isEmpty() && tipoDe(video) != Tipo.WEB) {
            lanzarPubli(video, maxSeg);          // tapa el canal igual que la publicidad (sin verlo ni oírlo)
            mostrarAvisoCard(texto, true);
        } else {
            mostrarAvisoCard(texto, false);      // sin video: cartel sobre el canal, que sigue sonando
            handler.removeCallbacks(avisoCardCap);
            handler.postDelayed(avisoCardCap, maxSeg * 1000L);
        }
    }

    private void mostrarAvisoCard(String texto, boolean conVideo) {
        if (avisoCard == null || texto.isEmpty()) return;
        avisoTxt.setText(texto);
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) avisoTxt.getLayoutParams();
        if (conVideo) {   // franja oscura abajo; el video se ve entero
            avisoCard.setBackgroundColor(0x00000000);
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
            lp.gravity = android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL;
            avisoTxt.setBackgroundColor(0xB3000000);
            avisoTxt.setPadding(dp(24), dp(14), dp(24), dp(16));
            avisoTxt.setTextSize(18);
        } else {
            avisoCard.setBackgroundColor(0xE6000000);
            lp.width = ViewGroup.LayoutParams.WRAP_CONTENT;
            lp.gravity = android.view.Gravity.CENTER;
            avisoTxt.setBackgroundColor(0x00000000);
            avisoTxt.setPadding(dp(32), dp(32), dp(32), dp(32));
            avisoTxt.setTextSize(20);
        }
        avisoTxt.setLayoutParams(lp);
        avisoCard.setVisibility(View.VISIBLE);
        avisoCard.bringToFront();
        avisoCardVisible = true;
    }

    private void ocultarAvisoCard() {
        handler.removeCallbacks(avisoCardCap);
        avisoCardVisible = false;
        if (avisoCard != null) avisoCard.setVisibility(View.GONE);
    }

    /** Cada 10 s: ¿toca una publicidad? Solo cuenta el tiempo mirando un canal (no películas). */
    private void publiRevisar() {
        long ahora = SystemClock.elapsedRealtime();
        long delta = publiUltTickMs == 0 ? 10000 : ahora - publiUltTickMs;
        publiUltTickMs = ahora;
        if (delta < 0 || delta > 120000) delta = 10000;   // el equipo estuvo suspendido: ese lapso no cuenta

        if (enPubli || modoPelis || canalActual == null || vozActiva) return;
        if (!(motorActivo == Motor.EXO || motorActivo == Motor.MPV || motorActivo == Motor.YT)) return;
        if (avisoRevisar(delta)) return;   // aviso de vencimiento (tiene prioridad sobre la publicidad)
        JSONObject p = extObj("publi");
        if (p == null || !p.optBoolean("activa", false)) { publiResetAcum(); return; }
        if ("oficial".equals(p.optString("destino", "todos")) && !esOficialActual()) return;

        // Programación y videos según el tipo de licencia (full / demo / caducada); cada una con lo suyo o apagada.
        // Si no hay datos por licencia (configuración vieja o el index no avisó), vale la programación general.
        String est = estadoLicVigente();
        if (!est.isEmpty() && !est.equals(publiUltEstado)) {
            if (!publiUltEstado.isEmpty()) publiResetAcum();   // cambió de tipo (ej. se venció la demo)
            publiUltEstado = est;
        }
        JSONObject prog = p;
        JSONArray vids = p.optJSONArray("videos");
        JSONObject porLic = p.optJSONObject("porLicencia");
        if (porLic != null && !est.isEmpty()) {
            JSONObject b = porLic.optJSONObject(est);
            if (b != null) {
                if (!b.optBoolean("activa", true)) { publiResetAcum(); return; }
                prog = b;
                JSONArray bv = b.optJSONArray("videos");
                if (bv != null) vids = bv;
            }
        }
        if (vids == null || vids.length() == 0) return;

        boolean toca = false;
        if ("horarios".equals(prog.optString("modo", "cada"))) {
            Calendar cal = Calendar.getInstance();
            String hhmm = String.format(Locale.US, "%02d:%02d", cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE));
            String clave = cal.get(Calendar.YEAR) + "-" + cal.get(Calendar.DAY_OF_YEAR) + " " + hhmm;
            JSONArray hs = prog.optJSONArray("horarios");
            if (hs != null && !clave.equals(publiUltHorario)) {
                for (int i = 0; i < hs.length(); i++) {
                    if (hhmm.equals(hs.optString(i, ""))) { toca = true; publiUltHorario = clave; break; }
                }
            }
        } else {
            long antes = publiAcumMs;
            publiAcumMs += delta;
            if (publiAcumMs / 60000L != antes / 60000L) publiGuardarAcum();
            long cada = Math.max(1, Math.min(720, prog.optInt("cadaMin", 30))) * 60000L;
            if (publiAcumMs >= cada) toca = true;
        }
        if (!toca) return;
        String url = vids.optString(publiIdx++ % vids.length(), "");
        if (url.isEmpty()) return;
        Log.d(TAG, "publi: sale (" + est + ", acum=" + (publiAcumMs / 1000) + "s)");
        lanzarPubli(url, Math.max(5, Math.min(900, p.optInt("maxSeg", 120))));
    }

    // ---------- videos de publicidad / aviso guardados en el equipo ----------
    // Se bajan de a uno, en segundo plano y con prioridad baja, apenas llega la configuración. Cuando toca la publi
    // se reproduce el archivo local: arranca casi al instante y no depende de la red. No se corre ningún video
    // en paralelo (no se carga el equipo). Si el archivo no está listo, se reproduce directo desde internet como antes.
    private static final long PUBLI_MAX_BYTES = 120L * 1024 * 1024;
    private final ExecutorService publiExec = Executors.newSingleThreadExecutor();
    private String publiPrecargaFirma = "";

    private boolean publiEsArchivo(String url) {
        if (url == null) return false;
        String u = url.toLowerCase(Locale.US);
        if (!(u.startsWith("http://") || u.startsWith("https://"))) return false;
        if (tipoDe(url) != Tipo.DIRECTO) return false;
        int q = u.indexOf('?'); if (q >= 0) u = u.substring(0, q);
        int h = u.indexOf('#'); if (h >= 0) u = u.substring(0, h);
        return u.endsWith(".mp4") || u.endsWith(".webm") || u.endsWith(".mkv") || u.endsWith(".mov") || u.endsWith(".m4v");
    }

    private File publiArchivo(String url) {
        String u = url.toLowerCase(Locale.US);
        int q = u.indexOf('?'); if (q >= 0) u = u.substring(0, q);
        int dot = u.lastIndexOf('.');
        String ext = dot >= 0 ? u.substring(dot) : ".mp4";
        String nombre = Integer.toHexString(url.hashCode()) + "_" + Integer.toHexString(url.length()) + ext;
        return new File(new File(getCacheDir(), "publi"), nombre);
    }

    /** Ruta del archivo guardado si está completo; si no, la misma URL (se reproduce desde internet). */
    private String publiLocal(String url) {
        try {
            if (!publiEsArchivo(url)) return url;
            File f = publiArchivo(url);
            if (f.isFile() && f.length() > 10 * 1024) return f.getAbsolutePath();
        } catch (Exception ignored) {}
        return url;
    }

    private void publiUrlsDe(JSONArray arr, Set<String> out) {
        if (arr == null) return;
        for (int i = 0; i < arr.length(); i++) {
            String s = arr.optString(i, "").trim();
            if (publiEsArchivo(s)) out.add(s);
        }
    }

    /** Junta los videos de publicidad (general y por licencia) y el del aviso, y baja los que falten. */
    private void publiPrecargar() {
        try {
            final Set<String> urls = new java.util.LinkedHashSet<>();
            JSONObject p = extObj("publi");
            if (p != null && p.optBoolean("activa", false)) {
                publiUrlsDe(p.optJSONArray("videos"), urls);
                JSONObject pl = p.optJSONObject("porLicencia");
                if (pl != null) {
                    java.util.Iterator<String> it = pl.keys();
                    while (it.hasNext()) {
                        JSONObject b = pl.optJSONObject(it.next());
                        if (b != null && b.optBoolean("activa", true)) publiUrlsDe(b.optJSONArray("videos"), urls);
                    }
                }
            }
            if (avisoCfg != null) {
                String v = avisoCfg.optString("video", "").trim();
                if (publiEsArchivo(v)) urls.add(v);
            }
            final String firma = String.valueOf(urls);
            if (firma.equals(publiPrecargaFirma)) return;   // la configuración se reenvía seguido: no repetir
            publiPrecargaFirma = firma;
            publiExec.execute(() -> publiBajar(urls));
        } catch (Exception e) { Log.e(TAG, "publi: precarga " + e.getMessage()); }
    }

    private void publiBajar(Set<String> urls) {
        try { android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND); } catch (Exception ignored) {}
        File dir = new File(getCacheDir(), "publi");
        if (!dir.isDirectory() && !dir.mkdirs()) return;
        Set<String> vigentes = new HashSet<>();
        for (String url : urls) vigentes.add(publiArchivo(url).getName());
        File[] viejos = dir.listFiles();   // se borra lo que ya no está en la configuración (y restos a medio bajar)
        if (viejos != null) for (File f : viejos) {
            if (!vigentes.contains(f.getName())) { try { f.delete(); } catch (Exception ignored) {} }
        }
        for (String url : urls) {
            File dest = publiArchivo(url);
            if (dest.isFile() && dest.length() > 10 * 1024) continue;
            File tmp = new File(dir, dest.getName() + ".part");
            HttpURLConnection conn = null;
            boolean ok = false;
            try {
                conn = (HttpURLConnection) new URL(url).openConnection();
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(15000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", UA);
                if (conn.getResponseCode() != 200) throw new java.io.IOException("HTTP " + conn.getResponseCode());
                long len = conn.getContentLengthLong();
                if (len > PUBLI_MAX_BYTES) throw new java.io.IOException("demasiado grande");
                long total = 0;
                try (InputStream in = conn.getInputStream(); OutputStream out = new FileOutputStream(tmp)) {
                    byte[] buf = new byte[32 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        total += n;
                        if (total > PUBLI_MAX_BYTES) throw new java.io.IOException("demasiado grande");
                        out.write(buf, 0, n);
                    }
                }
                if (len > 0 && total != len) throw new java.io.IOException("incompleto");
                ok = total > 10 * 1024 && tmp.renameTo(dest);
                Log.d(TAG, "publi: guardada en el equipo (" + (total / 1024) + " KB)");
            } catch (Exception e) {
                Log.w(TAG, "publi: no se pudo guardar el video: " + e.getMessage());
            } finally {
                if (conn != null) conn.disconnect();
                if (!ok) { try { tmp.delete(); } catch (Exception ignored) {} }
            }
        }
    }

    private void lanzarPubli(String url, int maxSeg) {
        if (tipoDe(url) == Tipo.WEB) { Log.e(TAG, "publi: ese tipo de link no se puede usar"); return; }
        publiVolver = canalActual;
        enPubli = true;
        publiEmpezo = false;
        publiResetAcum();
        handler.removeCallbacks(zapRun);
        zapPend = -1;
        ocultarControlesNativos();
        reproducirCanal(new Canal(publiLocal(url), "Publicidad", "", "", 1.0f), true);
        handler.removeCallbacks(publiCapRunnable);
        handler.postDelayed(publiCapRunnable, maxSeg * 1000L);
        handler.removeCallbacks(publiArranqueRunnable);
        handler.postDelayed(publiArranqueRunnable, 25000);
    }

    /** Fin del video publicitario (terminó, falló, pasó el tiempo máximo o se salteó con ATRÁS): vuelve el canal. */
    private void terminarPubli() {
        if (!enPubli) return;
        enPubli = false;
        handler.removeCallbacks(publiCapRunnable);
        handler.removeCallbacks(publiArranqueRunnable);
        Canal v = publiVolver;
        publiVolver = null;
        publiResetAcum();
        ocultarAvisoCard();
        if (v != null && playerContainer != null && playerContainer.getVisibility() == View.VISIBLE) {
            reproducirCanal(v, true);   // se vuelve a sintonizar, sin cartel y con su sonido
        }
    }

    private void publiLimpiar() {
        enPubli = false;
        avisoVistoMs = 0;
        ocultarAvisoCard();
        publiVolver = null;
        handler.removeCallbacks(publiCapRunnable);
        handler.removeCallbacks(publiArranqueRunnable);
        publiDetenerTick();
    }

    // =====================================================================
    //  CICLO DE VIDA
    // =====================================================================
    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        myWebView = findViewById(R.id.webview);
        playerView = findViewById(R.id.player_view);
        playerContainer = findViewById(R.id.player_container);
        rotWrapper = findViewById(R.id.rot_wrapper);
        infoCanal = findViewById(R.id.info_canal);
        logoCanal = findViewById(R.id.logo_canal);
        nombreCanal = findViewById(R.id.nombre_canal);
        numeroCanal = findViewById(R.id.numero_canal);
        btnPrev = findViewById(R.id.btn_prev);
        btnNext = findViewById(R.id.btn_next);
        btnClose = findViewById(R.id.btn_close);
        btnRotate = findViewById(R.id.btn_rotate);
        btnMic = findViewById(R.id.btn_mic);
        sinEmision = findViewById(R.id.sin_emision);
        seImg = findViewById(R.id.se_img);
        seVid = findViewById(R.id.se_vid);
        seTxt = findViewById(R.id.se_txt);
        marcaAgua = findViewById(R.id.marca_agua);
        avisoCard = findViewById(R.id.aviso_card);
        avisoTxt = findViewById(R.id.aviso_txt);
        avisoCard.setOnClickListener(v -> { if (enPubli) terminarPubli(); else ocultarAvisoCard(); });
        vozEstado = findViewById(R.id.voz_estado);
        btnShield = findViewById(R.id.btn_shield);
        exoLoader = findViewById(R.id.exo_loader);
        exoLoaderError = findViewById(R.id.exo_loader_error);
        overlayControls = findViewById(R.id.overlay_controls);
        youtubePlayerView = findViewById(R.id.youtube_player_view);

        overlayControls.setFocusable(true);
        overlayControls.setFocusableInTouchMode(true);

        youtubePlayerView.setFocusable(false);
        youtubePlayerView.setFocusableInTouchMode(false);
        youtubePlayerView.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus && motorActivo == Motor.YT) handler.postDelayed(() -> {
                if (motorActivo == Motor.YT) enfocarOverlay();
            }, 200);
        });

        inicializarPublicidadNativa();

        rotado = getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("rotado", false);

        // ----- Exo -----
        DefaultRenderersFactory renderers = new DefaultRenderersFactory(this).setEnableDecoderFallback(true);
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
            .setBufferDurationsMs(10000, 30000, 2500, 5000)
            .setTargetBufferBytes(24 * 1024 * 1024)
            .build();
        exoPlayer = new ExoPlayer.Builder(this, renderers).setLoadControl(loadControl).build();
        inyectarTextureView();
        playerView.setPlayer(exoPlayer);
        videoTexture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { exoPlayer.setVideoTextureView(videoTexture); }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
        exoPlayer.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (motorActivo != Motor.EXO) return;
                if (state == Player.STATE_READY) {
                    if (enPubli) publiEmpezo = true;
                    reintentos = 0;
                    detenerLoaderAnim();
                    ocultarLoaders();
                    if (timeoutCanalCaido != null) { handler.removeCallbacks(timeoutCanalCaido); timeoutCanalCaido = null; }
                    avisarAlWebView("window.gtv&&window.gtv.onNativoListo&&window.gtv.onNativoListo();");
                    diagnosticarAudioExo();
                } else if (state == Player.STATE_BUFFERING) {
                    mostrarLoaderSintonizando();
                } else if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) {
                    if (state == Player.STATE_ENDED && enPubli) { handler.post(MainActivity.this::terminarPubli); return; }
                    if (state == Player.STATE_ENDED && modoPelis && pelisConCaps)
                        avisarAlWebView("window.zapPeliculas&&window.zapPeliculas(1,true);");
                    detenerLoaderAnim();
                    ocultarLoaders();
                }
            }

            /** El canal trae audio pero este equipo no tiene decodificador para ninguna pista: pasa a MPV. */
            @Override public void onTracksChanged(Tracks tracks) {
                if (motorActivo != Motor.EXO || enPubli || canalActual == null || fallbackProbado) return;
                boolean hayAudio = false, decodificable = false;
                for (Tracks.Group g : tracks.getGroups()) {
                    if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
                    hayAudio = true;
                    if (g.isSupported(true)) decodificable = true;
                }
                if (!hayAudio || decodificable) return;
                final Canal c = canalActual;
                final int ses = sesion;
                Log.w(TAG, "DIAG-AUDIO Exo no puede decodificar el audio de " + c.url + " -> MPV");
                fallbackProbado = true;
                marcarMpvPorAudio(c.url);
                handler.post(() -> { if (ses == sesion && motorActivo == Motor.EXO) iniciarMpv(c); });
            }

            @Override public void onPlayerError(PlaybackException error) {
                if (motorActivo != Motor.EXO) return;
                if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    try { exoPlayer.seekToDefaultPosition(); exoPlayer.prepare(); } catch (Exception ignored) {}
                    return;
                }
                if (reintentar()) return;
                Log.e(TAG, "ExoPlayer error (" + error.errorCode + "): " + error.getMessage());
                fallaMotor(Motor.EXO);
            }
        });

        // ----- MPV (la textura se crea ya, queda INVISIBLE hasta que se use) -----
        mpv = new MpvEngine();
        mpvTextureView = new TextureView(this);
        mpvTextureView.setLayoutParams(new FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        mpvTextureView.setVisibility(View.INVISIBLE);
        mpvTextureView.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) { mpv.tamano(w, h); mpv.onSurface(st); }
            // al girar el reproductor (horizontal <-> vertical) la superficie cambia de tamaño: MPV tiene que enterarse
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { mpv.tamano(w, h); }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { mpv.onSurfaceDestruida(); return true; }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {}
        });
        rotWrapper.addView(mpvTextureView, 0); // índice 0: queda DEBAJO del ticker y del modal

        // ----- YouTube nativo -----
        getLifecycle().addObserver(youtubePlayerView);
        youtubePlayerView.setVisibility(View.GONE);
        youtubePlayerView.addYouTubePlayerListener(new AbstractYouTubePlayerListener() {
            @Override public void onStateChange(YouTubePlayer yp, PlayerConstants.PlayerState st) {
                if (motorActivo != Motor.YT || st != PlayerConstants.PlayerState.ENDED) return;
                if (enPubli) handler.post(MainActivity.this::terminarPubli);   // terminó el video publicitario
                else if (ytEsLive) handler.post(MainActivity.this::mostrarSinEmision);   // el vivo terminó
            }
            @Override public void onReady(YouTubePlayer youTubePlayer) {
                ytPlayer = youTubePlayer;
                if (ytVideoPendiente != null && motorActivo == Motor.YT) {
                    String v = ytVideoPendiente;
                    ytVideoPendiente = null;
                    try { youTubePlayer.loadVideo(v, 0f); } catch (Exception ignored) {}
                    if (enPubli) publiEmpezo = true;
                    detenerLoaderAnim();
                    ocultarLoaders();
                    avisarAlWebView("window.gtv&&window.gtv.onNativoListo&&window.gtv.onNativoListo();");
                }
            }
        });

        voz = new VozBuscador(this, js -> avisarAlWebView(js));
        cargarExtras();
        configurarWebView();
        configurarBotones();

        myWebView.loadUrl("file:///android_asset/splash.html");
        final long splashStart = System.currentTimeMillis();
        final long SPLASH_MIN_MS = 3000;
        handler.postDelayed(new Runnable() {
            @Override public void run() {
                long remaining = SPLASH_MIN_MS - (System.currentTimeMillis() - splashStart);
                if (remaining > 0) { handler.postDelayed(this, remaining); return; }
                if (myWebView == null) return;
                String current = myWebView.getUrl();
                if (current != null && current.contains("splash.html")) myWebView.loadUrl("file:///android_asset/index.html");
            }
        }, 300);

        ocultarBarrasSistema();

        handler.postDelayed(this::checkForUpdates, 2000);
        handler.postDelayed(() -> {
            try { inicializarWatchNext(); } catch (Throwable t) { Log.e(TAG, "WatchNext init error: " + t); }
        }, 5000);
        manejarIntentEntrante(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        manejarIntentEntrante(intent);
    }

    @Override protected void onStart() {
        super.onStart();
        if (motorActivo == Motor.EXO && exoPlayer != null) { try { exoPlayer.play(); } catch (Exception ignored) {} }
        if (motorActivo == Motor.MPV) mpv.pausa(false);
    }

    @Override protected void onPause() {
        super.onPause();
        if (myWebView != null && !nativoActivo()) { myWebView.onPause(); myWebView.pauseTimers(); }
    }

    @Override protected void onResume() {
        super.onResume();
        if (myWebView != null && !nativoActivo()) { myWebView.onResume(); myWebView.resumeTimers(); }
    }

    @Override protected void onStop() {
        super.onStop();
        if (exoPlayer != null) { try { exoPlayer.pause(); } catch (Exception ignored) {} }
        if (mpv != null) mpv.pausa(true);
        // si está abierta la pantalla de voz del sistema, la escucha sigue: se corta recién cuando vuelve el resultado
        if (vozActiva && !(voz != null && voz.externaPendiente())) { vozActiva = false; bajarVolumen(false); pintarMic(); }
        if (voz != null) voz.liberar();
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (voz != null) voz.onResultado(req, res, data);
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        if (voz != null) voz.liberar();
        tickerDetener(true);
        detenerLoaderAnim();
        if (pubModalClose != null) { try { pubHandler.removeCallbacks(pubModalClose); } catch (Exception ignored) {} pubModalClose = null; }
        ocultarSinEmision();
        handler.removeCallbacksAndMessages(null);
        try { File f = new File(getCacheDir(), "update.apk"); if (f.exists()) f.delete(); } catch (Exception ignored) {}
        if (exoPlayer != null) { try { exoPlayer.release(); } catch (Exception ignored) {} exoPlayer = null; }
        if (mpv != null) { mpv.destruir(); mpv = null; }
        if (youtubePlayerView != null) { try { youtubePlayerView.release(); } catch (Exception ignored) {} }
        if (myWebView != null) {
            try { myWebView.loadUrl("about:blank"); myWebView.stopLoading(); myWebView.destroy(); } catch (Exception ignored) {}
            myWebView = null;
        }
        ytExec.shutdownNow();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (playerContainer.getVisibility() == View.VISIBLE) {
            switch (keyCode) {
                case KeyEvent.KEYCODE_DPAD_RIGHT: navegar(+1); mostrarControles(); return true;
                case KeyEvent.KEYCODE_DPAD_LEFT: navegar(-1); mostrarControles(); return true;
                case KeyEvent.KEYCODE_DPAD_UP: teclaArriba(event); return true;
                case KeyEvent.KEYCODE_DPAD_DOWN: if (vozActiva) vozCancelar(); mostrarControles(); return true;
                case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER:
                    mostrarControles(); return true;
            }
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override public void onBackPressed() {
        if (enPubli) { terminarPubli(); return; }   // ATRÁS durante la publicidad: la saltea y vuelve al canal
        if (avisoCardVisible) { ocultarAvisoCard(); return; }   // cartel de vencimiento sobre el canal
        if (vozActiva) { vozCancelar(); return; }   // primero corta el micrófono
        if (motorActivo != Motor.NINGUNO) { cerrarReproductor(); return; }
        if (myWebView == null) { finish(); return; }
        myWebView.evaluateJavascript(
            "(function(){try{return window.atrasNativo?window.atrasNativo():false}catch(e){return false}})()",
            v -> { if (!"true".equals(v)) finishAndRemoveTask(); });
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) ocultarBarrasSistema();
    }

    // =====================================================================
    //  EXO: media source
    // =====================================================================
    private MediaSource construirMediaSource(Canal c) {
        DefaultHttpDataSource.Factory f = new DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(10000)
            .setReadTimeoutMs(10000);
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", UA);
        h.put("Accept", "*/*");
        if (c.referer != null && !c.referer.isEmpty()) {
            h.put("Referer", c.referer);
            try {
                URL u = new URL(c.referer);
                h.put("Origin", u.getProtocol() + "://" + u.getHost());
            } catch (Exception ignored) {}
        }
        f.setDefaultRequestProperties(h);

        boolean local = c.url.startsWith("/");   // video de publicidad ya guardado en el equipo
        MediaItem.Builder ib = new MediaItem.Builder().setUri(local ? "file://" + c.url : c.url);
        String mime = mimeDe(c.url);
        if (mime != null) ib.setMimeType(mime);
        MediaItem mediaItem = ib.build();

        String ul = c.url.toLowerCase();
        if (ul.contains(".m3u8") || ul.contains("type=m3u8") || ul.contains("format=m3u8")) {
            DefaultHlsExtractorFactory hlsEf = new DefaultHlsExtractorFactory(
                DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES, false);
            return new HlsMediaSource.Factory(f)
                .setExtractorFactory(hlsEf)
                .setAllowChunklessPreparation(false)
                .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(6))
                .createMediaSource(mediaItem);
        }

        DefaultExtractorsFactory extractors = new DefaultExtractorsFactory().setTsExtractorFlags(
            DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS);
        return new DefaultMediaSourceFactory(local ? new DefaultDataSource.Factory(this) : f, extractors)
            .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(6))
            .createMediaSource(mediaItem);
    }

    private String mimeDe(String u) {
        String s = u.toLowerCase();
        if (s.contains(".m3u8") || s.contains("type=hls") || s.contains("format=hls")
            || s.contains("type=m3u8") || s.contains("format=m3u8")) return "application/x-mpegURL";
        if (s.contains(".mpd")) return "application/dash+xml";
        if (s.contains(".ts")) return "video/mp2t";
        if (s.contains(".mp4")) return "video/mp4";
        if (s.contains(".webm")) return "video/webm";
        if (s.contains(".mkv")) return "video/x-matroska";
        return null;
    }

    private void inyectarTextureView() {
        View contentFrame = playerView.findViewById(androidx.media3.ui.R.id.exo_content_frame);
        if (!(contentFrame instanceof ViewGroup)) return;
        ViewGroup cf = (ViewGroup) contentFrame;
        for (int i = cf.getChildCount() - 1; i >= 0; i--) if (cf.getChildAt(i) instanceof SurfaceView) cf.removeViewAt(i);
        videoTexture = new TextureView(this);
        videoTexture.setLayoutParams(new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        cf.addView(videoTexture, 0);
    }

    // =====================================================================
    //  ROTACIÓN / BOTONES / CONTROLES
    // =====================================================================
    private void rotar() {
        rotado = !rotado;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("rotado", rotado).apply();
        aplicarRotacion();
        reposicionarBotones();
        reiniciarTickerSiVisible();
        avisarAlWebView("window.rotarDesdeAndroid&&window.rotarDesdeAndroid(" + rotado + ");");
    }

    private void aplicarRotacion() {
        if (playerContainer.getWidth() == 0 || playerContainer.getHeight() == 0) return;
        int w = playerContainer.getWidth(), h = playerContainer.getHeight();
        ViewGroup.LayoutParams lp = rotWrapper.getLayoutParams();
        if (rotado) { lp.width = h; lp.height = w; }
        else { lp.width = ViewGroup.LayoutParams.MATCH_PARENT; lp.height = ViewGroup.LayoutParams.MATCH_PARENT; }
        rotWrapper.setLayoutParams(lp);
        rotWrapper.setRotation(rotado ? 90f : 0f);
        rotWrapper.requestLayout();
    }

    private void reposicionarBotones() {
        FrameLayout.LayoutParams lpRot = (FrameLayout.LayoutParams) btnRotate.getLayoutParams();
        FrameLayout.LayoutParams lpClose = (FrameLayout.LayoutParams) btnClose.getLayoutParams();
        if (rotado) {
            lpRot.gravity = Gravity.TOP | Gravity.END;
            lpRot.topMargin = 40; lpRot.rightMargin = 40; lpRot.bottomMargin = 0;
            lpClose.gravity = Gravity.BOTTOM | Gravity.END;
            lpClose.bottomMargin = 40; lpClose.rightMargin = 40;
        } else {
            lpRot.gravity = Gravity.BOTTOM | Gravity.END;
            lpRot.bottomMargin = 160; lpRot.rightMargin = 40; lpRot.topMargin = 0;
            lpClose.gravity = Gravity.BOTTOM | Gravity.END;
            lpClose.bottomMargin = 40; lpClose.rightMargin = 40;
        }
        btnRotate.setLayoutParams(lpRot);
        btnClose.setLayoutParams(lpClose);
    }

    private void configurarBotones() {
        btnShield.setOnClickListener(v -> mostrarControles());
        btnNext.setOnClickListener(v -> { navegar(+1); mostrarControles(); });
        btnPrev.setOnClickListener(v -> { navegar(-1); mostrarControles(); });
        btnClose.setOnClickListener(v -> cerrarReproductor());
        btnRotate.setOnClickListener(v -> { rotar(); mostrarControles(); });
        btnMic.setOnClickListener(v -> { vozAlternar(); mostrarControles(); });
        overlayControls.setOnClickListener(v -> mostrarControles());
        overlayControls.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN) {
                if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) { navegar(+1); mostrarControles(); return true; }
                if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) { navegar(-1); mostrarControles(); return true; }
                if (keyCode == KeyEvent.KEYCODE_DPAD_UP) { teclaArriba(event); return true; }
                if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) { if (vozActiva) vozCancelar(); mostrarControles(); return true; }
                if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) { mostrarControles(); return true; }
            }
            return false;
        });
        overlayControls.setOnTouchListener(new View.OnTouchListener() {
            private float startX = 0, startY = 0;
            private long startTime = 0;
            @Override public boolean onTouch(View v, MotionEvent event) {
                switch (event.getAction()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = event.getX(); startY = event.getY();
                        startTime = System.currentTimeMillis();
                        return false;
                    case MotionEvent.ACTION_UP:
                        float dx = event.getX() - startX, dy = event.getY() - startY;
                        long dur = System.currentTimeMillis() - startTime;
                        if (Math.abs(dx) > 80 && Math.abs(dy) < 120 && dur < 500) {
                            navegar(dx > 0 ? -1 : +1);
                            mostrarControles();
                            return true;
                        }
                        return false;
                    default: return false;
                }
            }
        });
    }

    private void mostrarControles() {
        if (enPubli) return;
        if (!nativoActivo()) return;
        if (playerContainer.getVisibility() != View.VISIBLE) playerContainer.setVisibility(View.VISIBLE);
        infoCanal.setVisibility(View.VISIBLE);
        btnPrev.setVisibility(View.VISIBLE); btnNext.setVisibility(View.VISIBLE);
        btnClose.setVisibility(View.VISIBLE); btnRotate.setVisibility(View.VISIBLE);
        btnMic.setVisibility(vozPosible() ? View.VISIBLE : View.GONE);   // en películas no hay micrófono
        overlayControls.setVisibility(View.VISIBLE);
        overlayControls.bringToFront();
        infoCanal.bringToFront();
        if (vozEstado.getVisibility() == View.VISIBLE) vozEstado.bringToFront();
        btnPrev.bringToFront(); btnNext.bringToFront();
        btnClose.bringToFront(); btnRotate.bringToFront();
        overlayControls.setFocusable(true);
        overlayControls.setFocusableInTouchMode(true);
        overlayControls.requestFocus();
        if (ocultarControlesRunnable != null) handler.removeCallbacks(ocultarControlesRunnable);
        ocultarControlesRunnable = this::autoOcultarControles;
        handler.postDelayed(ocultarControlesRunnable, 5000);
    }

    /** Los controles se ocultan solos a los 5 s, salvo que el micrófono esté escuchando. */
    private void autoOcultarControles() {
        if (vozActiva) { handler.postDelayed(ocultarControlesRunnable, 1500); return; }
        ocultarControlesNativos();
    }

    private void ocultarControlesNativos() {
        infoCanal.setVisibility(View.GONE);
        btnPrev.setVisibility(View.GONE); btnNext.setVisibility(View.GONE);
        btnClose.setVisibility(View.GONE); btnRotate.setVisibility(View.GONE);
        btnMic.setVisibility(View.GONE);
        if (!vozActiva) vozEstado.setVisibility(View.GONE);
    }

    // ---------- loaders ----------
    private void mostrarLoaderSintonizando() {
        if (exoLoader == null) return;
        if (sinCartel) { ocultarLoaders(); return; }   // entrando/saliendo de una publicidad: sin cartel
        if (exoLoaderError != null) exoLoaderError.setVisibility(View.GONE);
        exoLoader.setVisibility(View.VISIBLE);
        if (loaderAnim != null) loaderHandler.removeCallbacks(loaderAnim);
        loaderPunto = 0;
        loaderAnim = new Runnable() {
            @Override public void run() {
                if (exoLoader == null || exoLoader.getVisibility() != View.VISIBLE) return;
                int paso = loaderPunto % 4;
                exoLoader.setText("Sintonizando" + (paso == 0 ? "   " : paso == 1 ? ".  " : paso == 2 ? ".. " : "..."));
                loaderPunto++;
                loaderHandler.postDelayed(this, 400);
            }
        };
        loaderHandler.post(loaderAnim);
    }

    private void mostrarLoaderError() {
        if (exoLoader != null) exoLoader.setVisibility(View.GONE);
        if (exoLoaderError != null) exoLoaderError.setVisibility(View.VISIBLE);
    }

    private void ocultarLoaders() {
        if (exoLoader != null) { exoLoader.setVisibility(View.GONE); exoLoader.setText("Sintonizando..."); }
        if (exoLoaderError != null) exoLoaderError.setVisibility(View.GONE);
    }

    private void detenerLoaderAnim() { if (loaderAnim != null) loaderHandler.removeCallbacks(loaderAnim); }

    // =====================================================================
    //  WEBVIEW
    // =====================================================================
    private void irACanalWebView(final int idx) { irACanalWebView(idx, 0); }

    private void irACanalWebView(final int idx, final int intento) {
        runOnUiThread(() -> {
            if (myWebView == null) return;
            myWebView.evaluateJavascript(
                "(function(){try{return typeof window.irACanal==='function';}catch(e){return false;}})()",
                value -> {
                    if ("true".equals(value)) myWebView.evaluateJavascript("window.irACanal(" + idx + ");", null);
                    else if (intento < 10) handler.postDelayed(() -> irACanalWebView(idx, intento + 1), 300);
                });
        });
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void configurarWebView() {
        WebSettings s = myWebView.getSettings();
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setLoadWithOverviewMode(true); s.setUseWideViewPort(true);
        s.setDatabaseEnabled(true); s.setSupportZoom(false);
        s.setSaveFormData(false); s.setGeolocationEnabled(false);
        s.setTextZoom(100);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setSupportMultipleWindows(false);
        s.setUserAgentString(UA);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(myWebView, true);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            myWebView.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false);

        myWebView.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                if (url != null && url.contains("splash.html")) return;
                webViewListo = true;
                if (url != null && url.contains("index.html")) {
                    indexListo = true;
                    refrescarListaRemota();
                }
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                try {
                    String url = request.getUrl().toString();
                    if (url.startsWith(WORKER_URL) || url.startsWith("https://gtv-portero.abrel03.workers.dev")) {
                        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
                        conn.setRequestMethod(request.getMethod());
                        for (Map.Entry<String, String> e : request.getRequestHeaders().entrySet())
                            conn.setRequestProperty(e.getKey(), e.getValue());
                        conn.setRequestProperty("X-GTV-Origin", SELLO);
                        conn.setConnectTimeout(15000);
                        conn.setReadTimeout(15000);
                        String contentType = conn.getContentType();
                        String mimeType = "text/html", charset = "UTF-8";
                        if (contentType != null) {
                            String[] partes = contentType.split(";");
                            mimeType = partes[0].trim();
                            for (int i = 1; i < partes.length; i++) {
                                if (partes[i].trim().toLowerCase().startsWith("charset="))
                                    charset = partes[i].trim().substring(8).replace("\"", "");
                            }
                        }
                        return new WebResourceResponse(mimeType, charset, conn.getInputStream());
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Error interceptando petición: " + e.getMessage());
                }
                return super.shouldInterceptRequest(view, request);
            }

            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (!url.startsWith("http://") && !url.startsWith("https://") && !url.startsWith("file://")) {
                    try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); } catch (Exception ignored) {}
                    return true;
                }
                return false;
            }
        });
        myWebView.setOverScrollMode(WebView.OVER_SCROLL_NEVER);
        myWebView.addJavascriptInterface(new WebAppInterface(), "AndroidPlayer");
    }

    private void avisarAlWebView(String js) {
        if (myWebView == null || !webViewListo) return;
        myWebView.post(() -> {
            try { if (myWebView != null) myWebView.evaluateJavascript("javascript:(function(){try{" + js + "}catch(e){}})();", null); } catch (Exception ignored) {}
        });
    }

    // =====================================================================
    //  PUBLICIDAD NATIVA (ticker + modal)
    // =====================================================================
    private void inicializarPublicidadNativa() {
        if (rotWrapper == null) return;
        pubTickerBox = new FrameLayout(this);
        pubTickerBox.setVisibility(View.GONE);
        pubTickerBox.setBackgroundColor(0x88000000);
        FrameLayout.LayoutParams boxLp = new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(36));
        boxLp.gravity = Gravity.BOTTOM;
        pubTickerBox.setLayoutParams(boxLp);
        pubTickerTxt = new TextView(this);
        pubTickerTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        pubTickerTxt.setSingleLine(true);
        pubTickerTxt.setHorizontallyScrolling(true);
        pubTickerTxt.setTextColor(0xFFFFFFFF);
        pubTickerTxt.setShadowLayer(4f, 0f, 1f, 0xD9000000);
        pubTickerTxt.setGravity(Gravity.CENTER_VERTICAL);
        pubTickerTxt.setPadding(dp(12), 0, dp(12), 0);
        pubTickerTxt.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.MATCH_PARENT));
        pubTickerBox.addView(pubTickerTxt);
        rotWrapper.addView(pubTickerBox);

        pubModal = new FrameLayout(this);
        pubModal.setVisibility(View.GONE);
        pubModal.setBackgroundColor(0xCC000000);
        FrameLayout.LayoutParams modalLp = new FrameLayout.LayoutParams(dp(180), dp(180));
        modalLp.gravity = Gravity.BOTTOM | Gravity.END;
        modalLp.setMargins(dp(16), dp(16), dp(16), dp(48));
        pubModal.setLayoutParams(modalLp);
        pubModalImg = new ImageView(this);
        pubModalImg.setScaleType(ImageView.ScaleType.FIT_CENTER);
        pubModalImg.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        pubModal.addView(pubModalImg);
        pubModalVid = new VideoView(this);
        pubModalVid.setVisibility(View.GONE);
        pubModalVid.setLayoutParams(new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        pubModal.addView(pubModalVid);
        rotWrapper.addView(pubModal);
    }

    private int dp(int v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private int parsearColor(String c, int def) {
        if (c == null) return def;
        String s = c.trim().toLowerCase();
        if (s.isEmpty()) return def;
        if (s.equals("transparent")) return Color.TRANSPARENT;
        try {
            if (s.startsWith("#") && s.length() == 4) {
                s = "#" + s.charAt(1) + s.charAt(1) + s.charAt(2) + s.charAt(2) + s.charAt(3) + s.charAt(3);
            } else if (s.startsWith("#") && s.length() == 9) {
                s = "#" + s.substring(7, 9) + s.substring(1, 7);
            }
            return Color.parseColor(s);
        } catch (Exception e) { return def; }
    }

    private final Runnable pubTickerLoop = new Runnable() {
        @Override public void run() {
            if (!pubTickerRunning || pubTickerBox == null) return;
            float t = (SystemClock.uptimeMillis() - pubTickerT0) / (float) pubTickerDurMs;
            if (t >= 1f) {
                pubTickerRunning = false;
                pubTickerBox.setVisibility(View.GONE);
                avisarAlWebView("window.gtv&&window.gtv.onTickerTerminado&&window.gtv.onTickerTerminado();");
                return;
            }
            if (pubTickerTxt != null) pubTickerTxt.setTranslationX(pubTickerFrom + (pubTickerTo - pubTickerFrom) * t);
            pubTickerBox.postOnAnimation(this);
        }
    };

    private void tickerDetener(boolean ocultar) {
        pubTickerRunning = false;
        pubTickerGen++;
        if (pubTickerBox != null) {
            pubTickerBox.removeCallbacks(pubTickerLoop);
            if (ocultar) pubTickerBox.setVisibility(View.GONE);
        }
    }

    private void tickerArrancar(final int gen, final float prog, long delayMs) {
        if (pubTickerBox == null || pubTickerTxt == null) return;
        pubTickerBox.removeCallbacks(pubTickerLoop);
        pubTickerRunning = false;
        pubTickerBox.setVisibility(View.INVISIBLE);
        final int[] intentos = {0};
        pubTickerBox.postDelayed(new Runnable() {
            @Override public void run() {
                if (gen != pubTickerGen || pubTickerBox == null) return;
                int ancho = pubTickerBox.getWidth();
                if (ancho <= 0) { if (++intentos[0] < 50) pubTickerBox.postDelayed(this, 100); return; }
                float anchoTexto = pubTickerTxt.getPaint().measureText(pubTickerTxt.getText().toString());
                int anchoView = (int) Math.ceil(anchoTexto) + dp(24);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pubTickerTxt.getLayoutParams();
                if (lp.width != anchoView) { lp.width = anchoView; pubTickerTxt.setLayoutParams(lp); }
                pubTickerFrom = ancho;
                pubTickerTo = -anchoView;
                pubTickerT0 = SystemClock.uptimeMillis() - (long) (prog * pubTickerDurMs);
                pubTickerTxt.setTranslationX(pubTickerFrom + (pubTickerTo - pubTickerFrom) * prog);
                pubTickerBox.setVisibility(View.VISIBLE);
                pubTickerRunning = true;
                pubTickerBox.postOnAnimation(pubTickerLoop);
            }
        }, delayMs);
    }

    private void reiniciarTickerSiVisible() {
        if (pubTickerBox == null || !pubTickerRunning) return;
        float prog = (SystemClock.uptimeMillis() - pubTickerT0) / (float) pubTickerDurMs;
        prog = Math.max(0f, Math.min(0.99f, prog));
        tickerArrancar(++pubTickerGen, prog, 150);
    }

    private Typeface fuenteDe(String f) {
        if (f == null) return Typeface.SANS_SERIF;
        try {
            switch (f.toLowerCase().trim()) {
                case "montserrat": return ResourcesCompat.getFont(this, R.font.montserrat);
                case "poppins": return ResourcesCompat.getFont(this, R.font.poppins);
                case "inter": return ResourcesCompat.getFont(this, R.font.inter);
                case "bebasneue": return ResourcesCompat.getFont(this, R.font.bebasneue);
                default: return Typeface.SANS_SERIF;
            }
        } catch (Exception e) { return Typeface.SANS_SERIF; }
    }

    private void mostrarTickerImpl(final String texto, final String badge, final int velocidad,
                                   final String colorBg, final String colorAc, final int tamPx, final String fuente) {
        runOnUiThread(() -> {
            if (pubTickerBox == null || pubTickerTxt == null) return;
            tickerDetener(false);
            final int gen = pubTickerGen;
            pubTickerTxt.setText((badge != null && !badge.isEmpty()) ? (badge + "  " + texto) : String.valueOf(texto));
            int tam = Math.max(8, Math.min(72, tamPx));
            pubTickerTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, tam);
            pubTickerTxt.setTypeface(fuenteDe(fuente));
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pubTickerBox.getLayoutParams();
            int altura = Math.max(dp(32), dp(tam + 10));
            if (lp.height != altura) { lp.height = altura; pubTickerBox.setLayoutParams(lp); }
            pubTickerBox.setBackgroundColor(parsearColor(colorBg, 0x88000000));
            pubTickerTxt.setTextColor(parsearColor(colorAc, 0xFFFFFFFF));
            pubTickerDurMs = Math.max(1, velocidad) * 1000;
            tickerArrancar(gen, 0f, 0);
        });
    }

    // =====================================================================
    //  ACTUALIZACIONES
    // =====================================================================
    private void checkForUpdates() {
        if (!hayInternet()) return;
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(VERSION_URL).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("X-GTV-Origin", SELLO);
                if (conn.getResponseCode() != 200) return;
                JSONObject json = new JSONObject(leer(conn.getInputStream(), false));
                int remote = json.optInt("versionCode", 0);
                String apkUrl = json.optString("apkUrl", "");
                if (remote > getCurrentVersionCode() && !apkUrl.isEmpty()) runOnUiThread(() -> mostrarDialogoUpdate(remote, apkUrl));
            } catch (Exception ignored) {}
        }).start();
    }

    private String leer(InputStream is, boolean saltos) throws Exception {
        BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) { sb.append(line); if (saltos) sb.append("\n"); }
        br.close();
        return sb.toString();
    }

    private boolean hayInternet() {
        try {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkInfo ni = cm.getActiveNetworkInfo();
            return ni != null && ni.isConnected();
        } catch (Exception e) { return false; }
    }

    @SuppressWarnings("deprecation")
    private int getCurrentVersionCode() {
        try { return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode; }
        catch (Exception e) { return 0; }
    }

    private void mostrarDialogoUpdate(int remoteVersionCode, String apkUrl) {
        SharedPreferences up = getSharedPreferences(UPDATE_PREFS, MODE_PRIVATE);
        final String key = UPDATE_TRIES_PREFIX + remoteVersionCode;
        int skips = up.getInt(key, 0);
        boolean obligatorio = skips >= MAX_SKIPS;
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_update, null);
        TextView dialogTitle = dialogView.findViewById(R.id.dialogTitle);
        TextView dialogSubtitle = dialogView.findViewById(R.id.dialogSubtitle);
        TextView dialogVersionActual = dialogView.findViewById(R.id.dialogVersionActual);
        TextView dialogVersionNueva = dialogView.findViewById(R.id.dialogVersionNueva);
        TextView dialogMensaje = dialogView.findViewById(R.id.dialogMensaje);
        Button btnActualizar = dialogView.findViewById(R.id.dialogBtnActualizar);
        Button btnMasTarde = dialogView.findViewById(R.id.dialogBtnMasTarde);
        if (obligatorio) {
            dialogTitle.setText("⚠️ Actualización obligatoria");
            dialogSubtitle.setText("Es necesario actualizar GTV Play R");
            dialogMensaje.setText("Es necesario actualizar para seguir usando la app.");
        } else {
            dialogTitle.setText("🎉 Nueva versión disponible");
            dialogSubtitle.setText("Actualización de GTV Play R");
            dialogMensaje.setText("Podés actualizar ahora o más tarde.\nTe quedan " + (MAX_SKIPS - skips) + " oportunidades.");
        }
        dialogVersionActual.setText("Versión actual:  v" + getCurrentVersionCode());
        dialogVersionNueva.setText("Nueva versión:  v" + remoteVersionCode);
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setView(dialogView);
        builder.setCancelable(!obligatorio);
        AlertDialog dialog = builder.create();
        if (dialog.getWindow() != null) dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);
        btnActualizar.setOnClickListener(v -> { dialog.dismiss(); descargarEInstalar(apkUrl); });
        if (obligatorio) btnMasTarde.setVisibility(View.GONE);
        else btnMasTarde.setOnClickListener(v -> { up.edit().putInt(key, up.getInt(key, 0) + 1).apply(); dialog.dismiss(); });
        dialog.show();
        if (dialog.getWindow() != null) {
            int w = (int) (getResources().getDisplayMetrics().widthPixels * 0.90);
            dialog.getWindow().setLayout(w, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        btnActualizar.post(() -> { btnActualizar.requestFocus(); btnActualizar.setFocusable(true); btnActualizar.setFocusableInTouchMode(true); });
    }

    @SuppressWarnings("deprecation")
    private void descargarEInstalar(String apkUrl) {
        final ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Descargando actualización");
        progress.setMessage("Descargando... 0%");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setCancelable(false);
        progress.setMax(100);
        progress.show();
        new Thread(() -> {
            try {
                File apkFile = new File(getCacheDir(), "update.apk");
                if (apkFile.exists()) apkFile.delete();
                HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.setRequestProperty("X-GTV-Origin", SELLO);
                conn.connect();
                int fileLength = conn.getContentLength();
                InputStream is = conn.getInputStream();
                FileOutputStream fos = new FileOutputStream(apkFile);
                byte[] buffer = new byte[8192];
                long total = 0;
                int count;
                while ((count = is.read(buffer)) != -1) {
                    total += count;
                    if (fileLength > 0) {
                        final int pct = (int) (total * 100 / fileLength);
                        runOnUiThread(() -> { progress.setMessage("Descargando... " + pct + "%"); progress.setProgress(pct); });
                    }
                    fos.write(buffer, 0, count);
                }
                fos.flush(); fos.close(); is.close();
                runOnUiThread(() -> { progress.dismiss(); instalarApk(apkFile); });
            } catch (Exception e) {
                runOnUiThread(() -> { progress.dismiss(); Toast.makeText(MainActivity.this, "Error al descargar: " + e.getMessage(), Toast.LENGTH_LONG).show(); });
            }
        }).start();
    }

    private void instalarApk(File apkFile) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            Uri apkUri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apkFile);
            intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
            startActivity(intent);
        } catch (Exception e) {
            Toast.makeText(this, "Error al abrir instalador: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // =====================================================================
    //  ANDROID TV: WATCH NEXT + DEEP LINK
    // =====================================================================
    private boolean esTV() { return getPackageManager().hasSystemFeature("android.software.leanback"); }

    private void inicializarWatchNext() {
        if (!esTV()) return;
        try { watchNextChannelId = obtenerOCrearCanalWatchNext(); } catch (Exception ignored) {}
    }

    private long obtenerOCrearCanalWatchNext() {
        try {
            Cursor cursor = getContentResolver().query(
                TvContractCompat.Channels.CONTENT_URI,
                new String[]{TvContractCompat.Channels._ID, TvContractCompat.Channels.COLUMN_DISPLAY_NAME},
                null, null, null);
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    if (WATCH_NEXT_CHANNEL_NAME.equals(cursor.getString(1))) {
                        long id = cursor.getLong(0);
                        cursor.close();
                        return id;
                    }
                }
                cursor.close();
            }
            android.content.ContentValues values = new android.content.ContentValues();
            values.put(TvContractCompat.Channels.COLUMN_DISPLAY_NAME, WATCH_NEXT_CHANNEL_NAME);
            values.put(TvContractCompat.Channels.COLUMN_DESCRIPTION, "Últimos canales que viste en GTV Play R");
            values.put(TvContractCompat.Channels.COLUMN_TYPE, TvContractCompat.Channels.TYPE_PREVIEW);
            values.put(TvContractCompat.Channels.COLUMN_BROWSABLE, 0);
            values.put(TvContractCompat.Channels.COLUMN_SEARCHABLE, 0);
            values.put(TvContractCompat.Channels.COLUMN_APP_LINK_INTENT_URI, "gtvplayr://play?url=");
            Uri channelUri = getContentResolver().insert(TvContractCompat.Channels.CONTENT_URI, values);
            if (channelUri == null) return -1;
            long channelId = ContentUris.parseId(channelUri);
            try { TvContractCompat.requestChannelBrowsable(this, channelId); } catch (Exception ignored) {}
            return channelId;
        } catch (Exception e) { return -1; }
    }

    private void agregarAlWatchNext(Canal canal) {
        if (!esTV() || watchNextChannelId == -1 || canal == null || canal.url == null) return;
        try {
            String intentUri = "gtvplayr://play?url=" + Uri.encode(canal.url)
                + "&nombre=" + Uri.encode(canal.nombre != null ? canal.nombre : "")
                + "&logo=" + Uri.encode(canal.logo != null ? canal.logo : "");
            WatchNextProgram.Builder b = new WatchNextProgram.Builder();
            b.setType(TvContractCompat.WatchNextPrograms.TYPE_CLIP);
            b.setWatchNextType(TvContractCompat.WatchNextPrograms.WATCH_NEXT_TYPE_CONTINUE);
            b.setLastEngagementTimeUtcMillis(System.currentTimeMillis());
            b.setTitle(canal.nombre != null ? canal.nombre : "Canal");
            b.setDescription("GTV Play R");
            b.setIntentUri(Uri.parse(intentUri));
            if (canal.logo != null && !canal.logo.isEmpty()) b.setPosterArtUri(Uri.parse(canal.logo));
            b.setInternalProviderId(canal.url);
            try {
                getContentResolver().delete(TvContractCompat.WatchNextPrograms.CONTENT_URI,
                    TvContractCompat.WatchNextPrograms.COLUMN_INTERNAL_PROVIDER_ID + "=?", new String[]{canal.url});
            } catch (Exception ignored) {}
            getContentResolver().insert(TvContractCompat.WatchNextPrograms.CONTENT_URI, b.build().toContentValues());
        } catch (Exception ignored) {}
    }

    private void actualizarWatchNext() {
        if (!esTV() || canales.isEmpty() || indiceActual < 0 || indiceActual >= canales.size()) return;
        Canal c = canales.get(indiceActual);
        if (c == null) return;
        historialCanales.remove(c.url);
        historialCanales.add(0, c.url);
        while (historialCanales.size() > MAX_HISTORIAL) historialCanales.remove(historialCanales.size() - 1);
        agregarAlWatchNext(c);
    }

    private void manejarIntentEntrante(Intent intent) {
        if (intent == null || intent.getData() == null) return;
        Uri data = intent.getData();
        if (!"gtvplayr".equals(data.getScheme())) return;
        String url = data.getQueryParameter("url");
        if (url == null || url.isEmpty()) return;
        irACanalPorUrl(url, 0);
    }

    /** Espera a que la lista esté cargada (hasta ~12 s) y salta al canal. */
    private void irACanalPorUrl(final String url, final int intento) {
        int idx = -1;
        for (int i = 0; i < canales.size(); i++) if (canales.get(i).url.equals(url)) { idx = i; break; }
        if (idx >= 0) { indiceActual = idx; zapPend = idx; handler.post(zapRun); }
        else if (intento < 12) handler.postDelayed(() -> irACanalPorUrl(url, intento + 1), 1000);
    }

    // =====================================================================
    //  LISTAS
    // =====================================================================
    private void refrescarListaRemota() {
        final int miToken = ++listaToken;
        new Thread(() -> {
            SharedPreferences prefs = getSharedPreferences(LISTAS_PREFS, MODE_PRIVATE);
            boolean ultimaFueMaestra = prefs.getString("ultima_lista_maestra", "false").equals("true");
            String listaUrl = null;
            boolean validarConWorker = ultimaFueMaestra;

            if (!validarConWorker) {
                try {
                    JSONArray listas = new JSONArray(prefs.getString(LISTAS_KEY, "[]"));
                    if (listas.length() > 0) {
                        String ultimaNombre = prefs.getString(ULTIMA_LISTA_KEY, null);
                        JSONObject elegida = null;
                        if (ultimaNombre != null) {
                            for (int i = 0; i < listas.length(); i++) {
                                if (listas.getJSONObject(i).optString("nombre").equals(ultimaNombre)) { elegida = listas.getJSONObject(i); break; }
                            }
                        }
                        if (elegida == null) elegida = listas.getJSONObject(0);
                        listaUrl = elegida.optString("url", "");
                    }
                } catch (Exception ignored) {}
            }

            if (validarConWorker || listaUrl == null || listaUrl.isEmpty()) {
                try {
                    HttpURLConnection connVal = (HttpURLConnection) new URL(VALIDAR_URL).openConnection();
                    connVal.setRequestMethod("POST");
                    connVal.setConnectTimeout(10000);
                    connVal.setReadTimeout(10000);
                    connVal.setDoOutput(true);
                    connVal.setRequestProperty("Content-Type", "application/json");
                    connVal.setRequestProperty("X-GTV-Origin", SELLO);
                    JSONObject body = new JSONObject();
                    body.put("deviceId", generarDeviceId());
                    body.put("auto", true);
                    OutputStream os = connVal.getOutputStream();
                    os.write(body.toString().getBytes("UTF-8"));
                    os.close();
                    int code = connVal.getResponseCode();
                    JSONObject json = new JSONObject(leer(code == 200 ? connVal.getInputStream() : connVal.getErrorStream(), false));
                    if (!json.optString("error", "").isEmpty()) {
                        if (miToken == listaToken) runOnUiThread(() -> {
                            prefs.edit().clear().apply();
                            mostrarErrorLista("Acceso denegado. La clave ha cambiado. Ingresá una nueva lista.");
                            if (myWebView != null)
                                myWebView.evaluateJavascript("javascript:window.mostrarPantallaIngresoLista&&window.mostrarPantallaIngresoLista();", null);
                        });
                        return;
                    }
                    listaUrl = json.optString("url", "");
                    if (listaUrl.startsWith("/")) listaUrl = "https://gtv-portero.abrel03.workers.dev" + listaUrl;
                    prefs.edit().putString("ultima_lista_maestra", "true").apply();
                } catch (Exception e) {
                    if (miToken == listaToken) runOnUiThread(() -> mostrarErrorLista("Sin conexión. Verificá tu internet."));
                    return;
                }
            }

            if (listaUrl == null || listaUrl.isEmpty()) {
                if (miToken == listaToken) runOnUiThread(() -> mostrarErrorLista("No tenés lista. Cargala desde el menú."));
                return;
            }

            try {
                HttpURLConnection connList = (HttpURLConnection) new URL(listaUrl).openConnection();
                connList.setRequestMethod("GET");
                connList.setConnectTimeout(15000);
                connList.setReadTimeout(20000);
                connList.setRequestProperty("X-GTV-Origin", SELLO);
                connList.setRequestProperty("User-Agent", UA);
                if (connList.getResponseCode() != 200) {
                    if (miToken == listaToken) runOnUiThread(() -> mostrarErrorLista("Error al descargar la lista."));
                    return;
                }
                final String contenidoNuevo = leer(connList.getInputStream(), true);
                final ArrayList<Canal> listaNueva = parsearM3u(contenidoNuevo);
                if (listaNueva.isEmpty()) {
                    if (miToken == listaToken) runOnUiThread(() -> mostrarErrorLista("La lista está vacía."));
                    return;
                }
                runOnUiThread(() -> {
                    if (miToken != listaToken) return;
                    canales.clear();
                    canales.addAll(listaNueva);
                    indiceActual = 0;
                    listaLegada = contenidoNuevo;
                    enviarListaAlHtmlConReintentos(contenidoNuevo, 0);
                    Log.d(TAG, "lista fresca (" + listaNueva.size() + " canales)");
                });
            } catch (Exception e) {
                if (miToken == listaToken) runOnUiThread(() -> mostrarErrorLista("Sin conexión. Verificá tu internet."));
            }
        }).start();
    }

    private void mostrarErrorLista(String msg) {
        if (myWebView != null && webViewListo) {
            String m = msg.replace("\\", "\\\\").replace("'", "\\'").replace("\n", " ");
            myWebView.evaluateJavascript(
                "javascript:(function(){try{var d=document.getElementById('list');"
              + "if(d)d.innerHTML='<div class=\"empty\"><div class=\"icon\">⚠️</div><div class=\"title\">Sin lista</div><div class=\"subtitle\">"
              + m + "</div><button onclick=\"location.reload()\">🔄 Reintentar</button></div>';}catch(e){}})();", null);
        }
    }

    private void enviarListaAlHtmlConReintentos(final String contenido, final int intento) {
        if (myWebView == null || intento > 30) return;
        myWebView.evaluateJavascript(
            "(function(){try{return typeof window.gtvSetCanales==='function';}catch(e){return false;}})()",
            value -> {
                if ("true".equals(value)) enviarListaAlHtml(contenido);
                else handler.postDelayed(() -> enviarListaAlHtmlConReintentos(contenido, intento + 1), 300);
            });
    }

    private void enviarListaAlHtml(String contenidoM3U) {
        try {
            JSONArray arr = new JSONArray();
            for (Canal c : canales) {
                JSONObject o = new JSONObject();
                o.put("name", c.nombre);
                o.put("nombre", c.nombre);
                o.put("url", c.url);
                o.put("logo", c.logo);
                o.put("referer", c.referer);
                o.put("gain", c.gain);
                o.put("oculto", c.oculto);
                if (c.motor != null) o.put("motor", c.motor);
                if (c.esPeliculas) o.put("esPeliculas", true);
                if (c.urlPeliculasM3U != null) o.put("urlPeliculasM3U", c.urlPeliculasM3U);
                arr.put(o);
            }
            final String json = arr.toString();
            runOnUiThread(() -> {
                if (myWebView != null && webViewListo) {
                    try { myWebView.evaluateJavascript("window.gtvSetCanales&&window.gtvSetCanales(" + JSONObject.quote(json) + ");", null); } catch (Exception ignored) {}
                }
            });
        } catch (Exception ignored) {}
    }

    private void guardarNuevaLista(String nombre, String urlOriginal) {
        try {
            SharedPreferences prefs = getSharedPreferences(LISTAS_PREFS, MODE_PRIVATE);
            JSONArray listas = new JSONArray(prefs.getString(LISTAS_KEY, "[]"));
            JSONArray nuevas = new JSONArray();
            for (int i = 0; i < listas.length(); i++) {
                JSONObject obj = listas.getJSONObject(i);
                if (!obj.optString("nombre").equals(nombre)) nuevas.put(obj);
            }
            JSONObject nueva = new JSONObject();
            nueva.put("nombre", nombre);
            nueva.put("url", urlOriginal);
            nueva.put("fecha", System.currentTimeMillis());
            nuevas.put(nueva);
            prefs.edit().putString(LISTAS_KEY, nuevas.toString()).putString(ULTIMA_LISTA_KEY, nombre).commit();
        } catch (Exception e) { Log.e(TAG, "Error guardando lista: " + e.getMessage()); }
    }

    private String derivarNombreDeUrl(String url) {
        try {
            String host = new URL(url).getHost();
            if (host == null || host.isEmpty()) return "Lista externa";
            return host.replace("www.", "");
        } catch (Exception e) { return "Lista externa"; }
    }

    private void registrarListaEnWorker(String url, String nombre) {
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL("https://gtv-portero.abrel03.workers.dev/api/reproductor/registrar-lista").openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(10000);
                conn.setReadTimeout(10000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("X-GTV-Origin", SELLO);
                JSONObject body = new JSONObject();
                body.put("deviceId", generarDeviceId());
                body.put("url", url);
                body.put("nombre", nombre);
                OutputStream os = conn.getOutputStream();
                os.write(body.toString().getBytes("UTF-8"));
                os.close();
                conn.getResponseCode();
                conn.disconnect();
            } catch (Exception e) { Log.e(TAG, "Error registrando lista: " + e.getMessage()); }
        }).start();
    }

    private void eliminarListaGuardada(String nombre) {
        try {
            SharedPreferences prefs = getSharedPreferences(LISTAS_PREFS, MODE_PRIVATE);
            JSONArray listas = new JSONArray(prefs.getString(LISTAS_KEY, "[]"));
            JSONArray nuevas = new JSONArray();
            for (int i = 0; i < listas.length(); i++) {
                JSONObject obj = listas.getJSONObject(i);
                if (!obj.optString("nombre").equals(nombre)) nuevas.put(obj);
            }
            SharedPreferences.Editor ed = prefs.edit().putString(LISTAS_KEY, nuevas.toString());
            if (prefs.getString(ULTIMA_LISTA_KEY, "").equals(nombre)) {
                if (nuevas.length() > 0) ed.putString(ULTIMA_LISTA_KEY, nuevas.getJSONObject(0).optString("nombre"));
                else ed.remove(ULTIMA_LISTA_KEY);
            }
            ed.commit();
        } catch (Exception e) { Log.e(TAG, "Error eliminando lista: " + e.getMessage()); }
    }

    private String listarListasJSON() {
        try {
            JSONArray listas = new JSONArray(getSharedPreferences(LISTAS_PREFS, MODE_PRIVATE).getString(LISTAS_KEY, "[]"));
            JSONArray out = new JSONArray();
            for (int i = 0; i < listas.length(); i++) {
                JSONObject obj = listas.getJSONObject(i), item = new JSONObject();
                item.put("nombre", obj.optString("nombre"));
                item.put("url", obj.optString("url"));
                item.put("fecha", obj.optLong("fecha", 0));
                item.put("canales", "—");
                out.put(item);
            }
            return out.toString();
        } catch (Exception e) { return "[]"; }
    }

    private void usarListaGuardada(String nombre) {
        try {
            SharedPreferences prefs = getSharedPreferences(LISTAS_PREFS, MODE_PRIVATE);
            JSONArray listas = new JSONArray(prefs.getString(LISTAS_KEY, "[]"));
            for (int i = 0; i < listas.length(); i++) {
                JSONObject obj = listas.getJSONObject(i);
                if (obj.optString("nombre").equals(nombre)) {
                    if (obj.optString("url", "").isEmpty()) { Toast.makeText(this, "La lista no tiene URL guardada", Toast.LENGTH_SHORT).show(); return; }
                    prefs.edit().putString(ULTIMA_LISTA_KEY, nombre).putString("ultima_lista_maestra", "false").commit();
                    refrescarListaRemota();
                    Toast.makeText(this, "Actualizando lista...", Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Toast.makeText(this, "Lista no encontrada", Toast.LENGTH_SHORT).show();
        } catch (Exception e) { Log.e(TAG, "Error usando lista: " + e.getMessage()); }
    }

    private String generarDeviceId() {
        if (deviceIdCache != null) return deviceIdCache;
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        String guardado = prefs.getString("device_id_guardado", null);
        if (guardado != null && guardado.startsWith("GTV-R-") && guardado.length() == 10) { deviceIdCache = guardado; return deviceIdCache; }

        String androidId = null;
        try { androidId = Settings.Secure.getString(getContentResolver(), Settings.Secure.ANDROID_ID); } catch (Exception ignored) {}
        if (androidId == null || androidId.isEmpty()) androidId = "GTVR_" + Build.MANUFACTURER + "_" + Build.MODEL;

        final String ALFABETO = "123456789ABCDEFGHIJKLMNPQRSTUVWXYZ";
        long hash = 0;
        for (int i = 0; i < androidId.length(); i++) hash = (hash * 31 + androidId.charAt(i)) & 0xFFFFFFFFL;
        hash = hash ^ (hash >> 16);
        hash = (hash * 0x45d9f3bL) & 0xFFFFFFFFL;

        StringBuilder sb = new StringBuilder("GTV-R-");
        long h = hash;
        for (int i = 0; i < 6; i++) {
            sb.append(ALFABETO.charAt((int) (h % ALFABETO.length())));
            h = h / ALFABETO.length();
            h = h ^ (h >> 3);
        }
        deviceIdCache = sb.toString();
        prefs.edit().putString("device_id_guardado", deviceIdCache).apply();
        return deviceIdCache;
    }

    private void validarYcargar(final String texto) {
        @SuppressWarnings("deprecation") final ProgressDialog progress = new ProgressDialog(this);
        progress.setMessage("Validando...");
        progress.setCancelable(false);
        progress.show();
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(VALIDAR_URL).openConnection();
                conn.setRequestMethod("POST");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(15000);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json");
                conn.setRequestProperty("X-GTV-Origin", SELLO);
                JSONObject body = new JSONObject();
                body.put("texto", texto);
                body.put("deviceId", generarDeviceId());
                OutputStream os = conn.getOutputStream();
                os.write(body.toString().getBytes("UTF-8"));
                os.close();
                int code = conn.getResponseCode();
                JSONObject json = new JSONObject(leer(code == 200 ? conn.getInputStream() : conn.getErrorStream(), false));
                String error = json.optString("error", "");
                if (!error.isEmpty()) {
                    runOnUiThread(() -> {
                        progress.dismiss();
                        Toast.makeText(this, error.equals("clave_invalida") ? "Palabra clave incorrecta"
                            : error.equals("licencia_requerida") ? "Necesitás una licencia activa" : "Error: " + error, Toast.LENGTH_LONG).show();
                    });
                    return;
                }
                String listaUrl = json.optString("url", "");
                if (listaUrl.isEmpty()) { runOnUiThread(() -> { progress.dismiss(); Toast.makeText(this, "Respuesta inválida", Toast.LENGTH_SHORT).show(); }); return; }
                if (listaUrl.startsWith("/")) listaUrl = "https://gtv-portero.abrel03.workers.dev" + listaUrl;
                cargarLista(listaUrl, progress);
            } catch (Exception e) {
                runOnUiThread(() -> { progress.dismiss(); Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show(); });
            }
        }).start();
    }

    @SuppressWarnings("deprecation")
    private void cargarLista(final String listaUrl, final ProgressDialog progress) {
        new Thread(() -> {
            try {
                HttpURLConnection conn = (HttpURLConnection) new URL(listaUrl).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(20000);
                conn.setReadTimeout(30000);
                conn.setRequestProperty("X-GTV-Origin", SELLO);
                conn.setRequestProperty("User-Agent", UA);
                int code = conn.getResponseCode();
                if (code != 200) {
                    runOnUiThread(() -> { progress.dismiss(); Toast.makeText(this, "Error al descargar lista (HTTP " + code + ")", Toast.LENGTH_LONG).show(); });
                    return;
                }
                final String contenido = leer(conn.getInputStream(), true);
                final ArrayList<Canal> lista = parsearM3u(contenido);
                runOnUiThread(() -> {
                    progress.dismiss();
                    if (lista.isEmpty()) { Toast.makeText(this, "La lista está vacía o no es válida", Toast.LENGTH_LONG).show(); return; }
                    canales.clear();
                    canales.addAll(lista);
                    indiceActual = 0;
                    listaLegada = contenido;
                    enviarListaAlHtmlConReintentos(contenido, 0);
                    boolean maestra = listaUrl.contains("/api/m3u") || listaUrl.contains("gtv-portero.abrel03.workers.dev");
                    if (!maestra) {
                        String nombre = derivarNombreDeUrl(listaUrl);
                        guardarNuevaLista(nombre, listaUrl);
                        registrarListaEnWorker(listaUrl, nombre);
                        getSharedPreferences(LISTAS_PREFS, MODE_PRIVATE).edit().putString("ultima_lista_maestra", "false").apply();
                    } else {
                        getSharedPreferences(LISTAS_PREFS, MODE_PRIVATE).edit()
                            .putString("ultima_lista_maestra", "true")
                            .putString(ULTIMA_LISTA_KEY, "Lista maestra").apply();
                    }
                    Toast.makeText(this, "Lista cargada: " + lista.size() + " canales", Toast.LENGTH_SHORT).show();
                });
            } catch (Exception e) {
                runOnUiThread(() -> { progress.dismiss(); Toast.makeText(this, "Error: " + e.getMessage(), Toast.LENGTH_LONG).show(); });
            }
        }).start();
    }

    private ArrayList<Canal> parsearM3u(String texto) {
        ArrayList<Canal> out = new ArrayList<>();
        Pattern pLogo = Pattern.compile("tvg-logo\\s*=\\s*\"([^\"]*)\"");
        Pattern pRef = Pattern.compile("tvg-referer\\s*=\\s*\"([^\"]*)\"");
        Pattern pGain = Pattern.compile("tvg-gain\\s*=\\s*\"([^\"]*)\"");
        Pattern pMotor = Pattern.compile("tvg-player\\s*=\\s*\"([^\"]*)\"");
        Pattern pPeli = Pattern.compile("peliculas|videoteca|peplis|/api/m3u-peliculas");
        String nombre = "", logo = "", referer = "", motor = null, urlPeli = null;
        float gain = 1.0f;
        boolean esPeliculas = false;
        for (String l0 : texto.split("\\r?\\n")) {
            String l = l0.trim();
            if (l.isEmpty() || l.equals("#EXTM3U") || l.startsWith("#EXTVLCOPT")) continue;
            if (l.startsWith("#EXTINF")) {
                nombre = "Canal " + (out.size() + 1);
                logo = ""; referer = ""; gain = 1.0f; esPeliculas = false; urlPeli = null; motor = null;
                Matcher m = pLogo.matcher(l);
                if (m.find()) logo = m.group(1);
                m = pRef.matcher(l);
                if (m.find()) referer = m.group(1).trim();
                m = pGain.matcher(l);
                if (m.find()) { try { float gv = Float.parseFloat(m.group(1)); if (gv > 0 && gv <= 2f) gain = gv; } catch (Exception ignored) {} }
                m = pMotor.matcher(l);
                if (m.find()) { String mv = m.group(1).trim().toLowerCase(); if (mv.equals("mpv") || mv.equals("exo")) motor = mv; }
                int c = l.lastIndexOf(',');
                if (c != -1 && c < l.length() - 1) {
                    String n = l.substring(c + 1).trim().replaceAll("^[\"']|[\"']$", "");
                    if (!n.isEmpty()) nombre = n;
                }
                String up = nombre.toUpperCase();
                if (up.contains("PELÍCULAS") || up.contains("PELICULAS") || up.contains("VIDEOTECA") || up.contains("PELIS")) esPeliculas = true;
                continue;
            }
            if (l.startsWith("http://") || l.startsWith("https://")) {
                if (esPeliculas) urlPeli = l;
                if (pPeli.matcher(l).find()) { esPeliculas = true; urlPeli = l; }
                Canal c = new Canal(l, nombre, logo, referer, gain);
                c.esPeliculas = esPeliculas;
                c.urlPeliculasM3U = urlPeli;
                c.motor = motor;
                out.add(c);
                nombre = ""; logo = ""; referer = ""; gain = 1.0f; esPeliculas = false; urlPeli = null; motor = null;
            }
        }
        return out;
    }

    // =====================================================================
    //  PUENTE JS  (window.AndroidPlayer)
    // =====================================================================
    public class WebAppInterface {
        @JavascriptInterface public String getDeviceId() { return generarDeviceId(); }
        @JavascriptInterface public String getDeviceIdParaWorker() { return generarDeviceId(); }

        // ---- MENÚ DE MOTOR ----
        /** Devuelve "e_plus" | "eme_plus" (lo que espera el menú del index). */
        @JavascriptInterface public String getMotor() { return motorPreferido(); }

        /** Texto con lo que MPV vio del audio del último canal (para soporte). */
        @JavascriptInterface public String getDiagAudio() { return ultimoDiagAudio; }

        /** Guarda la preferencia. Se aplica desde el próximo canal que se abra. */
        @JavascriptInterface public void setMotor(String m) {
            if (m == null) return;
            m = m.toLowerCase().trim();
            if (m.equals("mpv")) m = "eme_plus";
            else if (m.equals("exo") || m.equals("auto")) m = "e_plus";
            if (!m.equals("e_plus") && !m.equals("eme_plus")) return;
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_MOTOR, m).apply();
        }

        /** El index avisa si lo que se va a reproducir es una película/serie (sin zapping de canales). */
        @JavascriptInterface public void setModoPeliculas(final boolean modo, final boolean hayCaps, final String etiqueta) {
            runOnUiThread(() -> {
                modoPelis = modo;
                pelisConCaps = modo && hayCaps;
                pelisEtiqueta = etiqueta == null ? "" : etiqueta;
            });
        }

        /** Baja un texto (M3U de películas) sin CORS. Solo manda el sello al Worker propio. */
        @JavascriptInterface public String getTextoNativo(String urlStr) {
            if (urlStr == null || !(urlStr.startsWith("http://") || urlStr.startsWith("https://"))) return "";
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(urlStr).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setRequestProperty("User-Agent", UA);
                if (urlStr.startsWith("https://gtv-portero.abrel03.workers.dev")) conn.setRequestProperty("X-GTV-Origin", SELLO);
                if (conn.getResponseCode() != 200) return "";
                return leer(conn.getInputStream(), true);
            } catch (Exception e) {
                return "";
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        // ---- BUSCADOR POR VOZ ----
        @JavascriptInterface public boolean vozDisponible() { return voz != null && voz.soportada(); }
        /** El index manda acá lo que viene del Worker: publicidad que tapa el canal, logo y mensaje sin emisión. */
        @JavascriptInterface public void setExtrasReproductor(final String json) { runOnUiThread(() -> guardarExtras(json)); }
        @JavascriptInterface public void setAvisoVencimiento(final String json) {
            runOnUiThread(() -> {
                try { avisoCfg = (json == null || json.isEmpty()) ? null : new JSONObject(json); }
                catch (Exception e) { avisoCfg = null; }
                publiPrecargar();
            });
        }
        @JavascriptInterface public void setEstadoLicencia(final String estado, final String hastaMs) {
            runOnUiThread(() -> {
                licEstado = estado == null ? "" : estado.trim();
                try { licHasta = Long.parseLong(hastaMs); } catch (Exception e) { licHasta = 0; }
            });
        }
        @JavascriptInterface public void iniciarVoz() { runOnUiThread(() -> { if (voz != null) voz.iniciar(); }); }
        @JavascriptInterface public void detenerVoz() { runOnUiThread(() -> { if (voz != null) voz.detener(); }); }

        @JavascriptInterface public String getConfigNativa() { return getJson(CONFIG_URL, 12000, true); }
        @JavascriptInterface public String getEstadoCanalesNativo() { return getJson(ESTADO_URL, 8000, false); }

        private String getJson(String base, int timeout, boolean noCache) {
            HttpURLConnection conn = null;
            try {
                conn = (HttpURLConnection) new URL(base + "?t=" + System.currentTimeMillis()).openConnection();
                conn.setRequestMethod("GET");
                conn.setConnectTimeout(timeout);
                conn.setReadTimeout(timeout);
                conn.setRequestProperty("X-GTV-Origin", SELLO);
                if (noCache) conn.setRequestProperty("Cache-Control", "no-cache");
                if (conn.getResponseCode() != 200) return "";
                return leer(conn.getInputStream(), false);
            } catch (Exception e) {
                return "";
            } finally {
                if (conn != null) conn.disconnect();
            }
        }

        @JavascriptInterface public void setLista(final String json) {
            runOnUiThread(() -> {
                try {
                    JSONArray arr = new JSONArray(json);
                    ArrayList<Canal> nueva = new ArrayList<>();
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        float gain = (float) o.optDouble("gain", 1.0);
                        if (gain <= 0f || gain > 2f) gain = 1.0f;
                        Canal c = new Canal(o.getString("url"), o.optString("nombre", o.optString("name", "Canal " + (i + 1))),
                            o.optString("logo", ""), o.optString("referer", ""), gain, o.optBoolean("oculto", false));
                        c.esPeliculas = o.optBoolean("esPeliculas", false);
                        c.urlPeliculasM3U = o.isNull("urlPeliculasM3U") ? null : o.optString("urlPeliculasM3U", null);
                        String mv = o.optString("motor", "");
                        c.motor = (mv.equals("mpv") || mv.equals("exo")) ? mv : null;
                        nueva.add(c);
                    }
                    canales.clear();
                    canales.addAll(nueva);
                } catch (Exception e) { Log.e(TAG, "setLista error: " + e.getMessage()); }
            });
        }

        @JavascriptInterface public void sincronizarIndice(final int i) { runOnUiThread(() -> indiceActual = i); }

        @JavascriptInterface public void detener() { runOnUiThread(MainActivity.this::apagarTodo); }

        @JavascriptInterface public void reproducir(String url, String nombre, String numero, String logo, String referer, float gainArg) {
            final float gain = (gainArg > 0f && gainArg <= 2f) ? gainArg : 1.0f;
            final String ref = (referer != null) ? referer : "";
            runOnUiThread(() -> {
                int idx = -1;
                for (int i = 0; i < canales.size(); i++) if (canales.get(i).url.equals(url)) { idx = i; break; }
                if (idx >= 0) {
                    indiceActual = idx;
                    zapPend = idx;
                    handler.post(zapRun);
                } else {
                    MainActivity.this.reproducirCanal(new Canal(url, nombre, logo, ref, gain));
                }
            });
        }
        @JavascriptInterface public void reproducir(String url, String nombre, String numero, String logo, String referer) { reproducir(url, nombre, numero, logo, referer, 1.0f); }
        @JavascriptInterface public void reproducir(String url, String nombre, String numero, String logo) { reproducir(url, nombre, numero, logo, "", 1.0f); }

        @JavascriptInterface public void reproducirCanal(int idx) {
            runOnUiThread(() -> {
                if (idx < 0 || idx >= canales.size()) return;
                indiceActual = idx;
                zapPend = idx;
                handler.post(zapRun);
            });
        }

        @JavascriptInterface public boolean esExoPlayer(String url) { return tipoDe(url) == Tipo.DIRECTO; }
        @JavascriptInterface public boolean estaEnExo() { return motorActivo == Motor.EXO || motorActivo == Motor.MPV; }

        @JavascriptInterface public void cargarListaDesdeHtml(final String texto) { runOnUiThread(() -> validarYcargar(texto)); }
        @JavascriptInterface public String listarListas() { return listarListasJSON(); }
        @JavascriptInterface public void usarLista(final String nombre) { runOnUiThread(() -> usarListaGuardada(nombre)); }
        @JavascriptInterface public void eliminarLista(final String nombre) {
            runOnUiThread(() -> { eliminarListaGuardada(nombre); Toast.makeText(MainActivity.this, "Lista eliminada", Toast.LENGTH_SHORT).show(); });
        }

        @JavascriptInterface public void mostrarWebView() {
            runOnUiThread(() -> {
                tickerDetener(true);
                handler.removeCallbacks(zapRun);
                zapPend = -1;
                apagarTodo();
                playerContainer.setVisibility(View.GONE);
                myWebView.setVisibility(View.VISIBLE);
                myWebView.onResume();
                myWebView.resumeTimers();
                ocultarControlesNativos();
            });
        }

        @JavascriptInterface public void cerrarPlayer() { runOnUiThread(MainActivity.this::cerrarReproductor); }
        @JavascriptInterface public void salirApp() { runOnUiThread(() -> finishAndRemoveTask()); }

        @JavascriptInterface public void mostrarTicker(final String texto, final String badge, final int velocidad, final String colorBg, final String colorAc) {
            mostrarTickerImpl(texto, badge, velocidad, colorBg, colorAc, 14, "arial");
        }
        @JavascriptInterface public void mostrarTickerConTamano(final String texto, final String badge, final int velocidad, final String colorBg, final String colorAc, final int tamPx) {
            mostrarTickerImpl(texto, badge, velocidad, colorBg, colorAc, tamPx, "arial");
        }
        @JavascriptInterface public void mostrarTickerConFuente(final String texto, final String badge, final int velocidad, final String colorBg, final String colorAc, final int tamPx, final String fuente) {
            mostrarTickerImpl(texto, badge, velocidad, colorBg, colorAc, tamPx, fuente);
        }
        @JavascriptInterface public void ocultarTicker() { runOnUiThread(() -> tickerDetener(true)); }

        @JavascriptInterface public void mostrarModalPublicidad(final String url, final boolean esVideo, final int duracionSeg) {
            runOnUiThread(() -> {
                if (pubModal == null) return;
                if (pubModalVid != null) { try { pubModalVid.stopPlayback(); pubModalVid.setVideoURI(null); } catch (Exception ignored) {} }
                if (pubModalClose != null) pubHandler.removeCallbacks(pubModalClose);
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) pubModal.getLayoutParams();
                lp.width = dp(180); lp.height = dp(180);
                pubModal.setLayoutParams(lp);
                pubModal.setVisibility(View.VISIBLE);
                final String finJs = "window.gtv&&window.gtv.onModalTerminado&&window.gtv.onModalTerminado();";
                if (esVideo) {
                    pubModalImg.setVisibility(View.GONE);
                    pubModalVid.setVisibility(View.VISIBLE);
                    try {
                        pubModalVid.setVideoURI(Uri.parse(url));
                        pubModalVid.setOnPreparedListener(mp -> {
                            try { mp.setLooping(false); mp.setVolume(0f, 0f); } catch (Exception ignored) {}
                            try { pubModalVid.start(); } catch (Exception ignored) {}
                        });
                    } catch (Exception e) { pubModal.setVisibility(View.GONE); avisarAlWebView(finJs); return; }
                } else {
                    pubModalVid.setVisibility(View.GONE);
                    pubModalImg.setVisibility(View.VISIBLE);
                    try { Glide.with(MainActivity.this).load(url).override(dp(180), dp(180)).centerCrop().dontAnimate().into(pubModalImg); }
                    catch (Exception e) { pubModal.setVisibility(View.GONE); avisarAlWebView(finJs); return; }
                }
                pubModalClose = () -> {
                    if (pubModal != null) pubModal.setVisibility(View.GONE);
                    if (pubModalVid != null) { try { pubModalVid.stopPlayback(); pubModalVid.setVideoURI(null); } catch (Exception ignored) {} }
                    avisarAlWebView(finJs);
                };
                pubHandler.postDelayed(pubModalClose, Math.max(2, duracionSeg) * 1000L);
            });
        }

        @JavascriptInterface public void ocultarPublicidad() {
            runOnUiThread(() -> {
                tickerDetener(true);
                if (pubModal != null) pubModal.setVisibility(View.GONE);
                if (pubModalClose != null) pubHandler.removeCallbacks(pubModalClose);
            });
        }
    }

    // =====================================================================
    //  BARRAS DEL SISTEMA
    // =====================================================================
    @SuppressLint("WrongConstant")
    private void ocultarBarrasSistema() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().setDecorFitsSystemWindows(false);
            WindowInsetsController c = getWindow().getInsetsController();
            if (c != null) {
                c.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                c.setSystemBarsBehavior(WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
}
