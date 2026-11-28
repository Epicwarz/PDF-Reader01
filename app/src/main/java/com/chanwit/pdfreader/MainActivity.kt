package com.chanwit.pdfreader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ListView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var listView: ListView
    private var items: List<Recent> = emptyList()

    private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (e: Exception) { }
            open(uri)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }
        root.addView(Button(this).apply {
            text = "เปิดไฟล์ PDF"
            setOnClickListener { picker.launch(arrayOf("application/pdf")) }
        })
        listView = ListView(this)
        listView.setOnItemClickListener { _, _, i, _ -> open(Uri.parse(items[i].uri)) }
        listView.setOnItemLongClickListener { _, _, i, _ ->
            Recents.remove(this, items[i].uri)
            refresh()
            true
        }
        root.addView(listView, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        items = Recents.load(this)
        listView.adapter = ArrayAdapter(
            this, android.R.layout.simple_list_item_1,
            items.map { "${it.name}\nหน้า ${it.page + 1}" }
        )
    }

    private fun open(uri: Uri) {
        startActivity(
            Intent(this, ReaderActivity::class.java).setData(uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        )
    }
}
