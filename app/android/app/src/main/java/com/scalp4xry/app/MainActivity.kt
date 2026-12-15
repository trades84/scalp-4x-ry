package com.scalp4xry.app

import android.os.Bundle
import android.graphics.BitmapFactory
import android.app.Activity
import android.view.MotionEvent
import android.view.View
import android.content.Intent
import android.provider.Settings
import android.net.Uri
import org.mozilla.geckoview.GeckoRuntime
import org.mozilla.geckoview.GeckoSession
import org.mozilla.geckoview.GeckoView
import org.mozilla.geckoview.GeckoResult
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.ShowChart
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.key
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

private val Canvas = Color(0xFF0B1020)
private val Panel = Color(0xFF151D31)
private val Muted = Color(0xFF91A0B8)
private val Accent = Color(0xFF63D6B0)
private val Blue = Color(0xFF78A9FF)
private val Orange = Color(0xFFFFC078)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { ScalpApp() }
    }
}

@Composable
private fun ScalpApp() {
    var selected by remember { mutableIntStateOf(0) }
    var browserNavigationVisible by remember { mutableStateOf(false) }
    val view = LocalView.current
    val activity = view.context as? Activity
    // Screen-capture guard: only analyze frames while the internal Stockity browser tab is visible.
    SideEffect {
        view.context.getSharedPreferences("visual_reader", android.content.Context.MODE_PRIVATE)
            .edit().putBoolean("stockity_browser_visible", selected == 1).apply()
    }

    // Stockity uses the entire display. Restore normal system bars on other tabs.
    SideEffect {
        activity?.window?.decorView?.systemUiVisibility =
            if (selected == 1) {
                // Keep Android status bar visible; hide only the system navigation bar
                // as before. Do not draw Stockity underneath the top status bar.
                (View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
            } else {
                View.SYSTEM_UI_FLAG_VISIBLE
            }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Canvas, surface = Panel, primary = Accent,
        secondary = Blue, onBackground = Color.White, onSurface = Color.White
    )) {
        Surface(modifier = Modifier.fillMaxSize(), color = Canvas) {
            Box(modifier = Modifier.fillMaxSize()) {
                // Keep BrowserScreen composed for the lifetime of the app. Hiding it
                // visually instead of removing it preserves the same GeckoSession,
                // page state, chart position and active login while switching tabs.
                BrowserScreen(
                    modifier = Modifier
                        .fillMaxSize()
                        // Android 15 edge-to-edge: reserve only the top status-bar inset.
                        // Keep the existing bottom layout/navigation behavior unchanged.
                        .statusBarsPadding()
                        .graphicsLayer { alpha = if (selected == 1) 1f else 0f },
                    onToggleNavigation = { browserNavigationVisible = !browserNavigationVisible }
                )

                if (selected == 1) {
                    if (browserNavigationVisible) {
                        AppNavigationBar(
                            selected = selected,
                            onSelect = {
                                selected = it
                                browserNavigationVisible = false
                            },
                            modifier = Modifier.align(Alignment.BottomCenter)
                        )
                    }
                } else {
                    Column(modifier = Modifier.fillMaxSize()) {
                        Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                            when (selected) {
                                0 -> DashboardScreen(onOpenBrowser = {
                                    selected = 1
                                    browserNavigationVisible = false
                                }, onOpenProject = { selected = 4 })
                                2 -> SignalsScreen()
                                3 -> HistoryScreen()
                                else -> ProjectRoadmapScreen(onOpenBrowser = {
                                    selected = 1
                                    browserNavigationVisible = false
                                })
                            }
                        }
                        AppNavigationBar(
                            selected = selected,
                            onSelect = {
                                selected = it
                                browserNavigationVisible = false
                            },
                            modifier = Modifier
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun AppNavigationBar(
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val items = listOf(
        Triple("Dashboard", Icons.Filled.Dashboard, 0),
        Triple("Stockity", Icons.Filled.Language, 1),
        Triple("Sinyal", Icons.Filled.ShowChart, 2),
        Triple("Riwayat", Icons.Filled.History, 3),
        Triple("Proyek", Icons.Filled.FolderOpen, 4)
    )

    NavigationBar(
        modifier = modifier,
        containerColor = Panel.copy(alpha = 0.98f),
        contentColor = Accent
    ) {
        items.forEach { (label, image, index) ->
            val active = selected == index
            val tint by animateColorAsState(
                targetValue = if (active) Accent else Muted,
                animationSpec = tween(durationMillis = 220),
                label = "navigationIconTint"
            )
            NavigationBarItem(
                selected = active,
                onClick = { onSelect(index) },
                icon = {
                    Icon(
                        imageVector = image,
                        contentDescription = label,
                        tint = tint,
                        modifier = Modifier.size(24.dp)
                    )
                },
                label = {
                    Text(
                        label,
                        color = if (active) Color.White else Muted,
                        fontSize = 11.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium
                    )
                },
                alwaysShowLabel = true
            )
        }
    }
}

private const val STOCKITY_ENTRY_URL = "https://stockity-mr.com/auth?invite_code=8a7c5dcebfbb153fe2789f292b8dccd1#SignUp"

/**
 * GeckoRuntime is process-scoped. Reuse GeckoView's default runtime so returning
 * to the Browser tab does not attempt to initialize a second engine.
 */
@Composable
private fun BrowserScreen(modifier: Modifier = Modifier, onToggleNavigation: () -> Unit) {
    val context = LocalContext.current
    val browserPrefs = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences("scalp_browser_state", android.content.Context.MODE_PRIVATE)
    }
    val savedUrl = remember(browserPrefs) {
        browserPrefs.getString("last_stockity_url", STOCKITY_ENTRY_URL)
            ?.takeIf { it.startsWith("https://") } ?: STOCKITY_ENTRY_URL
    }
    var pageUrl by remember { mutableStateOf(savedUrl) }
    var popupSession by remember { mutableStateOf<GeckoSession?>(null) }
    var rootSession: GeckoSession? = null
    val runtime = remember(context.applicationContext) {
        GeckoRuntime.getDefault(context.applicationContext)
    }

    // OAuth providers commonly open a separate window for consent and callback.
    // Keep that window inside this app and retain its session until it is closed.
    fun configureNavigation(owner: GeckoSession) {
        owner.setNavigationDelegate(object : GeckoSession.NavigationDelegate {
            override fun onLocationChange(
                session: GeckoSession,
                url: String?,
                perms: List<GeckoSession.PermissionDelegate.ContentPermission>,
                hasUserGesture: Boolean
            ) {
                if (url != null) {
                    pageUrl = url
                    if (session === rootSession && url.startsWith("https://")) {
                        browserPrefs.edit().putString("last_stockity_url", url).apply()
                    }
                }
            }

            override fun onNewSession(session: GeckoSession, uri: String): GeckoResult<GeckoSession> {
                val child = GeckoSession()
                child.setContentDelegate(object : GeckoSession.ContentDelegate {})
                configureNavigation(child)
                popupSession = child
                return GeckoResult.fromValue(child)
            }
        })
    }

    val session = remember(runtime) {
        GeckoSession().apply {
            setContentDelegate(object : GeckoSession.ContentDelegate {})
            open(runtime)
            loadUri(savedUrl)
        }.also { rootSession = it }
    }
    val geckoView = remember(context) {
        GeckoView(context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            var downX = 0f
            var downY = 0f
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                    }
                    MotionEvent.ACTION_UP -> {
                        val tap = event.eventTime - event.downTime < 350L &&
                            kotlin.math.abs(event.x - downX) < 18f &&
                            kotlin.math.abs(event.y - downY) < 18f
                        // Keep the lower trading controls (amount, expiry, BUY/SELL)
                        // untouched. Taps in the chart/work area toggle the app bar.
                        if (tap && event.y < view.height * 0.70f) onToggleNavigation()
                    }
                }
                false // Never consume: GeckoView still receives every touch.
            }
        }
    }

    DisposableEffect(session, geckoView) {
        configureNavigation(session)
        geckoView.setSession(session)
        onDispose {
            geckoView.releaseSession()
            session.close()
            popupSession?.close()
            popupSession = null
        }
    }

    AndroidView(
        factory = { geckoView },
        modifier = modifier.background(Canvas),
        update = { view ->
            if (view.session !== session) {
                view.releaseSession()
                view.setSession(session)
            }
        }
    )

    popupSession?.let { child ->
        Dialog(
            onDismissRequest = {
                child.close()
                popupSession = null
            },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false
            )
        ) {
            Column(Modifier.fillMaxSize().background(Canvas)) {
                Row(
                    Modifier.fillMaxWidth().background(Panel).padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Login aman • jendela autentikasi", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    TextButtonBrowser("Tutup", enabled = true) {
                        child.close()
                        popupSession = null
                    }
                }
                key(child) {
                    val popupView = remember(child) {
                        GeckoView(context).apply {
                            isFocusable = true
                            isFocusableInTouchMode = true
                            setSession(child)
                        }
                    }
                    DisposableEffect(child, popupView) {
                        onDispose { popupView.releaseSession() }
                    }
                    AndroidView(factory = { popupView }, modifier = Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun TextButtonBrowser(label: String, enabled: Boolean, onClick: () -> Unit) {
    androidx.compose.material3.TextButton(onClick = onClick, enabled = enabled) {
        Text(label, color = if (enabled) Accent else Muted, fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun Header() {
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 22.dp)) {
        Text("SCALP 4X RY", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
        Text("M1 SCALPING SYSTEM", color = Muted, fontSize = 11.sp, letterSpacing = 2.sp)
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("●", color = Orange, fontSize = 10.sp)
            Text("DATA MARKET BELUM TERHUBUNG", color = Orange, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun DashboardScreen(onOpenBrowser: () -> Unit, onOpenProject: () -> Unit) {
    val context = LocalContext.current
    var diagnosticBitmap by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    var diagnosticStatus by remember { mutableStateOf("Belum ada frame diagnostik. Jalankan Screen Capture pada chart Stockity.") }
    fun loadDiagnostic() {
        val prefs = context.getSharedPreferences("visual_reader", android.content.Context.MODE_PRIVATE)
        val path = prefs.getString("diagnostic_saved_path", null)
            ?: prefs.getString("visual_diagnostic_image", "") ?: ""
        val bitmap = if (path.isNotBlank()) BitmapFactory.decodeFile(path) else null
        diagnosticBitmap = bitmap?.asImageBitmap()
        val received = prefs.getLong("frame_received_ms", 0L)
        val saved = prefs.getLong("diagnostic_saved_ms", 0L)
        val frameSize = prefs.getString("frame_size", "belum tersedia") ?: "belum tersedia"
        val processing = prefs.getString("processing_status", "Belum ada proses") ?: "Belum ada proses"
        val failure = prefs.getString("last_failure_reason", "") ?: ""
        val candidates = prefs.getInt("detected_candle_candidates", 0)
        val count = prefs.getInt("analyzed_frames", 0)
        val savedPath = prefs.getString("diagnostic_saved_path", "") ?: ""
        diagnosticStatus = buildString {
            append(if (bitmap != null) "GAMBAR DIAGNOSTIK TERBACA" else "GAMBAR DIAGNOSTIK BELUM TERSEDIA")
            append("\\nTahap: ").append(processing)
            append("\\nFrame diterima: ").append(if (received > 0L) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(received)) else "belum ada")
            append(" • ukuran: ").append(frameSize)
            append("\\nFrame dianalisis: ").append(count).append(" • kandidat candle: ").append(candidates)
            append("\\nTersimpan: ").append(if (saved > 0L) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(saved)) else "belum")
            append("\\nLokasi: ").append(if (savedPath.isNotBlank()) savedPath else "belum ada")
            if (failure.isNotBlank()) append("\\nPENYEBAB: ").append(failure)
            if (path.isNotBlank() && bitmap == null) append("\\nPENYEBAB: file tercatat tetapi tidak dapat dibaca; file hilang/rusak atau akses ditolak.")
            if (bitmap != null) append("\\nCatatan: kandidat visual belum berarti OHLC valid. Wajib dibandingkan dengan crosshair Stockity.")
        }
    }
    LaunchedEffect(Unit) { loadDiagnostic() }
    Header()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PinnedRoadmapCard()
        PanelCard {
            SectionTitle("DIAGNOSTIK CANDLE VISUAL")
            Text(diagnosticStatus, color = Muted, fontSize = 11.sp)
            Button(
                onClick = {
                    val prefs = context.getSharedPreferences("visual_reader", android.content.Context.MODE_PRIVATE)
                    val status = prefs.getString("capture_status", "") ?: ""
                    if (status.contains("aktif", ignoreCase = true)) {
                        diagnosticStatus = "Screen Capture sudah aktif. Buka tab Stockity dan tampilkan chart M1."
                    } else {
                        diagnosticStatus = "Meminta izin Screen Capture dari Android..."
                        context.startActivity(Intent(context, VisualCaptureActivity::class.java))
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Canvas)
            ) {
                Text("MULAI SCREEN CAPTURE", fontWeight = FontWeight.Bold)
            }
            Text(
                "Tekan tombol ini, lalu pilih Mulai sekarang pada dialog izin Android. Pembacaan berjalan lokal selama layanan aktif.",
                color = Muted, fontSize = 10.sp
            )
            Button(onClick = { loadDiagnostic() }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Canvas)) {
                Text("MUAT FRAME DETEKSI TERBARU", fontWeight = FontWeight.Bold)
            }
            diagnosticBitmap?.let { image ->
                Image(bitmap = image, contentDescription = "Frame chart dengan bounding box dan nomor candle",
                    modifier = Modifier.fillMaxWidth().height(360.dp))
            }
            Text("Kotak hijau = bullish; kotak merah = bearish; label # = nomor urut. Garis kuning menandai batas body. Gambar diagnostik tidak membuktikan OHLC atau timestamp valid.", color = Muted, fontSize = 10.sp)
        }
        UpdateCard()
        PanelCard {
            SectionTitle("AKSES CEPAT")
            Button(
                onClick = onOpenBrowser,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Canvas)
            ) { Text("BUKA BROWSER STOCKITY", fontWeight = FontWeight.Bold) }
            Button(
                onClick = onOpenProject,
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Canvas)
            ) { Text("LIHAT 10 TAHAP PEMBANGUNAN", fontWeight = FontWeight.Bold) }
        }
        Text("Dashboard difokuskan pada progres proyek dan akses browser. Detail sinyal, faktor, serta riwayat tersedia di menu masing-masing.", color = Muted, fontSize = 11.sp,
            modifier = Modifier.padding(bottom = 18.dp))
    }
}

private val roadmapStages = listOf(
    "Fondasi browser internal",
    "Navigasi dan tampilan profesional",
    "Integrasi halaman Stockity",
    "Pengelolaan sesi browser",
    "Optimasi tampilan chart",
    "Integrasi screen capture",
    "Kalibrasi visual",
    "Ekstraksi OHLC visual",
    "Validasi dan sinkronisasi M1",
    "Integrasi mesin analisis SCALP 4X RY"
)

@Composable
private fun PinnedRoadmapCard() {
    PanelCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            SectionTitle("ROADMAP BROWSER INTERNAL")
            Text("0/10 LULUS", color = Orange, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Text("Progres tetap terlihat di Dashboard. Tahap dihitung lulus setelah build dan pengujian terkait berhasil.", color = Muted, fontSize = 11.sp)
        androidx.compose.material3.LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth(), color = Accent, trackColor = Color(0xFF29354D))
        Text("Tahap 1–3: implementasi awal dalam kode; menunggu verifikasi.", color = Orange, fontSize = 10.sp)
    }
}

@Composable
private fun ProjectRoadmapScreen(onOpenBrowser: () -> Unit) {
    Header()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        PanelCard {
            SectionTitle("ROADMAP PEMBANGUNAN BROWSER INTERNAL")
            Text("10 tahap • gerbang kelulusan berurutan", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            Text("Status lulus hanya diberikan setelah kode tersedia, Android build sukses, dan pengujian tahap terkait terverifikasi. Build sukses saja tidak membuktikan validasi OHLC.", color = Muted, fontSize = 12.sp)
            Text("0/10 tahap dinyatakan lulus", color = Orange, fontSize = 13.sp, fontWeight = FontWeight.Bold)
            androidx.compose.material3.LinearProgressIndicator(progress = { 0f }, modifier = Modifier.fillMaxWidth(), color = Accent, trackColor = Color(0xFF29354D))
        }
        roadmapStages.forEachIndexed { index, stage ->
            PanelCard {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(String.format(java.util.Locale.US, "%02d", index + 1), color = Accent, fontSize = 18.sp, fontWeight = FontWeight.Black)
                    Column(Modifier.weight(1f)) {
                        Text(stage, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(if (index < 3) "Implementasi awal ada di kode; menunggu build/verifikasi." else "Belum dimulai", color = if (index < 3) Orange else Muted, fontSize = 10.sp)
                    }
                    Text("PENDING", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        Button(onClick = onOpenBrowser, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Canvas)) {
            Text("BUKA BROWSER INTERNAL", fontWeight = FontWeight.Bold)
        }
        Text("Formula, bobot, dan aturan keputusan mesin analisis tetap terkunci.", color = Muted, fontSize = 11.sp)
    }
}

@Composable
private fun UpdateCard() {
    val context = LocalContext.current
    var status by remember { mutableStateOf("Memeriksa pembaruan aplikasi…") }
    var update by remember { mutableStateOf<AppUpdater.UpdateInfo?>(null) }
    var checking by remember { mutableStateOf(false) }

    fun checkUpdates() {
        checking = true
        status = "Memeriksa versi terbaru…"
        AppUpdater.check(context) { message, info ->
            status = message
            update = info
            checking = false
        }
    }

    LaunchedEffect(Unit) { checkUpdates() }

    PanelCard {
        SectionTitle("PEMBARUAN APLIKASI")
        Text(status, color = if (update != null) Accent else Muted, fontSize = 13.sp)
        if (update != null) {
            Button(
                onClick = { AppUpdater.downloadAndInstall(context, update!!) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = Canvas)
            ) { Text("UNDUH & PASANG PEMBARUAN", fontWeight = FontWeight.Bold) }
        }
        Button(
            onClick = { checkUpdates() },
            enabled = !checking,
            modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = Blue, contentColor = Canvas)
        ) { Text(if (checking) "MEMERIKSA…" else "PERIKSA PEMBARUAN", fontWeight = FontWeight.Bold) }
        Text("Aplikasi memeriksa rilis GitHub saat Dashboard dibuka. Android tetap meminta konfirmasi pemasangan.", color = Muted, fontSize = 11.sp)
    }
}

private fun calculateAutomaticWeights(
    selected: Set<String>,
    engine: AutomaticWeightEngine
): Map<String, Int> {
    val factors = selected.mapNotNull { label -> StrategyFactor.entries.firstOrNull { it.label == label } }.toSet()
    val exact = engine.weights(factors).map { it.key.label to it.value }
    val result = exact.associate { it.first to kotlin.math.floor(it.second).toInt() }.toMutableMap()
    var remainder = 100 - result.values.sum()
    exact.sortedByDescending { it.second - kotlin.math.floor(it.second) }.forEach {
        if (remainder > 0) { result[it.first] = result.getValue(it.first) + 1; remainder-- }
    }
    return result
}

private val availableFactors = listOf(
    "Price Action",
    "Support & Resistance (SNR)",
    "Trend",
    "Momentum",
    "RSI",
    "MACD",
    "Moving Average",
    "Bollinger Bands",
    "Stochastic",
    "Volume"
)

@Composable
private fun SignalsScreen() {
    val context = LocalContext.current
    val factorPrefs = remember(context.applicationContext) {
        context.applicationContext.getSharedPreferences("scalp_factor_strategy", android.content.Context.MODE_PRIVATE)
    }
    var selectedFactors by remember {
        mutableStateOf(
            factorPrefs.getStringSet("selected_factors", null)
                ?.toSet()
                ?.intersect(availableFactors.toSet())
                ?: availableFactors.take(4).toSet()
        )
    }
    // Read the same persistent, outcome-learned factor statistics used by the
    // Accessibility market reader. Changing selection does not erase evidence.
    val automaticWeightEngine = remember(factorPrefs) { AutomaticWeightEngine().apply { restore(factorPrefs) } }
    val automaticWeights = remember(selectedFactors) {
        calculateAutomaticWeights(selectedFactors, automaticWeightEngine)
    }

    Header()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PanelCard {
            SectionTitle("PANEL SINYAL")
            Text("Belum ada sinyal yang diterima.", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("Sinyal akan ditampilkan setelah aplikasi dihubungkan ke layanan analisis dan data M1.", color = Muted, fontSize = 13.sp)
        }

        PanelCard {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                SectionTitle("PILIH FAKTOR STRATEGI")
                Text("${selectedFactors.size}/10 dipilih", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                "Pilih faktor yang ingin digunakan. Hanya faktor terpilih yang akan menjadi input strategi.",
                color = Muted,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(4.dp))
            availableFactors.forEachIndexed { index, factor ->
                Row(
                    Modifier.fillMaxWidth().background(
                        if (factor in selectedFactors) Color(0xFF202B43) else Color.Transparent,
                        RoundedCornerShape(12.dp)
                    ).padding(horizontal = 10.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        String.format(java.util.Locale.US, "%02d", index + 1),
                        color = if (factor in selectedFactors) Accent else Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.width(28.dp)
                    )
                    Text(
                        factor,
                        color = if (factor in selectedFactors) Color.White else Muted,
                        fontSize = 13.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Checkbox(
                        checked = factor in selectedFactors,
                        onCheckedChange = { checked ->
                            val next = if (checked) selectedFactors + factor else selectedFactors - factor
                            selectedFactors = next
                            factorPrefs.edit().putStringSet("selected_factors", next.toSet()).apply()
                        }
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val defaults = availableFactors.take(4).toSet()
                        selectedFactors = defaults
                        factorPrefs.edit().putStringSet("selected_factors", defaults).apply()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("4 FAKTOR AWAL", fontSize = 10.sp) }
                OutlinedButton(
                    onClick = {
                        selectedFactors = emptySet()
                        factorPrefs.edit().putStringSet("selected_factors", emptySet()).apply()
                    },
                    modifier = Modifier.weight(1f)
                ) { Text("KOSONGKAN", fontSize = 10.sp) }
            }
            Text(
                "Pilihan tersimpan otomatis di perangkat. Hanya faktor terpilih yang masuk ke mesin pembobotan.",
                color = Muted,
                fontSize = 11.sp
            )
        }

        PanelCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("MESIN PEMBOBOTAN OTOMATIS")
                Text("AUTO", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            }
            Text("Bobot dihitung ulang setiap kali pilihan faktor berubah. Total selalu 100%.", color = Muted, fontSize = 12.sp)
            if (automaticWeights.isEmpty()) {
                Text("Pilih minimal satu faktor untuk menghitung bobot.", color = Orange, fontSize = 12.sp)
            } else {
                automaticWeights.forEach { (factor, weight) ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(factor, color = Color.White, fontSize = 12.sp)
                            Text("$weight%", color = Accent, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        androidx.compose.material3.LinearProgressIndicator(
                            progress = { weight / 100f },
                            modifier = Modifier.fillMaxWidth().height(7.dp),
                            color = Accent,
                            trackColor = Color(0xFF29354D)
                        )
                    }
                }
                androidx.compose.material3.HorizontalDivider(color = Color(0xFF29354D))
                StatusLine("TOTAL BOBOT", "${automaticWeights.values.sum()}%", Accent)
            }
            Text(
                "Bobot dihitung dari performa historis yang sudah matang dan tervalidasi. Data faktor tetap tersimpan meskipun pilihan faktor diubah.",
                color = Orange,
                fontSize = 10.sp
            )
        }

        PanelCard {
            SectionTitle("ATURAN KEPUTUSAN")
            StatusLine("Skor minimum", "70")
            StatusLine("Margin BUY/SELL minimum", "15")
            StatusLine("Faktor searah minimum", "3")
            StatusLine("Candle", "Harus tertutup")
            Text(
                "Mesin sinyal menggunakan faktor aktif yang datanya valid. Jika OHLC/timeframe tidak tervalidasi, hasil dipaksa WAIT.",
                color = Muted,
                fontSize = 10.sp
            )
        }
    }
}

@Composable
private fun HistoryScreen() {
    Header()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PanelCard {
            SectionTitle("RIWAYAT SINYAL")
            Text("Belum ada catatan.", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Text("Riwayat akan muncul setelah backend dan penyimpanan lokal diintegrasikan.", color = Muted, fontSize = 13.sp)
        }
        PanelCard {
            SectionTitle("EVALUASI OUTCOME")
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Metric("WIN", "—", Accent, Modifier.weight(1f))
                Metric("LOSS", "—", Color(0xFFFF8585), Modifier.weight(1f))
                Metric("NEUTRAL", "—", Orange, Modifier.weight(1f))
            }
            Spacer(Modifier.height(8.dp))
            Text("Outcome adalah evaluasi pergerakan harga, bukan hasil transaksi broker.", color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun PanelCard(content: @Composable ColumnScope.() -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(Panel, RoundedCornerShape(20.dp)).padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
        content = content
    )
}

@Composable
private fun SectionTitle(title: String) {
    Text(title, color = Muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.3.sp)
}

@Composable
private fun Metric(label: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Column(modifier.background(Color(0xFF202B43), RoundedCornerShape(12.dp)).padding(12.dp)) {
        Text(label, color = Muted, fontSize = 10.sp)
        Text(value, color = color, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MetricCard(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier.background(Panel, RoundedCornerShape(18.dp)).padding(16.dp)) {
        Text(label, color = Muted, fontSize = 10.sp)
        Text(value, color = Color.White, fontSize = 25.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun FactorLine(name: String, weight: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 7.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(name, color = Color.White, fontSize = 13.sp)
        Text(weight, color = Accent, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun StatusLine(label: String, value: String, valueColor: Color = Color.White) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = Muted, fontSize = 12.sp)
        Text(value, color = valueColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}
