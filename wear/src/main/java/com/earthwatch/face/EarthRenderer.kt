package com.earthwatch.face

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.util.Log
import android.content.SharedPreferences
import android.graphics.*
import android.graphics.Paint.Align
import android.os.BatteryManager
import android.view.SurfaceHolder
import androidx.wear.watchface.*
import androidx.wear.watchface.complications.data.*
import androidx.wear.watchface.style.CurrentUserStyleRepository
import androidx.wear.watchface.style.UserStyle
import androidx.wear.watchface.style.UserStyleSetting
import androidx.wear.watchface.style.WatchFaceLayer
import java.io.PrintWriter
import java.time.*
import java.util.*
import kotlin.math.*

private data class Palette(
    val time: Int,
    val hand: Int,
    val second: Int,
    val date: Int,
    val lunar: Int,
    val gz: Int,
    val rim: Int,
    val arcs: List<Int>,
)

private val PALETTES = listOf(
    // 0: 默认多彩 — warm premium tones
    Palette(0xFFF5F9FF.toInt(), 0xFFF0F4FF.toInt(), 0xFFFF6B6B.toInt(), 0xFFCAD8F0.toInt(),
        0xFFA0B8D8.toInt(), 0xFF768DB0.toInt(), 0xFF4A90D9.toInt(),
        listOf(0xFFFF9800.toInt(), 0xFF00BFA5.toInt(), 0xFFE85D75.toInt(), 0xFF5B8DEF.toInt())),
    // 1: 冰蓝 — refined ice tones
    Palette(0xFFE8F4FD.toInt(), 0xFFD6ECFA.toInt(), 0xFF64B5F6.toInt(), 0xFFB3D9F2.toInt(),
        0xFF80B9E0.toInt(), 0xFF5A9BC8.toInt(), 0xFF0277BD.toInt(),
        listOf(0xFF4FC3F7.toInt(), 0xFF29B6F6.toInt(), 0xFF03A9F4.toInt(), 0xFF039BE5.toInt())),
    // 2: 纯白 — warm editorial white
    Palette(0xFFFCFAF7.toInt(), 0xFFF5F0EB.toInt(), 0xFFBCAAA4.toInt(), 0xFFF0EBE3.toInt(),
        0xFFDDD3C7.toInt(), 0xFFC4B6A6.toInt(), 0xFFA09080.toInt(),
        listOf(0xFFF5F0EB.toInt(), 0xFFEDE4D9.toInt(), 0xFFE0D4C5.toInt(), 0xFFD4C4B0.toInt())),
    // 3: 烈焰 — intense fire
    Palette(0xFFFFECE8.toInt(), 0xFFFFD4C0.toInt(), 0xFFFF5252.toInt(), 0xFFFFAB91.toInt(),
        0xFFFF8A65.toInt(), 0xFFFF6E40.toInt(), 0xFFD50000.toInt(),
        listOf(0xFFFF7043.toInt(), 0xFFE53935.toInt(), 0xFFD50000.toInt(), 0xFFBF360C.toInt())),
    // 4: 森绿 — deep forest
    Palette(0xFFE8F0E0.toInt(), 0xFFD4E0C8.toInt(), 0xFF81C784.toInt(), 0xFFB8D0A8.toInt(),
        0xFF8DB580.toInt(), 0xFF609A60.toInt(), 0xFF2E7D32.toInt(),
        listOf(0xFF66BB6A.toInt(), 0xFF43A047.toInt(), 0xFF388E3C.toInt(), 0xFF2E7D32.toInt())),
)

/** [arcIndex] → position (slotId), angle range, default data-source id */
private data class ArcSlot(val slotId: Int, val startAngle: Float, val endAngle: Float)

private val ARC_SLOTS = listOf(
    ArcSlot(0, 185f, 265f),   // top-left
    ArcSlot(1, 275f, 355f),   // top-right
    ArcSlot(2, 95f, 175f),    // bottom-left
    ArcSlot(3, 5f, 85f),      // bottom-right
)

class EarthAssets : Renderer.SharedAssets {
    override fun onDestroy() {}
}

