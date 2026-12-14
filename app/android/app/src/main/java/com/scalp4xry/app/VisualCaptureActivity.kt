package com.scalp4xry.app

import android.app.Activity
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.widget.Toast

class VisualCaptureActivity : Activity() {
    private val requestCode = 7412
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        startActivityForResult(manager.createScreenCaptureIntent(), requestCode)
    }
    @Deprecated("Deprecated by Android but retained for device compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != this.requestCode) return
        if (resultCode == RESULT_OK && data != null) {
            val service = Intent(this, VisualScreenCaptureService::class.java)
            service.putExtra(VisualScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            service.putExtra(VisualScreenCaptureService.EXTRA_RESULT_DATA, data)
            startForegroundService(service)
            Toast.makeText(this, "Pembacaan visual lokal dimulai.", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(this, "Izin rekam layar ditolak. Sinyal tetap WAIT.", Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
