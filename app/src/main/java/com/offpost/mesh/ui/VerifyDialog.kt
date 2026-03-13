package com.offpost.mesh.ui

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.FragmentActivity
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.offpost.mesh.MainViewModel
import com.offpost.mesh.R

/**
 * Reusable identity-verification dialog.
 *
 * Call [registerScanner] once in Activity.onCreate() (before onStart).
 * Then call [show] with the target peer whenever the user requests verification.
 */
class VerifyDialog(
    private val activity: FragmentActivity,
    private val viewModel: MainViewModel,
) {
    private lateinit var scanLauncher: ActivityResultLauncher<ScanOptions>

    // Set each time show() is called
    private var currentNodeId: Long = 0L
    private var currentShortId: String = ""
    private var currentTvResult: TextView? = null
    private var currentBtnMark: Button? = null

    /** Must be called in Activity.onCreate() before onStart. */
    fun registerScanner() {
        scanLauncher = activity.registerForActivityResult(ScanContract()) { result ->
            if (result.contents != null) handleScanResult(result.contents)
        }
    }

    /** Show the dialog for a connected peer. */
    fun show(nodeId: Long, peerShortId: String) {
        currentNodeId  = nodeId
        currentShortId = peerShortId

        val info = viewModel.getVerifyInfo(nodeId)
        if (info == null) {
            Toast.makeText(activity, "No active session with $peerShortId", Toast.LENGTH_SHORT).show()
            return
        }
        val (safetyNumber, qrContent, isVerified) = info

        val view     = activity.layoutInflater.inflate(R.layout.dialog_verify, null)
        val ivQr     = view.findViewById<ImageView>(R.id.ivQrCode)
        val tvSafety = view.findViewById<TextView>(R.id.tvSafetyNumber)
        val btnScan  = view.findViewById<Button>(R.id.btnScanQr)
        val tvResult = view.findViewById<TextView>(R.id.tvVerifyResult)
        val btnMark  = view.findViewById<Button>(R.id.btnMarkVerified)

        currentTvResult = tvResult
        currentBtnMark  = btnMark

        tvSafety.text = safetyNumber
        ivQr.setImageBitmap(generateQr(qrContent))

        if (isVerified) {
            showResult(tvResult, verified = true)
            btnMark.isEnabled = false
        }

        btnScan.setOnClickListener {
            scanLauncher.launch(ScanOptions().apply {
                setPrompt("Scan $peerShortId's QR code")
                setBeepEnabled(false)
                setOrientationLocked(false)
            })
        }

        btnMark.setOnClickListener {
            viewModel.markVerified(currentNodeId)
            showResult(tvResult, verified = true)
            btnMark.isEnabled = false
        }

        AlertDialog.Builder(
            activity,
            com.google.android.material.R.style.ThemeOverlay_MaterialComponents_Dialog
        )
            .setView(view)
            .setNegativeButton("Close") { _, _ ->
                currentTvResult = null
                currentBtnMark  = null
            }
            .create()
            .show()
    }

    private fun handleScanResult(contents: String) {
        val key = parseQrKey(contents)
        if (key == null) {
            Toast.makeText(activity, "Unrecognized QR code", Toast.LENGTH_SHORT).show()
            return
        }
        val match = viewModel.verifyScan(currentNodeId, key)
        currentTvResult?.let { showResult(it, verified = match) }
        if (match) currentBtnMark?.isEnabled = false
    }

    private fun parseQrKey(contents: String): String? {
        val prefix = "offpost://id?k="
        return if (contents.startsWith(prefix)) contents.removePrefix(prefix) else null
    }

    private fun showResult(tv: TextView, verified: Boolean) {
        tv.visibility = View.VISIBLE
        if (verified) {
            tv.text = "✓  This session is verified — connection is secure"
            tv.setBackgroundColor(Color.parseColor("#0F2A1E"))
            tv.setTextColor(Color.parseColor("#3ECF8E"))
        } else {
            tv.text = "⚠  Key mismatch — possible man-in-the-middle attack!"
            tv.setBackgroundColor(Color.parseColor("#2A0F0F"))
            tv.setTextColor(Color.parseColor("#FF5555"))
        }
    }

    private fun generateQr(content: String): Bitmap? = try {
        val matrix = MultiFormatWriter().encode(content, BarcodeFormat.QR_CODE, 512, 512)
        BarcodeEncoder().createBitmap(matrix)
    } catch (e: Exception) { null }
}
