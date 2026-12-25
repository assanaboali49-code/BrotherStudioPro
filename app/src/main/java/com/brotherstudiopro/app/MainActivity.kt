package com.brotherstudiopro.app

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.view.WindowManager
import android.widget.ArrayAdapter
import android.widget.RadioButton
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.brotherstudiopro.app.databinding.ActivityMainBinding
import kotlinx.coroutines.launch
import java.io.File

class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private var selectedFileUri: Uri? = null
    private var copies = 1
    private var ftpRunning = false

    private val pickFile = registerForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            selectedFileUri = uri
            val name = uri.lastPathSegment ?: uri.toString()
            b.tvSelectedFileName.text = name
            b.tvDocMeta.text = "ملف محدد"
            try {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val bmp = BitmapFactory.decodeStream(stream)
                    if (bmp != null) b.ivPreview.setImageBitmap(bmp)
                }
            } catch (_: Exception) {}
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)

        val prefs = getSharedPreferences("bsp_prefs", Context.MODE_PRIVATE)
        val savedIp = prefs.getString("ip", "192.168.1.165") ?: "192.168.1.165"
        b.etIp.setText(savedIp)
        updateStatus(savedIp)

        b.spDpi.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("300 DPI", "200 DPI", "600 DPI"))
        b.spColor.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("RGB24 (ملون)", "Grayscale8", "BlackAndWhite1"))
        b.spPrintProto.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, listOf("Raw 9100", "IPP 631"))

        setupChipGroup(listOf(b.rbEscl, b.rbFtp, b.rbWsd))
        setupChipGroup(listOf(b.rbPlaten, b.rbFeeder, b.rbDuplex))

        b.btnSaveIp.setOnClickListener {
            val ip = b.etIp.text.toString().trim().ifEmpty { "192.168.1.165" }
            prefs.edit().putString("ip", ip).apply()
            updateStatus(ip)
            log("تم حفظ IP: $ip")
        }

        b.btnPickFile.setOnClickListener { pickFile.launch("*/*") }

        b.btnCopiesMinus.setOnClickListener {
            copies = (copies - 1).coerceAtLeast(1)
            b.tvCopies.text = copies.toString()
        }
        b.btnCopiesPlus.setOnClickListener {
            copies = (copies + 1).coerceAtMost(50)
            b.tvCopies.text = copies.toString()
        }

        b.btnPrimaryScan.setOnClickListener {
            val ip = b.etIp.text.toString().trim()
            when (b.rgMethod.checkedRadioButtonId) {
                R.id.rbFtp -> {
                    toggleFtp(true)
                    log("خادم FTP جاهز على المنفذ 2121 — أرسل من المكنة")
                }
                R.id.rbWsd -> runWsd(ip)
                else -> runEscl(ip)
            }
        }

        b.btnPrintAction.setOnClickListener {
            val uri = selectedFileUri ?: run {
                Toast.makeText(this, "اختر ملف PDF أو صورة أولاً", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val ip = b.etIp.text.toString().trim()
            val dpi = when (b.spDpi.selectedItemPosition) { 1 -> 200; 2 -> 600; else -> 300 }
            log("جاري الطباعة ($copies نسخة، $dpi DPI)...")
            lifecycleScope.launch {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                if (bytes == null) { log("تعذر قراءة الملف"); return@launch }
                val res = if (b.spPrintProto.selectedItemPosition == 1) {
                    BrotherPrintEngine.printIpp631(ip, bytes, copies)
                } else {
                    BrotherPrintEngine.printRaw9100(ip, bytes.inputStream(), copies)
                }
                log(res.fold(onSuccess = { it }, onFailure = { "خطأ الطباعة: ${it.message}" }))
            }
        }

        b.btnToggleFtp.setOnClickListener { toggleFtp(!ftpRunning) }
        b.btnWsdProbe.setOnClickListener { runWsd(b.etIp.text.toString().trim()) }

        b.btnModeScan.setOnClickListener { log("وضع المسح نشط") }
        b.btnModePrint.setOnClickListener { b.btnPrintAction.performClick() }

        b.rvFiles.layoutManager = LinearLayoutManager(this)
        refreshFiles()

        b.bottomNav.setOnItemSelectedListener { item ->
            when (item.itemId) {
                R.id.nav_ftp -> toggleFtp(true)
                R.id.nav_more -> runWsd(b.etIp.text.toString().trim())
                R.id.nav_print -> pickFile.launch("application/pdf")
                else -> refreshFiles()
            }
            true
        }
    }

    private fun setupChipGroup(buttons: List<RadioButton>) {
        buttons.forEach { rb ->
            rb.setOnCheckedChangeListener { button, isChecked ->
                button.setBackgroundResource(if (isChecked) R.drawable.bg_chip_selected else R.drawable.bg_chip_normal)
            }
        }
    }

    private fun runEscl(ip: String) {
        val source = when (b.rgSource.checkedRadioButtonId) {
            R.id.rbFeeder -> BrotherScanEngine.Source.FEEDER
            R.id.rbDuplex -> BrotherScanEngine.Source.DUPLEX
            else -> BrotherScanEngine.Source.PLATEN
        }
        val color = when (b.spColor.selectedItemPosition) {
            1 -> "Grayscale8"
            2 -> "BlackAndWhite1"
            else -> "RGB24"
        }
        val dpi = when (b.spDpi.selectedItemPosition) { 1 -> 200; 2 -> 600; else -> 300 }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        log("جاري السحب المباشر eSCL من $ip...")
        lifecycleScope.launch {
            val res = BrotherScanEngine.scanEscl(this@MainActivity, ip, source, color, dpi)
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            res.fold(
                onSuccess = { out ->
                    log("تم (${out.protocolUsed}): ${out.files.size} صفحة")
                    refreshFiles()
                },
                onFailure = { err ->
                    log("فشل eSCL: ${err.message} — يمكنك استخدام FTP (2121)")
                }
            )
        }
    }

    private fun runWsd(ip: String) {
        log("جاري فحص WSD والمنافذ لـ $ip...")
        lifecycleScope.launch {
            val report = WsdDiscoveryEngine.probeDevice(ip)
            log(report)
        }
    }

    private fun toggleFtp(start: Boolean) {
        val intent = Intent(this, EmbeddedFtpService::class.java)
        if (start) {
            startService(intent)
            ftpRunning = true
            val localIp = EmbeddedFtpService.getLocalIpv4() ?: "0.0.0.0"
            b.btnToggleFtp.text = "إيقاف FTP (2121)"
            log("FTP يعمل على ftp://$localIp:2121 (Anonymous)")
        } else {
            stopService(intent)
            ftpRunning = false
            b.btnToggleFtp.text = "تشغيل FTP (2121)"
            log("تم إيقاف خادم FTP")
        }
    }

    private fun refreshFiles() {
        val dir = File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
            "BrotherStudioPro/FTP"
        )
        val names = dir.listFiles()?.sortedByDescending { it.lastModified() }?.map { it.name } ?: emptyList()
        b.rvFiles.adapter = object : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            override fun onCreateViewHolder(parent: android.view.ViewGroup, viewType: Int): RecyclerView.ViewHolder {
                val tv = android.widget.TextView(parent.context).apply {
                    setTextColor(getColor(R.color.ui_text_primary))
                    setPadding(20, 14, 20, 14)
                    setBackgroundColor(getColor(R.color.ui_surface_soft))
                }
                return object : RecyclerView.ViewHolder(tv) {}
            }
            override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
                (holder.itemView as android.widget.TextView).text = names[position]
            }
            override fun getItemCount(): Int = names.size
        }
    }

    private fun updateStatus(ip: String) {
        b.tvSubtitleStatus.text = "Brother MFC-L5750DW • $ip • جاهز"
    }

    private fun log(msg: String) {
        b.tvLogBox.text = msg
    }
}
