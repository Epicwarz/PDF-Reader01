package com.chanwit.pdfreader

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import java.io.File
import java.util.concurrent.Executors

class ReaderActivity : ComponentActivity() {
    private val lock = Any()
    private val pool = Executors.newSingleThreadExecutor()       // page rendering
    private val indexPool = Executors.newSingleThreadExecutor()  // text extraction
    private var pfd: ParcelFileDescriptor? = null
    private var renderer: PdfRenderer? = null
    private var decrypted: File? = null

    @Volatile private var index: DocIndex? = null
    private var indexing = false
    private val marks = sortedSetOf<Int>()

    private lateinit var rv: RecyclerView
    private lateinit var hsv: HorizontalScrollView
    private lateinit var pinch: PinchLayout
    private lateinit var label: TextView
    private lateinit var starBtn: Button
    private lateinit var llm: LinearLayoutManager
    private var adapter: PageAdapter? = null

    private var uriStr = ""
    private var fileName = ""
    private var zoom = 1f
    private var dark = false
    private var screenW = 0
    private var density = 1f

    private val invert = ColorMatrixColorFilter(
        ColorMatrix(
            floatArrayOf(
                -1f, 0f, 0f, 0f, 255f,
                0f, -1f, 0f, 0f, 255f,
                0f, 0f, -1f, 0f, 255f,
                0f, 0f, 0f, 1f, 0f
            )
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (uri == null) {
            finish()
            return
        }
        PDFBoxResourceLoader.init(applicationContext)
        uriStr = uri.toString()
        fileName = queryName(uri)
        density = resources.displayMetrics.density
        screenW = resources.displayMetrics.widthPixels
        dark = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("dark", false)
        marks.addAll(Bookmarks.get(this, uriStr))
        buildUi()
        loadPdf(uri)
    }

    private fun queryName(uri: Uri): String {
        var name: String? = null
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) name = it.getString(0)
            }
        } catch (e: Exception) { }
        return name ?: "PDF"
    }

    private fun barBtn(t: String, onClick: (Button) -> Unit): Button {
        val b = Button(this, null, android.R.attr.borderlessButtonStyle)
        b.text = t
        b.textSize = 20f
        b.minWidth = 0
        b.minimumWidth = 0
        val p = (10 * density).toInt()
        b.setPadding(p, 0, p, 0)
        b.setOnClickListener { onClick(b) }
        return b
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding((12 * density).toInt(), 0, (4 * density).toInt(), 0)
        }
        bar.addView(TextView(this).apply {
            text = fileName
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            textSize = 16f
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        bar.addView(barBtn("🔍") { showSearch() })
        starBtn = barBtn("☆") { toggleMark() }
        bar.addView(starBtn)
        bar.addView(barBtn("🔖") { showMarks() })
        bar.addView(barBtn(if (dark) "☀" else "🌙") { b ->
            dark = !dark
            getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("dark", dark).apply()
            b.text = if (dark) "☀" else "🌙"
            applyTheme()
            adapter?.notifyDataSetChanged()
        })

        pinch = PinchLayout(this)
        hsv = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        rv = RecyclerView(this)
        llm = LinearLayoutManager(this)
        rv.layoutManager = llm
        hsv.addView(rv, FrameLayout.LayoutParams(screenW, MATCH_PARENT))
        pinch.addView(hsv, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        label = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(160, 0, 0, 0))
            val p = (8 * density).toInt()
            setPadding(p, p / 2, p, p / 2)
            setOnClickListener { askGoTo() }
        }
        val lp = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.END)
        lp.setMargins(0, 0, (16 * density).toInt(), (16 * density).toInt())
        pinch.addView(label, lp)

        pinch.onZoom = { f -> setZoom((zoom * f).coerceIn(1f, 3f)) }
        pinch.onDouble = { setZoom(if (zoom > 1.01f) 1f else 2f) }

        rv.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(r: RecyclerView, dx: Int, dy: Int) = updateLabel()
            override fun onScrollStateChanged(r: RecyclerView, newState: Int) {
                if (newState == RecyclerView.SCROLL_STATE_IDLE) saveProgress()
            }
        })

        root.addView(bar)
        root.addView(pinch, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)
        applyTheme()
    }

    private fun applyTheme() {
        pinch.setBackgroundColor(if (dark) Color.rgb(18, 18, 18) else Color.rgb(224, 224, 224))
    }

    // ---------- opening (incl. password-protected files) ----------

    private fun openRenderer(p: ParcelFileDescriptor) {
        val r = PdfRenderer(p)
        val ratios = FloatArray(r.pageCount) { i ->
            val pg = r.openPage(i)
            val v = pg.height.toFloat() / pg.width
            pg.close()
            v
        }
        synchronized(lock) {
            pfd = p
            renderer = r
        }
        runOnUiThread { showPages(ratios) }
    }

    private fun loadPdf(uri: Uri) {
        pool.execute {
            try {
                val p = contentResolver.openFileDescriptor(uri, "r") ?: throw IllegalStateException()
                try {
                    openRenderer(p)
                } catch (e: SecurityException) {
                    p.close()
                    runOnUiThread { askPassword(uri) }
                }
            } catch (e: Exception) {
                fail("เปิดไฟล์ไม่ได้")
            }
        }
    }

    private fun askPassword(uri: Uri) {
        val input = EditText(this).apply {
            hint = "รหัสผ่าน"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        }
        AlertDialog.Builder(this)
            .setTitle("ไฟล์นี้มีรหัสผ่าน")
            .setView(input)
            .setCancelable(false)
            .setPositiveButton("เปิด") { _, _ -> openDecrypted(uri, input.text.toString()) }
            .setNegativeButton("ยกเลิก") { _, _ -> finish() }
            .show()
    }

    /** Removes the password into a private cache copy (original file is untouched), then renders that copy. */
    private fun openDecrypted(uri: Uri, pw: String) {
        pool.execute {
            try {
                val src = copyToCache(uri, "orig.pdf")
                val dec = File(cacheDir, "dec.pdf")
                PDDocument.load(src, pw).use {
                    it.setAllSecurityToBeRemoved(true)
                    it.save(dec)
                }
                src.delete()
                decrypted = dec
                openRenderer(ParcelFileDescriptor.open(dec, ParcelFileDescriptor.MODE_READ_ONLY))
            } catch (e: InvalidPasswordException) {
                runOnUiThread {
                    Toast.makeText(this, "รหัสผ่านไม่ถูกต้อง", Toast.LENGTH_SHORT).show()
                    askPassword(uri)
                }
            } catch (e: Exception) {
                fail("เปิดไฟล์ไม่ได้")
            }
        }
    }

    private fun copyToCache(uri: Uri, name: String): File {
        val f = File(cacheDir, name)
        val input = contentResolver.openInputStream(uri) ?: throw IllegalStateException()
        input.use { i -> f.outputStream().use { o -> i.copyTo(o) } }
        return f
    }

    private fun fail(msg: String) = runOnUiThread {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        finish()
    }

    private fun showPages(ratios: FloatArray) {
        if (ratios.isEmpty()) {
            fail("ไฟล์นี้ไม่มีหน้า")
            return
        }
        val a = PageAdapter(ratios)
        adapter = a
        rv.adapter = a
        val saved = (Recents.get(this, uriStr)?.page ?: 0).coerceIn(0, ratios.size - 1)
        llm.scrollToPositionWithOffset(saved, 0)
        Recents.upsert(this, uriStr, fileName, saved)
        updateLabel()
    }

    // ---------- zoom / position ----------

    private fun setZoom(z: Float) {
        if (z == zoom || adapter == null) return
        val pos = llm.findFirstVisibleItemPosition().coerceAtLeast(0)
        val ratio = z / zoom
        val centerX = hsv.scrollX + hsv.width / 2f
        zoom = z
        val w = (screenW * z).toInt()
        val lp = rv.layoutParams
        lp.width = w
        rv.layoutParams = lp
        adapter?.width = w
        adapter?.notifyDataSetChanged()
        llm.scrollToPositionWithOffset(pos, 0)
        hsv.viewTreeObserver.addOnGlobalLayoutListener(object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                hsv.viewTreeObserver.removeOnGlobalLayoutListener(this)
                hsv.scrollTo((centerX * ratio - hsv.width / 2f).toInt().coerceAtLeast(0), 0)
            }
        })
    }

    private fun goTo(page: Int) {
        val n = adapter?.itemCount ?: return
        llm.scrollToPositionWithOffset(page.coerceIn(0, n - 1), 0)
    }

    private fun updateLabel() {
        val p = llm.findFirstVisibleItemPosition()
        if (p < 0) return
        label.text = "${p + 1} / ${adapter?.itemCount ?: 0}"
        starBtn.text = if (marks.contains(p)) "★" else "☆"
    }

    private fun saveProgress() {
        val p = llm.findFirstVisibleItemPosition()
        if (adapter == null || p < 0) return
        Recents.upsert(this, uriStr, fileName, p)
    }

    private fun askGoTo() {
        val n = adapter?.itemCount ?: return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = "1 - $n"
        }
        AlertDialog.Builder(this)
            .setTitle("ไปที่หน้า")
            .setView(input)
            .setPositiveButton("ไป") { _, _ -> input.text.toString().toIntOrNull()?.let { goTo(it - 1) } }
            .setNegativeButton("ยกเลิก", null)
            .show()
    }

    // ---------- bookmarks / outline ----------

    private fun toggleMark() {
        val p = llm.findFirstVisibleItemPosition()
        if (p < 0) return
        if (!marks.remove(p)) marks.add(p)
        Bookmarks.save(this, uriStr, marks)
        updateLabel()
    }

    private fun showMarks() {
        val idx = index
        val entries = ArrayList<Pair<String, Int>>()
        marks.forEach { entries.add(Pair("★ หน้า ${it + 1}", it)) }
        idx?.outline?.forEach { entries.add(Pair("${it.first}  · หน้า ${it.second + 1}", it.second)) }
        val labels = entries.map { it.first }.toMutableList()
        if (idx == null) labels.add("📑 โหลดสารบัญ")
        if (labels.isEmpty()) {
            Toast.makeText(this, "ยังไม่มี bookmark หรือสารบัญ", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Bookmark / สารบัญ")
            .setItems(labels.toTypedArray()) { _, which ->
                if (which < entries.size) goTo(entries[which].second) else withIndex { showMarks() }
            }
            .setNegativeButton("ปิด", null)
            .show()
    }

    // ---------- text search ----------

    /** Extracts text + outline once (in the background), then runs [cb] on the UI thread. */
    private fun withIndex(cb: (DocIndex) -> Unit) {
        index?.let { cb(it); return }
        if (indexing) {
            Toast.makeText(this, "กำลังเตรียมข้อมูล รอสักครู่", Toast.LENGTH_SHORT).show()
            return
        }
        indexing = true
        Toast.makeText(this, "กำลังอ่านข้อความในไฟล์...", Toast.LENGTH_SHORT).show()
        indexPool.execute {
            try {
                val d = decrypted
                val f = d ?: copyToCache(Uri.parse(uriStr), "idx.pdf")
                val built = DocIndexer.build(f)
                if (d == null) f.delete()
                index = built
                runOnUiThread {
                    indexing = false
                    cb(built)
                }
            } catch (e: Throwable) {
                runOnUiThread {
                    indexing = false
                    Toast.makeText(this, "อ่านข้อความจากไฟล์นี้ไม่ได้", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showSearch() {
        withIndex { idx ->
            if (idx.pages.all { it.isBlank() }) {
                Toast.makeText(this, "ไม่พบข้อความในไฟล์ (อาจเป็นไฟล์สแกน)", Toast.LENGTH_LONG).show()
                return@withIndex
            }
            val pad = (16 * density).toInt()
            val input = EditText(this).apply {
                hint = "ค้นหาข้อความ"
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_SEARCH
            }
            val list = ListView(this)
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(pad, pad / 2, pad, 0)
            }
            box.addView(input)
            box.addView(list, LinearLayout.LayoutParams(MATCH_PARENT, (300 * density).toInt()))
            val dlg = AlertDialog.Builder(this).setTitle("ค้นหา").setView(box)
                .setNegativeButton("ปิด", null).create()
            var hits: List<Pair<Int, String>> = emptyList()
            input.setOnEditorActionListener { _, _, _ ->
                hits = search(idx, input.text.toString())
                list.adapter = ArrayAdapter(
                    this, android.R.layout.simple_list_item_1,
                    hits.map { "หน้า ${it.first + 1}: ${it.second}" }
                )
                if (hits.isEmpty()) Toast.makeText(this, "ไม่พบข้อความนี้", Toast.LENGTH_SHORT).show()
                true
            }
            list.setOnItemClickListener { _, _, i, _ ->
                goTo(hits[i].first)
                dlg.dismiss()
            }
            dlg.show()
            dlg.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
            input.requestFocus()
        }
    }

    private fun search(idx: DocIndex, q: String): List<Pair<Int, String>> {
        val query = q.trim()
        if (query.isEmpty()) return emptyList()
        val out = ArrayList<Pair<Int, String>>()
        val ws = Regex("\\s+")
        for ((i, t) in idx.pages.withIndex()) {
            var from = 0
            var perPage = 0
            while (perPage < 5 && out.size < 300) {
                val at = t.indexOf(query, from, ignoreCase = true)
                if (at < 0) break
                val s = (at - 25).coerceAtLeast(0)
                val e = (at + query.length + 40).coerceAtMost(t.length)
                out.add(Pair(i, t.substring(s, e).replace(ws, " ")))
                from = at + query.length
                perPage++
            }
            if (out.size >= 300) break
        }
        return out
    }

    // ---------- lifecycle / rendering ----------

    override fun onPause() {
        super.onPause()
        saveProgress()
    }

    override fun onDestroy() {
        super.onDestroy()
        pool.execute {
            synchronized(lock) {
                try {
                    renderer?.close()
                    pfd?.close()
                } catch (e: Exception) { }
                renderer = null
                pfd = null
            }
            decrypted?.delete()
        }
        pool.shutdown()
        indexPool.shutdown()
    }

    private fun renderPage(i: Int, w: Int, h: Int): Bitmap? = synchronized(lock) {
        val r = renderer ?: return@synchronized null
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.WHITE)
        val page = r.openPage(i)
        try {
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        } finally {
            page.close()
        }
        bmp
    }

    inner class PageAdapter(private val ratios: FloatArray) : RecyclerView.Adapter<PageAdapter.VH>() {
        var width = screenW

        inner class VH(val img: ImageView) : RecyclerView.ViewHolder(img)

        override fun getItemCount() = ratios.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val iv = ImageView(parent.context)
            iv.scaleType = ImageView.ScaleType.FIT_XY
            val lp = RecyclerView.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            lp.bottomMargin = (8 * density).toInt()
            iv.layoutParams = lp
            return VH(iv)
        }

        override fun onBindViewHolder(h: VH, pos: Int) {
            val w = width
            val lp = h.img.layoutParams
            lp.height = (w * ratios[pos]).toInt()
            h.img.layoutParams = lp
            h.img.setImageDrawable(null)
            h.img.setBackgroundColor(if (dark) Color.BLACK else Color.WHITE)
            if (dark) h.img.colorFilter = invert else h.img.clearColorFilter()
            h.img.tag = pos
            val bw = minOf(w, 2000)
            val bh = (bw * ratios[pos]).toInt().coerceAtLeast(1)
            pool.execute {
                if (h.img.tag != pos) return@execute
                val bmp = try { renderPage(pos, bw, bh) } catch (e: Exception) { null }
                if (bmp != null) {
                    h.img.post { if (h.img.tag == pos && !isDestroyed) h.img.setImageBitmap(bmp) }
                }
            }
        }

        override fun onViewRecycled(h: VH) {
            h.img.tag = -1
            h.img.setImageDrawable(null)
        }
    }
}
