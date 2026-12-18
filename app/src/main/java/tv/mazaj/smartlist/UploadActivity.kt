package tv.mazaj.smartlist

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

/** Shows a QR code and the TV's address; the list is sent from a computer or phone to [UploadServer]. */
class UploadActivity : Activity() {
    private var server: UploadServer? = null
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        Store.init(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundColor(Color.parseColor("#0B0B0F"))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }
        val qr = ImageView(this)
        val side = dp(260)
        root.addView(qr, LinearLayout.LayoutParams(side, side).apply { marginEnd = dp(50) })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun text(s: String, sp: Float, color: String, bold: Boolean = false) = TextView(this).apply {
            this.text = s
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setTextColor(Color.parseColor(color))
            if (bold) typeface = Typeface.DEFAULT_BOLD
            textDirection = View.TEXT_DIRECTION_ANY_RTL
            textAlignment = View.TEXT_ALIGNMENT_VIEW_START
        }
        col.addView(text("ارفع قايمة القنوات", 26f, "#FFFFFF", true))
        val hint = text("افتح العنوان ده في متصفح الكمبيوتر أو الموبايل (على نفس الواي فاي)، أو امسح الـ QR، واختار ملف M3U.", 15f, "#A9A9B5")
        col.addView(hint, LinearLayout.LayoutParams(dp(520), LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
        val addr = text("", 28f, "#FFFFFF", true)
        col.addView(addr, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(22) })
        val status = text("", 16f, "#7DDC9A")
        col.addView(status, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(18) })
        col.addView(text("Back للرجوع", 13f, "#6D6D78"), LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(26) })
        root.addView(col)
        setContentView(root)

        val ip = UploadServer.localIp()
        val s = UploadServer(this) { n ->
            ui.post {
                status.text = "تم الرفع: $n قناة، ${Store.groups.size} مجموعة"
                setResult(RESULT_OK)
                ui.postDelayed({ if (!isFinishing) finish() }, 1800)
            }
        }
        if (ip != null && s.start()) {
            server = s
            val url = "http://$ip:${s.port}"
            addr.text = url
            qr.setImageBitmap(qrBitmap(url, 520))
        } else {
            addr.text = "لا يوجد اتصال بالشبكة"
            status.setTextColor(Color.parseColor("#FF7B7B"))
            status.text = "وصّل التلفزيون بالواي فاي أو الكابل ثم ارجع."
        }
    }

    override fun onDestroy() {
        server?.stop()
        ui.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun qrBitmap(text: String, size: Int): Bitmap {
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0)
        val w = m.width
        val px = IntArray(w * m.height) { if (m.get(it % w, it / w)) Color.BLACK else Color.WHITE }
        val small = Bitmap.createBitmap(px, w, m.height, Bitmap.Config.ARGB_8888)
        val quiet = Bitmap.createBitmap(w + 4, m.height + 4, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
            android.graphics.Canvas(this).drawBitmap(small, 2f, 2f, null)
        }
        return Bitmap.createScaledBitmap(quiet, size, size, false)
    }
}