class EarthRenderer(
    surfaceHolder: SurfaceHolder,
    private val curStyleRepo: CurrentUserStyleRepository,
    watchState: WatchState,
    interactiveDrawModeUpdateDelayMillis: Long,
    private val context: Context,
    private val complicationSlotsManager: ComplicationSlotsManager
) : Renderer.CanvasRenderer2<EarthAssets>(
    surfaceHolder, curStyleRepo, watchState,
    CanvasType.SOFTWARE, interactiveDrawModeUpdateDelayMillis, true
) {
    private val sunCalc = SunCalculator()
    private val lunarCalc = LunarCalendar()
    private val earthGles = EarthGles()
    private val notifProvider = NotificationCountProvider(context)
    private val wfState = watchState

    private var dayTex: Bitmap? = null
    private var dayTexLoaded = false
    private var nightTex: Bitmap? = null
    private var nightTexLoaded = false
    private fun ensureTextures() {
        if (!dayTexLoaded) {
            try { dayTex = BitmapFactory.decodeStream(context.assets.open("textures/earth_day.jpg")) }
            catch (e: Exception) { Log.w("EarthRenderer", "Failed to load day texture", e) }
            dayTexLoaded = true
        }
        if (!nightTexLoaded) {
            try { nightTex = BitmapFactory.decodeStream(context.assets.open("textures/earth_night.png")) }
            catch (e: Exception) { Log.w("EarthRenderer", "Failed to load night texture", e) }
            nightTexLoaded = true
        }
    }
    private var cloudInited = false
    private val cloudTex by lazy {
        try {
            val b = BitmapFactory.decodeStream(context.assets.open("textures/earth_cloud.png"))
            cloudTexW = b.width
            cloudShaderPaint.shader = BitmapShader(b, Shader.TileMode.REPEAT, Shader.TileMode.CLAMP)
            cloudInited = true
            b
        } catch (e: Exception) {
            Log.w("EarthRenderer", "Failed to load cloud texture", e)
            cloudTexW = 0
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        }
    }

    private var lastAng = -999f
    private var lastRy = -999f

    private var earthBmp: Bitmap? = null
    private var bmpSize = 0
    private var wasInteractive = false
    private var isAnimating = false
    private var wakeTime = 0L
    private val ANIM_MS = 1500L
    private var slowRotMs = 0L
    private val cloudShaderPaint = Paint().apply { isAntiAlias = true }
    private val cloudMatrix = Matrix()
    private var cloudTexW = 0
    private val cloudNightPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cachedNightGradient: LinearGradient? = null
    private var lastNightAng = Float.NaN
    private val GL_SCALE = 1.00f
    private var lastBatteryMs = 0L
    private val BATTERY_READ_MS = 120000L

    fun requestSpin() {
        // Only in tap-animation mode — slow-rotation mode ignores taps, earth rotates continuously
        if (animMode == 0) {
            isAnimating = true
            wakeTime = System.currentTimeMillis()
            lastRy = -999f
        }
    }
    private val CHINA_RY = 380f

    private var batteryPct = 0
    private var isCharging = false
    private var batteryIsLow = false
    private fun readBattery() {
        val bm = context.getSystemService(Context.BATTERY_SERVICE) as BatteryManager
        batteryPct = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        try {
            val filter = IntentFilter(Intent.ACTION_BATTERY_CHANGED)
            val intent = if (android.os.Build.VERSION.SDK_INT >= 33)
                context.registerReceiver(null, filter, Context.RECEIVER_NOT_EXPORTED)
            else
                context.registerReceiver(null, filter)
            isCharging = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0)?.let { it != 0 } ?: false
            batteryIsLow = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, 100)?.let { it <= 15 } ?: false
        } catch (_: Exception) { /* non-critical */ }
    }

    private val configPrefs: SharedPreferences =
        context.getSharedPreferences("earth_watch_config", Context.MODE_PRIVATE)

    init {
        migrateArcDefaults()
    }

    private fun migrateArcDefaults() {
        val version = configPrefs.getInt("config_version", 0)
        if (version >= 7) return
        // Write all setting defaults to SharedPreferences on first launch so
        // the SharedPreferences-first prefOrStyle path always has values.
        val edit = configPrefs.edit()
        if (version < 1) {
            // First-ever install — seed with defaults
            edit.putString("accent_color", "0")
            edit.putString("show_lunar", "0")
            edit.putString("show_sensors", "0")
            edit.putString("arc_tl", "0")
            edit.putString("arc_tr", "6")
            edit.putString("arc_bl", "9")
            edit.putString("arc_br", "8")
        }
        // Always ensure font_style has a default (new field in v6)
        if (!configPrefs.contains("font_style")) {
            edit.putString("font_style", "0")
        }
        if (!configPrefs.contains("show_clouds")) {
            edit.putString("show_clouds", "0")
        }
        if (!configPrefs.contains("animation_mode")) {
            edit.putString("animation_mode", "0")
        }
        edit.putInt("config_version", 7)
        edit.apply()
        Log.i("EarthRenderer", "Migrated preferences to v7")
    }

    private fun syncStyleToPrefs(style: UserStyle) {
        val settings = listOf(
            EarthWatchFaceService.ACCENT_COLOR to "accent_color",
            EarthWatchFaceService.SHOW_LUNAR to "show_lunar",
            EarthWatchFaceService.SHOW_SENSORS to "show_sensors",
            EarthWatchFaceService.ARC_TOPLEFT to "arc_tl",
            EarthWatchFaceService.ARC_TOPRIGHT to "arc_tr",
            EarthWatchFaceService.ARC_BOTLEFT to "arc_bl",
            EarthWatchFaceService.ARC_BOTRIGHT to "arc_br",
            EarthWatchFaceService.FONT_STYLE to "font_style",
        )
        val edit = configPrefs.edit()
        for ((setting, key) in settings) {
            val opt = style[setting]
            if (opt != null) {
                edit.putString(key, EarthWatchFaceService.optionId(opt).toString())
            }
        }
        edit.apply()
    }

    // ── Style state (cached per frame) ──
    private val STYLE_SETTINGS = listOf(
        EarthWatchFaceService.ACCENT_COLOR,
        EarthWatchFaceService.SHOW_LUNAR,
        EarthWatchFaceService.SHOW_SENSORS,
        EarthWatchFaceService.ARC_TOPLEFT,
        EarthWatchFaceService.ARC_TOPRIGHT,
        EarthWatchFaceService.ARC_BOTLEFT,
        EarthWatchFaceService.ARC_BOTRIGHT,
        EarthWatchFaceService.FONT_STYLE,
    )
    private var lastStyleFingerprint = ""
    private var accentIdx = 0
    private var showLunar = true
    private var showSensors = true
    private var showClouds = true
    private var animMode = 0
    private val arcDataSource = IntArray(4) { 0 }
    private var lastStyleReadMs = 0L

    private fun readStyle() {
        // Throttle — SharedPreferences reads every frame are wasteful.
        // Style changes are manual (user edits settings); 500ms latency is imperceptible.
        val now = System.currentTimeMillis()
        if (now - lastStyleReadMs < 500L) return
        lastStyleReadMs = now
        val style = curStyleRepo.userStyle.value
        val fp = computeFingerprint(style)
        if (fp != lastStyleFingerprint) {
            lastStyleFingerprint = fp
            syncStyleToPrefs(style)
        }
        accentIdx = prefGet("accent_color")
        showLunar = prefGet("show_lunar") == 0
        showSensors = prefGet("show_sensors") == 0
        arcDataSource[0] = prefGet("arc_tl")
        arcDataSource[1] = prefGet("arc_tr")
        arcDataSource[2] = prefGet("arc_bl")
        arcDataSource[3] = prefGet("arc_br")
        showClouds = prefGet("show_clouds") == 0
        animMode = prefGet("animation_mode")
        val fontStyle = prefGet("font_style")
        timeP.typeface = when (fontStyle) { 1 -> fontClassic; 2 -> fontDefault; 3 -> fontLight; else -> fontModern }
        val idx = accentIdx.coerceIn(0, PALETTES.lastIndex)
        palette = PALETTES[idx]
    }

    private val fingerprintBuilder = StringBuilder(32)

    private fun computeFingerprint(style: UserStyle): String {
        fingerprintBuilder.clear()
        for (s in STYLE_SETTINGS) {
            val opt = style[s]
            if (opt != null) fingerprintBuilder.append(opt.id.value.decodeToString())
            fingerprintBuilder.append('|')
        }
        return fingerprintBuilder.toString()
    }

    /** Read a setting value from SharedPreferences. */
    private fun prefGet(key: String): Int {
        return configPrefs.getString(key, null)?.toIntOrNull() ?: 0
    }

    private var palette = PALETTES[0]

    // ── Paints ──
    private val timeP = Paint().apply { isAntiAlias = true; textAlign = Align.CENTER; letterSpacing = 0.04f }
    // measureText cache — text widths only change when font/size changes
    private var cachedColonW = -1f; private var cachedTimeTextSize = -1f
    private var cachedHw = 0f; private var cachedMw = 0f
    private var cachedHh = ""; private var cachedMm = ""
    private val fontModern = Typeface.createFromAsset(context.assets, "fonts/DSEG7Modern-Bold.ttf")
    private val fontClassic = Typeface.createFromAsset(context.assets, "fonts/DSEG7Classic-Bold.ttf")
    private val fontDefault = Typeface.create("sans-serif", Typeface.BOLD)
    private val fontLight = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val gregP = Paint().apply { isAntiAlias = true; textAlign = Align.CENTER }
    private val lunarP = Paint().apply { isAntiAlias = true; textAlign = Align.CENTER }
    private val gzP = Paint().apply { isAntiAlias = true; textAlign = Align.CENTER }
    private val weatherFetcher = WeatherFetcher(context)
    private val senP = Paint().apply { isAntiAlias = true; textAlign = Align.CENTER; typeface = Typeface.create("sans-serif", Typeface.BOLD) }
    private val handP = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val dotP = Paint().apply { isAntiAlias = true; style = Paint.Style.FILL }
    private val arcP = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val rimP = Paint().apply { isAntiAlias = true; style = Paint.Style.STROKE }
    private val rimTickP = Paint().apply { isAntiAlias = true; strokeCap = Paint.Cap.ROUND }
    private val clipPath = Path()
    private val atmoPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var cachedAtmoBmp: Bitmap? = null
    private var cachedAtmoIr = 0f
    private var cachedAtmoOff = 0f

    private val _activeSlotIds = mutableSetOf<Int>()

    override suspend fun createSharedAssets(): EarthAssets = EarthAssets()

    override fun render(canvas: Canvas, bounds: Rect, zdt: ZonedDateTime, sharedAssets: EarthAssets) {
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val r = min(bounds.width(), bounds.height()) / 2f
        val ir = r - 12f
        val f = r / 200f
        val isInteractive = wfState.isAmbient.value == false

        if (isInteractive) {
            readStyle()
            if (System.currentTimeMillis() - lastBatteryMs > BATTERY_READ_MS) {
                readBattery()
                lastBatteryMs = System.currentTimeMillis()
            }
        }

        canvas.drawColor(if (isInteractive) 0xFF000006.toInt() else 0xFF000000.toInt())

        val sz = (min(bounds.width(), bounds.height()) * GL_SCALE).toInt().coerceAtLeast(64)

        var ry = CHINA_RY
        var ang = 0f

        if (isInteractive) {
            if (sz > 0 && sz != bmpSize) {
                ensureTextures(); bmpSize = sz
                earthGles.init(sz, dayTex, nightTex)
                earthBmp = null
            }

            if (!wasInteractive) {
                wakeTime = System.currentTimeMillis()
                isAnimating = true
            }
            wasInteractive = true

            if (isAnimating) {
                val elapsed = System.currentTimeMillis() - wakeTime
                if (elapsed < ANIM_MS) {
                    val t = elapsed.toFloat() / ANIM_MS
                    val eased = 1f - (1f - t) * (1f - t) * (1f - t)
                    ry = CHINA_RY + 720f * eased
                } else {
                    ry = CHINA_RY
                    isAnimating = false
                    if (animMode == 1) slowRotMs = System.currentTimeMillis()
                }
            } else if (animMode == 1) {
                // Mode 1 — slow rotation: 4 deg/s
                if (slowRotMs == 0L) slowRotMs = System.currentTimeMillis()
                val dt = (System.currentTimeMillis() - slowRotMs) / 1000f
                ry = CHINA_RY + (dt * 4f) % 360f
            } else {
                // Mode 0 — still at China, no slow rotation
                ry = CHINA_RY
            }

            // Sun direction with UTC+3h30m offset — visual adjustment coupled with CHINA_RY.
            // Without this offset the sun would be behind the earth when China faces the
            // viewer (all night side visible). The 3.5h shift places the terminator in
            // the visible hemisphere so the day/night boundary is visible on screen.
            // If CHINA_RY is changed, this offset must be adjusted to keep the terminator
            // in the desired position.
            val sunDir = sunCalc.sunDirection(zdt.withZoneSameInstant(ZoneOffset.UTC).plusHours(3).plusMinutes(30).toLocalDateTime())
            ang = atan2(sunDir[0].toDouble(), sunDir[2].toDouble()).toFloat()
            // Mode 1 renders every frame — earth rotates at 4°/s under near-fixed sun,
            // terminator sweeps naturally across the visible face.
            val needsRender = isAnimating || earthBmp == null ||
                (animMode == 1) ||
                abs(ang - lastAng) > 0.002f || abs(ry - lastRy) > 0.3f
            if (needsRender) {
                lastAng = ang; lastRy = ry; earthGles.render(sz, ry, sunDir)
                earthBmp = earthGles.capture(sz)
            }
        } else {
            wasInteractive = false
            // Preserve EGL context and bitmap across ambient transitions
            // so wake-up is instant — no re-init needed.
        }

        if (earthBmp != null) {
            val bmp = earthBmp!!
            val gs = ir * 1.10f / (sz / 2f)
            val ew = bmp.width * gs; val eh = bmp.height * gs
            val off = ir * 0.45f
            canvas.save()
            clipPath.reset(); clipPath.addCircle(cx, cy, ir, Path.Direction.CW); canvas.clipPath(clipPath)
            canvas.drawBitmap(bmp, null, RectF(cx - ew / 2f, cy - eh / 2f + off, cx + ew / 2f, cy + eh / 2f + off), null)
            if (showClouds) {
                drawClouds(canvas, cx, cy, ew, off, ry)
                // Night-side cloud darkening — gradient from day side (clear) to
                // night side (dark). Uses sun azimuth for direction.
                if (!lastNightAng.equals(ang)) {
                    val gdx = ir * 0.75f * cos(ang).toFloat()
                    val gdy = -ir * 0.75f * sin(ang).toFloat()
                    cachedNightGradient = LinearGradient(
                        cx + gdx, cy + off + gdy, cx - gdx, cy + off - gdy,
                        intArrayOf(0x00000000, 0x00000000, 0x60000000.toInt()),
                        floatArrayOf(0.0f, 0.60f, 1.0f),
                        Shader.TileMode.CLAMP
                    )
                    lastNightAng = ang
                }
                cloudNightPaint.shader = cachedNightGradient
                canvas.drawCircle(cx, cy + off, ir, cloudNightPaint)
            }
            canvas.restore()
            // Atmosphere glow — interactive only, pre-rendered bitmap.
            if (isInteractive) {
                if (cachedAtmoIr != ir || cachedAtmoOff != off) {
                    cachedAtmoBmp?.recycle()
                    val d = (ir * 2.4f).toInt().coerceAtLeast(64)
                    cachedAtmoBmp = Bitmap.createBitmap(d, d, Bitmap.Config.ARGB_8888)
                    val tc = Canvas(cachedAtmoBmp!!)
                    val tcx = d / 2f; val tcy = d / 2f; val tr = d / 2f
                    atmoPaint.shader = RadialGradient(
                        tcx, tcy, tr,
                        intArrayOf(
                            Color.argb(0, 50, 153, 242),
                            Color.argb(0, 50, 153, 242),
                            Color.argb(45, 50, 153, 242),
                            Color.argb(85, 50, 153, 242),
                            Color.argb(135, 50, 153, 242),
                            Color.argb(0, 50, 153, 242)
                        ),
                        floatArrayOf(0.0f, 0.76f, 0.83f, 0.88f, 0.96f, 1.0f),
                        Shader.TileMode.CLAMP
                    )
                    tc.drawCircle(tcx, tcy, tr, atmoPaint)
                    atmoPaint.shader = null
                    cachedAtmoIr = ir; cachedAtmoOff = off
                }
                cachedAtmoBmp?.let { bmp ->
                    val ar = ir * 1.20f
                    canvas.drawBitmap(bmp, null,
                        RectF(cx - ar, cy + off - ar, cx + ar, cy + off + ar), null)
                }
            }
        }
        if (isInteractive) {
            for (k in 0..2) {
                rimP.color = Color.argb((10 - k * 3),
                    Color.red(palette.rim), Color.green(palette.rim), Color.blue(palette.rim))
                rimP.strokeWidth = 2f + k * 1.5f
                canvas.drawCircle(cx, cy, ir - 2f, rimP)
            }
        } else {
            // Ambient: subtle dark ring
            rimP.color = Color.argb(30, Color.red(palette.rim), Color.green(palette.rim), Color.blue(palette.rim))
            rimP.strokeWidth = 2f
            canvas.drawCircle(cx, cy, ir - 2f, rimP)
        }

        drawRimTicks(canvas, cx, cy, ir, f, isInteractive)

        if (isInteractive) {
            _activeSlotIds.clear()
            for (slot in complicationSlotsManager.complicationSlots.values) {
                val d = slot.complicationData.value
                if (d !is EmptyComplicationData && d !is NoDataComplicationData && d !is NotConfiguredComplicationData) {
                    _activeSlotIds.add(slot.id)
                }
            }
            drawArcs(canvas, cx, cy, ir, f)
        }

        drawHands(canvas, cx, cy, ir, f, zdt, isInteractive)
        drawTime(canvas, cx, cy, ir, f, zdt, isInteractive)
        drawDate(canvas, cx, cy, ir, f, zdt, isInteractive)
        if (isInteractive) {
            if (showSensors) drawSensors(canvas, cx, cy, ir, f)
            drawComplications(canvas, cx, cy, ir, zdt)
        }

    }

    override fun renderHighlightLayer(canvas: Canvas, bounds: Rect, zdt: ZonedDateTime, sharedAssets: EarthAssets) {}

    // ── Arc data helpers ──
    /** Return (fillPct, displayText) for a data-source id. */
    private fun dataForSource(id: Int): Pair<Float, String> = when (id) {
        0 -> { // Battery
            val pct = batteryPct / 100f
            val low = if (batteryIsLow) "⚠" else ""
            val txt = if (isCharging) "${batteryPct}%⚡" else "$low${batteryPct}%"
            pct to txt
        }
        3 -> { // Weather — temperature-based fill
            val t = weatherFetcher.temperature
            val pct = if (!t.isNaN()) ((t + 5f) / 60f).coerceIn(0f, 1f) else 0f
            pct to weatherFetcher.display
        }
        4 -> { // Notification count
            notifProvider.refresh()
            val n = notifProvider.count
            val pct = (n / 10f).coerceIn(0f, 1f)
            val txt = if (n > 0) "🔔$n" else "🔔0"
            pct to txt
        }
        6 -> { // UV Index
            val uv = weatherFetcher.uvIndex
            val pct = if (uv >= 0f) (uv / 11f).coerceIn(0f, 1f) else 0f
            val txt = if (uv >= 0f) "☀${uv.toInt()}" else "UV--"
            pct to txt
        }
        8 -> { // Feels-like
            val fl = weatherFetcher.feelsLike
            val pct = if (!fl.isNaN()) ((fl + 5f) / 60f).coerceIn(0f, 1f) else 0f
            val txt = if (!fl.isNaN()) "体感${fl.toInt()}°" else "体感--"
            pct to txt
        }
        9 -> { // Precipitation probability
            val pp = weatherFetcher.precipProb
            val pct = if (pp >= 0) (pp / 100f).coerceIn(0f, 1f) else 0f
            val txt = if (pp >= 0) "🌧${pp}%" else "🌧--"
            pct to txt
        }
        else -> 0f to ""
    }

    private fun drawClouds(c: Canvas, cx: Float, cy: Float, ew: Float, off: Float, ry: Float) {
        if (!cloudInited) { cloudTex; /* trigger lazy init */ }
        if (cloudTexW <= 0) return
        val periodMs = 1000L * cloudTexW
        val phaseMs = System.currentTimeMillis() % periodMs
        val timeShift = phaseMs.toFloat() / 1000f
        val rotShift = (ry % 360f) * cloudTexW / 360f
        val shiftPx = ((timeShift * 2.5f - rotShift) % cloudTexW.toFloat() + cloudTexW) % cloudTexW
        cloudMatrix.setTranslate(shiftPx, 0f)
        cloudShaderPaint.shader?.setLocalMatrix(cloudMatrix)
        cloudShaderPaint.alpha = 150
        c.drawCircle(cx, cy + off, ew * 0.43f, cloudShaderPaint)
    }

    private fun drawArcs(c: Canvas, cx: Float, cy: Float, ir: Float, f: Float) {
        val ar = ir * 0.90f; val aw = 9f * f
        val rect = RectF(cx - ar, cy - ar, cx + ar, cy + ar)

        for ((slotIdx, slot) in ARC_SLOTS.withIndex()) {
            val ds = arcDataSource[slotIdx]
            if (ds == 99) continue
            val (pct, _) = dataForSource(ds)
            val effectivePct = if (slot.slotId in _activeSlotIds) 0f else pct
            val color = palette.arcs.getOrElse(slotIdx) { 0xFF42A5F5.toInt() }
            val sa = slot.startAngle; val ea = slot.endAngle
            // Track (background)
            arcP.strokeWidth = aw
            arcP.color = Color.argb(25, Color.red(color), Color.green(color), Color.blue(color))
            c.drawArc(rect, sa, ea - sa, false, arcP)
            // Fill (data-driven)
            if (effectivePct > 0f) {
                val fillSweep = (ea - sa) * effectivePct.coerceIn(0f, 1f)
                arcP.color = Color.argb(35, Color.red(color), Color.green(color), Color.blue(color))
                arcP.strokeWidth = aw * 2.2f
                c.drawArc(rect, sa, fillSweep, false, arcP)
                arcP.color = color; arcP.strokeWidth = aw
                c.drawArc(rect, sa, fillSweep, false, arcP)
            }
        }
    }

    private fun drawRimTicks(c: Canvas, cx: Float, cy: Float, ir: Float, f: Float, interactive: Boolean) {
        val innerR = ir - 6f * f
        val outerR = ir - 2f
        rimTickP.strokeWidth = 2.5f * f
        rimTickP.color = palette.rim
        if (interactive) {
            for (i in 0 until 12) {
                val deg = i * 30f
                val rad = Math.toRadians((deg - 90).toDouble())
                rimTickP.alpha = if (i % 3 == 0) 180 else 100
                c.drawLine(cx + innerR * cos(rad).toFloat(), cy + innerR * sin(rad).toFloat(),
                    cx + outerR * cos(rad).toFloat(), cy + outerR * sin(rad).toFloat(), rimTickP)
            }
        } else {
            // Ambient: 12 bold ticks
            rimTickP.alpha = 120
            for (i in 0 until 12) {
                val deg = i * 30f
                val rad = Math.toRadians((deg - 90).toDouble())
                rimTickP.strokeWidth = if (i % 3 == 0) 5f * f else 3f * f
                c.drawLine(cx + innerR * cos(rad).toFloat(), cy + innerR * sin(rad).toFloat(),
                    cx + outerR * cos(rad).toFloat(), cy + outerR * sin(rad).toFloat(), rimTickP)
            }
        }
    }

    private fun drawHands(c: Canvas, cx: Float, cy: Float, ir: Float, f: Float, zdt: ZonedDateTime, interactive: Boolean) {
        val h = zdt.hour % 12; val m = zdt.minute; val s = zdt.second
        val ms = zdt.nano / 1_000_000_000f

        handP.strokeWidth = 7f * f; handP.color = palette.hand
        if (interactive) handP.setShadowLayer(14f * f, 0f, 0f, Color.argb(80, Color.red(palette.hand), Color.green(palette.hand), Color.blue(palette.hand)))
        drawHand(c, cx, cy, ir * 0.45f, (h + m / 60f) * 30f)
        handP.clearShadowLayer()

        handP.strokeWidth = 5f * f
        if (interactive) handP.setShadowLayer(14f * f, 0f, 0f, Color.argb(80, Color.red(palette.hand), Color.green(palette.hand), Color.blue(palette.hand)))
        drawHand(c, cx, cy, ir * 0.68f, (m + s / 60f + ms / 60f) * 6f)
        handP.clearShadowLayer()

        if (interactive) {
            handP.strokeWidth = 3.5f * f; handP.color = palette.second
            handP.setShadowLayer(14f * f, 0f, 0f, Color.argb(80, Color.red(palette.second), Color.green(palette.second), Color.blue(palette.second)))
            drawHand(c, cx, cy, ir * 0.78f, (s + ms) * 6f)
            handP.clearShadowLayer()
            dotP.setShadowLayer(10f * f, 0f, 0f, 0x66FF4500.toInt())
            dotP.color = 0xFFFF4500.toInt()
            c.drawCircle(cx, cy, 5f * f, dotP)
            dotP.clearShadowLayer()
        } else {
            // Ambient: dim center dot, no shadow
            dotP.color = Color.argb(120, Color.red(palette.hand), Color.green(palette.hand), Color.blue(palette.hand))
            c.drawCircle(cx, cy, 4f * f, dotP)
        }
    }

    private fun drawHand(c: Canvas, cx: Float, cy: Float, len: Float, deg: Float) {
        val a = Math.toRadians((deg - 90).toDouble())
        c.drawLine(cx, cy, cx + len * cos(a).toFloat(), cy + len * sin(a).toFloat(), handP)
    }

    private fun drawTime(c: Canvas, cx: Float, cy: Float, ir: Float, f: Float, zdt: ZonedDateTime, interactive: Boolean) {
        val hh = String.format(Locale.US, "%02d", zdt.hour)
        val mm = String.format(Locale.US, "%02d", zdt.minute)
        timeP.textSize = ir * 0.32f
        val baseY = cy - ir * 0.42f
        val gap = 2f * f

        timeP.textAlign = Align.LEFT
        // Cache text widths — font metrics only change when typeface/size changes
        if (cachedColonW < 0f || cachedTimeTextSize != timeP.textSize) {
            cachedColonW = timeP.measureText(":")
            cachedTimeTextSize = timeP.textSize
        }
        if (cachedHh != hh || cachedTimeTextSize != timeP.textSize) {
            cachedHw = timeP.measureText(hh); cachedHh = hh
            cachedMw = timeP.measureText(mm); cachedMm = mm
        }
        val totalW = cachedHw + cachedColonW + cachedMw + gap * 2f
        val startX = cx - totalW / 2f

        if (interactive) {
            // Outer glow — bright blue-cyan halo, generous blur
            timeP.setShadowLayer(24f * f, 0f, 0f, 0xCC4FC3F7.toInt())
            timeP.color = 0xFFFFFFFF.toInt()
            c.drawText(hh, startX, baseY, timeP)
            c.drawText(":", startX + cachedHw + gap - 1.5f * f, baseY, timeP)
            c.drawText(mm, startX + cachedHw + cachedColonW + gap * 2f, baseY, timeP)
            timeP.clearShadowLayer()
        }
        // Core text — sharp, with dark drop shadow for depth (interactive),
        // solid white in ambient for readability.
        timeP.color = if (interactive) palette.time else 0xFFFFFFFF.toInt()
        if (interactive) timeP.setShadowLayer(24f * f, 0f, 5f * f, 0xF5000000.toInt())
        c.drawText(hh, startX, baseY, timeP)
        c.drawText(":", startX + cachedHw + gap - 1.5f * f, baseY, timeP)
        c.drawText(mm, startX + cachedHw + cachedColonW + gap * 2f, baseY, timeP)
        timeP.clearShadowLayer()
    }

    private fun drawDate(c: Canvas, cx: Float, cy: Float, ir: Float, f: Float, zdt: ZonedDateTime, interactive: Boolean) {
        val greg = "${zdt.monthValue}月${zdt.dayOfMonth}日 ${dow(zdt.dayOfWeek)}"
        val by = cy + ir * 0.40f
        gregP.color = if (interactive) palette.date else 0xFFFFFFFF.toInt()
        gregP.textSize = ir * 0.13f
        if (interactive) gregP.setShadowLayer(10f * f, 0f, 3f * f, 0x99000000.toInt())
        c.drawText(greg, cx, by, gregP); gregP.clearShadowLayer()

        if (showLunar && interactive) {
            val lunar = lunarCalc.toLunar(zdt.toLocalDate())
            val gz = lunarCalc.toGanzhi(zdt.toLocalDate())
            lunarP.color = palette.lunar
            lunarP.textSize = ir * 0.11f; lunarP.setShadowLayer(7f * f, 0f, 2f * f, 0x8C000000.toInt())
            c.drawText(lunar, cx, by + ir * 0.16f, lunarP); lunarP.clearShadowLayer()
            gzP.color = palette.gz
            gzP.textSize = ir * 0.085f; gzP.setShadowLayer(5f * f, 0f, 1f * f, 0x80000000.toInt())
            c.drawText(gz, cx, by + ir * 0.24f, gzP); gzP.clearShadowLayer()
        }
    }

    /** Draw sensor text in each corner based on arc data source, only when slot is unused. */
    private fun drawSensors(c: Canvas, cx: Float, cy: Float, ir: Float, f: Float) {
        senP.textSize = ir * 0.095f
        senP.setShadowLayer(6f * f, 0f, 1f * f, 0x80000000.toInt())

        for ((slotIdx, slot) in ARC_SLOTS.withIndex()) {
            val ds = arcDataSource[slotIdx]
            if (ds == 99) continue  // 关闭
            if (slot.slotId in _activeSlotIds) continue  // complication overrides

            val (_, txt) = dataForSource(ds)
            val color = palette.arcs.getOrElse(slotIdx) { 0xFF42A5F5.toInt() }
            senP.color = color

            val xOff: Float; val yOff: Float
            when (slotIdx) {
                0 -> { xOff = -ir * 0.60f; yOff = -ir * 0.28f }
                1 -> { xOff =  ir * 0.60f; yOff = -ir * 0.28f }
                2 -> { xOff = -ir * 0.60f; yOff =  ir * 0.35f }
                else -> { xOff =  ir * 0.60f; yOff =  ir * 0.35f }
            }
            c.drawText(txt, cx + xOff, cy + yOff, senP)
        }
        senP.clearShadowLayer()
    }

    // ── Complication drawing ──

    private fun drawComplications(c: Canvas, cx: Float, cy: Float, ir: Float, zdt: ZonedDateTime) {
        val rp = RenderParameters(
            drawMode = DrawMode.INTERACTIVE,
            watchFaceLayers = setOf(WatchFaceLayer.COMPLICATIONS)
        )

        for (slot in complicationSlotsManager.complicationSlots.values) {
            val data = slot.complicationData.value
            if (data is EmptyComplicationData || data is NoDataComplicationData || data is NotConfiguredComplicationData) continue

            val slotBounds = computeSlotPixelBounds(slot.id, cx, cy, ir)
            if (slotBounds.isEmpty) continue

            slot.renderer.render(c, slotBounds, zdt, rp, slot.id)
        }
    }

    private fun computeSlotPixelBounds(slotId: Int, cx: Float, cy: Float, ir: Float): Rect {
        val (xOff, yOff) = when (slotId) {
            0 -> -ir * 0.60f to -ir * 0.28f
            1 ->  ir * 0.60f to -ir * 0.28f
            2 -> -ir * 0.60f to  ir * 0.35f
            3 ->  ir * 0.60f to  ir * 0.35f
            else -> return Rect()
        }
        val hw = (ir * 0.14f).toInt().coerceIn(40, 80)
        val hh = (ir * 0.06f).toInt().coerceIn(18, 30)
        val x = (cx + xOff).toInt()
        val y = (cy + yOff).toInt()
        return Rect(x - hw, y - hh, x + hw, y + hh)
    }

    private fun dow(d: DayOfWeek) = when (d) {
        DayOfWeek.MONDAY -> "周一"; DayOfWeek.TUESDAY -> "周二"
        DayOfWeek.WEDNESDAY -> "周三"; DayOfWeek.THURSDAY -> "周四"
        DayOfWeek.FRIDAY -> "周五"; DayOfWeek.SATURDAY -> "周六"
        DayOfWeek.SUNDAY -> "周日"
    }

    override fun onDump(writer: PrintWriter) {
        writer.println("Earth Live — state dump")
        writer.println("  accent=$accentIdx lunar=$showLunar sensors=$showSensors clouds=$showClouds")
        writer.println("  arcs=${arcDataSource.contentToString()} battery=$batteryPct% chg=$isCharging")
        writer.println("  GL bmpSize=$bmpSize earthBmp=${earthBmp != null} isInteractive=${wfState.isAmbient.value == false}")
    }
    override fun onDestroy() {
        earthGles.release(); earthBmp?.recycle(); cachedAtmoBmp?.recycle()
        cloudShaderPaint.shader = null
        if (cloudInited) cloudTex.recycle()
        if (dayTexLoaded) dayTex?.recycle()
        if (nightTexLoaded) nightTex?.recycle()
    }
}
