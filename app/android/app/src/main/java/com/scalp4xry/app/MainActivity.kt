package com.scalp4xry.app

import android.os.Bundle
import android.content.Intent
import android.provider.Settings
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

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
    MaterialTheme(colorScheme = darkColorScheme(
        background = Canvas, surface = Panel, primary = Accent,
        secondary = Blue, onBackground = Color.White, onSurface = Color.White
    )) {
        Surface(modifier = Modifier.fillMaxSize(), color = Canvas) {
            Column(modifier = Modifier.fillMaxSize()) {
                if (selected == 1) {
                BrowserScreen(modifier = Modifier.weight(1f).fillMaxWidth())
            } else {
                Column(modifier = Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                    when (selected) {
                        0 -> DashboardScreen(onOpenBrowser = { selected = 1 }, onOpenProject = { selected = 4 })
                        2 -> SignalsScreen()
                        3 -> HistoryScreen()
                        else -> ProjectRoadmapScreen(onOpenBrowser = { selected = 1 })
                    }
                }
            }
            NavigationBar(containerColor = Panel, contentColor = Accent) {
                listOf("Dashboard", "Browser", "Sinyal", "Riwayat", "Proyek").forEachIndexed { index, label ->
                    NavigationBarItem(
                        selected = selected == index,
                        onClick = { selected = index },
                        icon = { Text(listOf("⌂", "◎", "⌁", "◷", "▤")[index], fontSize = 20.sp) },
                        label = { Text(label) }
                    )
                }
            }
            }
        }
    }
}

private const val STOCKITY_ENTRY_URL = "https://stockity-mr.com/auth?invite_code=8a7c5dcebfbb153fe2789f292b8dccd1#SignUp"

@Composable
private fun BrowserScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var pageTitle by remember { mutableStateOf("Stockity") }
    var pageUrl by remember { mutableStateOf(STOCKITY_ENTRY_URL) }
    var loading by remember { mutableStateOf(true) }
    var canNavigateBack by remember { mutableStateOf(false) }
    val mainWebViewRef = remember { arrayOfNulls<WebView>(1) }
    val webView = remember {
        WebView(context).apply {
            mainWebViewRef[0] = this
            isFocusable = true
            isFocusableInTouchMode = true
            isClickable = true
            isLongClickable = true
            descendantFocusability = android.view.ViewGroup.FOCUS_AFTER_DESCENDANTS
            requestFocus()
            setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> {
                        view.requestFocusFromTouch()
                        view.requestFocus()
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    android.view.MotionEvent.ACTION_MOVE -> {
                        view.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL -> {
                        view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                }
                // Do not consume the event: WebView must dispatch it to HTML controls.
                false
            }
            setBackgroundColor(android.graphics.Color.rgb(11, 16, 32))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.loadsImagesAutomatically = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.setSupportMultipleWindows(true)
            android.webkit.CookieManager.getInstance().setAcceptCookie(true)
            android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.safeBrowsingEnabled = true
            webChromeClient = object : WebChromeClient() {
                override fun onReceivedTitle(view: WebView?, title: String?) {
                    pageTitle = title?.take(60)?.ifBlank { "Stockity" } ?: "Stockity"
                }
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    loading = newProgress < 100
                }
                override fun onCreateWindow(
                    view: WebView?,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: android.os.Message?
                ): Boolean {
                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                    val popupDialog = android.app.Dialog(context)
                    val popupWebView = WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.loadsImagesAutomatically = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.setSupportMultipleWindows(true)
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        isFocusable = true
                        isFocusableInTouchMode = true
                        isClickable = true
                        setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null)
                        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webChromeClient = object : WebChromeClient() {
                            override fun onCloseWindow(window: WebView?) {
                                popupDialog.dismiss()
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView?, request: WebResourceRequest?): Boolean {
                                val target = request?.url ?: return true
                                return target.scheme != "https"
                            }
                        }
                    }
                    popupDialog.setOnDismissListener {
                        popupWebView.stopLoading()
                        popupWebView.destroy()
                    }
                    popupDialog.setContentView(popupWebView)
                    popupDialog.show()
                    popupDialog.window?.setLayout(
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                        android.view.ViewGroup.LayoutParams.MATCH_PARENT
                    )
                    transport.webView = popupWebView
                    resultMsg.sendToTarget()
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return true
                    return uri.scheme != "https"
                }
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    if (url != null) pageUrl = url
                    loading = true
                    canNavigateBack = view?.canGoBack() == true
                }
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (url != null) pageUrl = url
                    loading = false
                    canNavigateBack = view?.canGoBack() == true
                }
            }
            loadUrl(STOCKITY_ENTRY_URL)
        }
    }
    BackHandler(enabled = canNavigateBack) { if (webView.canGoBack()) webView.goBack() }
    DisposableEffect(webView) {
        onDispose { webView.stopLoading() }
    }
    Column(modifier = modifier.background(Canvas)) {
        Row(
            Modifier.fillMaxWidth().background(Panel).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(pageTitle, color = Color.White, fontWeight = FontWeight.Bold, fontSize = 14.sp, maxLines = 1)
                Text(
                    runCatching { android.net.Uri.parse(pageUrl).host ?: "Stockity" }.getOrDefault("Stockity"),
                    color = Muted, fontSize = 10.sp, maxLines = 1
                )
            }
            TextButtonBrowser("‹", enabled = webView.canGoBack()) { if (webView.canGoBack()) webView.goBack() }
            TextButtonBrowser("↻", enabled = true) { webView.reload() }
        }
        if (loading) {
            androidx.compose.material3.LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = Accent,
                trackColor = Panel
            )
        }
        AndroidView(
            factory = { webView },
            modifier = Modifier.fillMaxSize(),
            update = { }
        )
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
    Header()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PinnedRoadmapCard()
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

@Composable
private fun SignalsScreen() {
    Header()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        PanelCard {
            SectionTitle("PANEL SINYAL")
            Text("Belum ada sinyal yang diterima.", color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(6.dp))
            Text("Sinyal akan ditampilkan setelah aplikasi dihubungkan ke layanan analisis dan data M1.", color = Muted, fontSize = 13.sp)
        }
        PanelCard {
            SectionTitle("ATURAN KEPUTUSAN")
            StatusLine("Skor minimum", "70")
            StatusLine("Margin BUY/SELL minimum", "15")
            StatusLine("Faktor searah minimum", "3")
            StatusLine("Candle", "Harus tertutup")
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
