package com.my.screenocr

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val reqCapture = 1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 96, 48, 48)
        }
        root.addView(TextView(this).apply {
            text = "화면 OCR 번역\n\n" +
                "1. '시작'을 누르고 권한을 허용하세요.\n" +
                "   (화면 녹화 팝업에서는 '전체 화면'을 선택)\n" +
                "2. 번역할 앱으로 이동하면 떠 있는 OCR 버튼이 보입니다.\n" +
                "3. 버튼을 누르면 화면을 바로 읽고 한국어로 번역합니다.\n" +
                "   (이미지는 저장되지 않고 메모리에서만 처리됩니다)\n\n" +
                "※ 처음 번역할 때는 언어 모델 다운로드를 위해 인터넷이 필요합니다."
            textSize = 16f
        })
        root.addView(Button(this).apply {
            text = "시작"
            setOnClickListener { start() }
        })
        root.addView(Button(this).apply {
            text = "종료"
            setOnClickListener {
                stopService(Intent(this@MainActivity, CaptureService::class.java))
            }
        })
        setContentView(root)
    }

    private fun start() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "'다른 앱 위에 표시' 권한을 허용한 뒤 다시 시작을 눌러주세요", Toast.LENGTH_LONG).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
            )
            return
        }
        val mgr = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        @Suppress("DEPRECATION")
        startActivityForResult(mgr.createScreenCaptureIntent(), reqCapture)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == reqCapture && resultCode == RESULT_OK && data != null) {
            val i = Intent(this, CaptureService::class.java)
                .putExtra("code", resultCode)
                .putExtra("data", data)
            startForegroundService(i)
            moveTaskToBack(true)
        } else if (requestCode == reqCapture) {
            Toast.makeText(this, "화면 캡처 권한이 필요합니다", Toast.LENGTH_SHORT).show()
        }
    }
}
