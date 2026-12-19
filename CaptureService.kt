package com.my.screenocr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.TranslatorOptions
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.abs

class CaptureService : Service() {

    enum class Lang(val label: String, val code: String) {
        JA("日本語", TranslateLanguage.JAPANESE),
        ZH("中文", TranslateLanguage.CHINESE),
        EN("English", TranslateLanguage.ENGLISH)
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var wm: WindowManager
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var held: Image? = null
    private var fab: TextView? = null
    private var panel: View? = null
    private var origTv: TextView? = null
    private var transTv: TextView? = null
    private var curOrig = ""
    private var curTrans = ""
    private var lastBmp: Bitmap? = null
    private var lang = Lang.JA
    private var job = 0
    private var screenH = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startFg()
        if (intent == null || projection != null) return START_NOT_STICKY
        @Suppress("DEPRECATION")
        val data = intent.getParcelableExtra<Intent>("data")
        val code = intent.getIntExtra("code", 0)
        if (data == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val p = mgr.getMediaProjection(code, data)
        projection = p
        p.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                main.post { stopSelf() }
            }
        }, main)
        startCapture(p)
        addFab()
        return START_NOT_STICKY
    }

    private fun startFg() {
        val ch = "ocr"
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(ch, "화면 OCR", NotificationManager.IMPORTANCE_LOW)
        )
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, ch)
            .setContentTitle("화면 OCR 실행 중")
            .setContentText("떠 있는 OCR 버튼을 눌러 번역하세요")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentIntent(pi)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, n)
        }
    }

    private fun realSize(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.maximumWindowMetrics.bounds
            Pair(b.width(), b.height())
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            Pair(dm.widthPixels, dm.heightPixels)
        }
    }

    private fun startCapture(p: MediaProjection) {
        val (w, h) = realSize()
        screenH = h
        val r = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        r.setOnImageAvailableListener({ rd ->
            try {
                val img = rd.acquireLatestImage()
                if (img != null) {
                    held?.close()
                    held = img
                }
            } catch (e: Exception) {
            }
        }, main)
        reader = r
        display = p.createVirtualDisplay(
            "ocr", w, h, resources.displayMetrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, null
        )
    }

    /** 가장 최근 화면 프레임을 메모리 상의 Bitmap으로 변환 (파일 저장 없음) */
    private fun heldToBitmap(): Bitmap? {
        val img = held ?: return null
        return try {
            val p = img.planes[0]
            val rowPad = p.rowStride - p.pixelStride * img.width
            val full = Bitmap.createBitmap(
                img.width + rowPad / p.pixelStride, img.height, Bitmap.Config.ARGB_8888
            )
            p.buffer.rewind()
            full.copyPixelsFromBuffer(p.buffer)
            if (rowPad == 0) full else Bitmap.createBitmap(full, 0, 0, img.width, img.height)
        } catch (e: Exception) {
            null
        }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun addFab() {
        val tv = TextView(this).apply {
            text = "OCR"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xCCC4582A.toInt())
            }
        }
        val size = dp(56)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(8)
            y = dp(220)
        }
        var sx = 0f
        var sy = 0f
        var ox = 0
        var oy = 0
        var moved = false
        tv.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = e.rawX; sy = e.rawY; ox = lp.x; oy = lp.y; moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - sx).toInt()
                    val dy = (e.rawY - sy).toInt()
                    if (abs(dx) > 12 || abs(dy) > 12) moved = true
                    if (moved) {
                        lp.x = ox + dx
                        lp.y = oy + dy
                        wm.updateViewLayout(v, lp)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) capture()
                }
            }
            true
        }
        wm.addView(tv, lp)
        fab = tv
    }

    private fun capture() {
        removePanel()
        fab?.visibility = View.INVISIBLE
        main.postDelayed({
            val b = heldToBitmap()
            fab?.visibility = View.VISIBLE
            if (b == null) {
                toast("화면을 읽지 못했어요. 다시 시도해 주세요")
                return@postDelayed
            }
            lastBmp = b
            showPanel()
            runOcr()
        }, 300)
    }

    private fun runOcr() {
        val b = lastBmp ?: return
        val my = ++job
        setPanel("인식 중…", "")
        val rec = when (lang) {
            Lang.JA -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
            Lang.ZH -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
            Lang.EN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        }
        rec.process(InputImage.fromBitmap(b, 0))
            .addOnSuccessListener { t ->
                rec.close()
                if (my != job) return@addOnSuccessListener
                val text = t.text.trim()
                if (text.isEmpty()) {
                    setPanel("(인식된 텍스트가 없어요. 다른 언어 버튼을 눌러보세요)", "")
                    return@addOnSuccessListener
                }
                setPanel(text, "번역 중… (처음에는 번역 모델 다운로드로 시간이 걸려요)")
                translate(text, my)
            }
            .addOnFailureListener { e ->
                rec.close()
                if (my == job) setPanel("OCR 오류: ${e.message}", "")
            }
    }

    private fun translate(text: String, my: Int) {
        val tr = Translation.getClient(
            TranslatorOptions.Builder()
                .setSourceLanguage(lang.code)
                .setTargetLanguage(TranslateLanguage.KOREAN)
                .build()
        )
        tr.downloadModelIfNeeded(DownloadConditions.Builder().build())
            .addOnSuccessListener {
                tr.translate(text)
                    .addOnSuccessListener { r ->
                        tr.close()
                        if (my == job) setPanel(text, r)
                    }
                    .addOnFailureListener { e ->
                        tr.close()
                        if (my == job) setPanel(text, "번역 오류: ${e.message}")
                    }
            }
            .addOnFailureListener { e ->
                tr.close()
                if (my == job) setPanel(text, "번역 모델 다운로드 실패 (인터넷 확인): ${e.message}")
            }
    }

    private fun setPanel(orig: String, trans: String) {
        curOrig = orig
        curTrans = trans
        origTv?.text = orig
        transTv?.text = trans
    }

    private fun btn(t: String, color: Int, onClick: () -> Unit) = Button(this).apply {
        text = t
        setTextColor(Color.WHITE)
        textSize = 13f
        isAllCaps = false
        background = GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(10).toFloat()
        }
        minHeight = 0
        minimumHeight = dp(40)
        setPadding(dp(6), 0, dp(6), 0)
        setOnClickListener { onClick() }
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            .apply { marginEnd = dp(6) }
    }

    private fun showPanel() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(8), dp(12))
            background = GradientDrawable().apply {
                setColor(0xF2202020.toInt())
                cornerRadius = dp(16).toFloat()
            }
        }
        val langRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        Lang.values().forEach { l ->
            langRow.addView(
                btn(l.label, if (l == lang) 0xFFC4582A.toInt() else 0xFF4A4A4A.toInt()) {
                    lang = l
                    removePanel()
                    showPanel()
                    runOcr()
                }
            )
        }
        root.addView(langRow)

        val o = TextView(this).apply {
            setTextColor(0xFFAAAAAA.toInt())
            textSize = 13f
            setPadding(0, dp(10), dp(6), dp(6))
        }
        val t = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 18f
            setPadding(0, dp(4), dp(6), dp(4))
        }
        origTv = o
        transTv = t
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(t)
            addView(o)
        }
        val sv = ScrollView(this).apply { addView(inner) }
        root.addView(
            sv, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (screenH * 0.38f).toInt()
            )
        )

        val actRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        actRow.addView(btn("번역 복사", 0xFF4A4A4A.toInt()) { copy(curTrans) })
        actRow.addView(btn("원문 복사", 0xFF4A4A4A.toInt()) { copy(curOrig) })
        actRow.addView(btn("닫기", 0xFF7A3A3A.toInt()) { removePanel() })
        root.addView(actRow)

        val lp = WindowManager.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM
            y = dp(24)
            horizontalMargin = 0.03f
        }
        wm.addView(root, lp)
        panel = root
        setPanel(curOrig, curTrans)
    }

    private fun removePanel() {
        panel?.let {
            try { wm.removeView(it) } catch (e: Exception) {}
        }
        panel = null
        origTv = null
        transTv = null
    }

    private fun copy(s: String) {
        val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("ocr", s))
        toast("복사되었어요")
    }

    override fun onDestroy() {
        removePanel()
        fab?.let {
            try { wm.removeView(it) } catch (e: Exception) {}
        }
        fab = null
        try { held?.close() } catch (e: Exception) {}
        held = null
        display?.release()
        reader?.close()
        try { projection?.stop() } catch (e: Exception) {}
        projection = null
        super.onDestroy()
    }
}
