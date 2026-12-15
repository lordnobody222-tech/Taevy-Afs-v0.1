package com.meuport.afs

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.*
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import java.io.File
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity() {

    private var currentDir: File = Environment.getExternalStorageDirectory()
    private var viewingArchive: AfsArchive? = null
    private var viewingAfsFile: File? = null

    private lateinit var tvPathHeader: TextView
    private lateinit var listView: ListView
    private lateinit var miniProgressBar: LinearLayout
    private lateinit var tvMiniProgress: TextView

    private var progressDialog: AlertDialog? = null
    private var tvDialogTitle: TextView? = null
    private var tvDialogSub: TextView? = null
    private var progressBarWidget: ProgressBar? = null
    private var tvPercent: TextView? = null
    private var cancelFlag = AtomicBoolean(false)
    private var isTaskRunning = false

    private var pendingExtractAfs: File? = null
    private var pendingRebuildDir: File? = null

    private val folderPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { treeUri: Uri? ->
        if (treeUri == null) return@registerForActivityResult
        val destPath = resolveFolderPath(treeUri)
        val afs = pendingExtractAfs
        pendingExtractAfs = null
        if (destPath != null && afs != null) {
            startExtractTask(afs, File(destPath))
        } else {
            toast("Não foi possível aceder à pasta escolhida.")
        }
    }

    private val refAfsPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val srcDir = pendingRebuildDir
        pendingRebuildDir = null
        if (srcDir != null) {
            val refFile = copyUriToTemp(uri)
            if (refFile != null) {
                startRebuildTask(refFile, srcDir)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestStoragePermissionIfNeeded()

        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(36, 36, 36, 20)
            setBackgroundColor(Color.BLACK)
        }

        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvAppName = TextView(this).apply {
            text = "Taevy AFS"
            setTextColor(Color.WHITE)
            textSize = 22f
            setTypeface(null, Typeface.BOLD)
        }

        val tvSubtitle = TextView(this).apply {
            text = "Gerenciador & Editor AFS"
            setTextColor(Color.parseColor("#8899AA"))
            textSize = 12f
        }

        titleCol.addView(tvAppName)
        titleCol.addView(tvSubtitle)

        val btnNewFolder = createBlueGradientButton("+ Pasta").apply {
            setOnClickListener { showCreateFolderDialog() }
        }

        header.addView(titleCol)
        header.addView(btnNewFolder)

        val pathBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 16, 24, 16)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#0A0F18"))
                setStroke(2, Color.parseColor("#132644"))
            }
        }

        val btnUp = TextView(this).apply {
            text = "◀"
            setTextColor(Color.parseColor("#3B82F6"))
            textSize = 16f
            setPadding(16, 8, 24, 8)
            setOnClickListener { navigateUp() }
        }

        tvPathHeader = TextView(this).apply {
            setTextColor(Color.parseColor("#D0E2FF"))
            textSize = 13f
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        pathBar.addView(btnUp)
        pathBar.addView(tvPathHeader)

        listView = ListView(this).apply {
            setBackgroundColor(Color.BLACK)
            dividerHeight = 1
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        miniProgressBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 24, 32, 24)
            visibility = View.GONE
            background = makeBlueGradientDrawable()
            setOnClickListener {
                progressDialog?.show()
                visibility = View.GONE
            }
        }

        tvMiniProgress = TextView(this).apply {
            text = "Tarefa em segundo plano... (Toque para abrir)"
            setTextColor(Color.WHITE)
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
        }
        miniProgressBar.addView(tvMiniProgress)

        root.addView(header)
        root.addView(pathBar)
        root.addView(listView)
        root.addView(miniProgressBar)

        setContentView(root)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (viewingArchive != null || currentDir.parentFile != null) {
                    navigateUp()
                } else {
                    finish()
                }
            }
        })

        refreshList()
    }

    private fun navigateUp() {
        if (viewingArchive != null) {
            viewingArchive = null
            viewingAfsFile = null
            refreshList()
            return
        }
        val parent = currentDir.parentFile
        if (parent != null && parent.canRead()) {
            currentDir = parent
            refreshList()
        }
    }

    private fun refreshList() {
        val archive = viewingArchive
        val afsFile = viewingAfsFile

        if (archive != null && afsFile != null) {
            tvPathHeader.text = "📦 ${afsFile.name} (${archive.entries.size} itens)"
            val validEntries = archive.entries.filter { !it.isNull }
            listView.adapter = object : BaseAdapter() {
                override fun getCount() = validEntries.size
                override fun getItem(pos: Int) = validEntries[pos]
                override fun getItemId(pos: Int) = pos.toLong()
                override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
                    val entry = validEntries[pos]
                    return buildRowView(
                        icon = "📄",
                        title = entry.sanitizedName,
                        subtitle = "ID #${entry.index}  •  ${formatSize(entry.size)}",
                        highlightBorder = false
                    )
                }
            }
            listView.setOnItemClickListener { _, _, pos, _ ->
                val entry = validEntries[pos]
                showInternalEntryMenu(afsFile, archive, entry)
            }
            return
        }

        tvPathHeader.text = currentDir.absolutePath
        val rawFiles = currentDir.listFiles()?.toList() ?: emptyList()
        val sorted = rawFiles.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase(Locale.ROOT) }))

        listView.adapter = object : BaseAdapter() {
            override fun getCount() = sorted.size
            override fun getItem(pos: Int) = sorted[pos]
            override fun getItemId(pos: Int) = pos.toLong()
            override fun getView(pos: Int, convertView: View?, parent: ViewGroup?): View {
                val f = sorted[pos]
                val isAfs = !f.isDirectory && f.name.endsWith(".img", ignoreCase = true)
                val icon = when {
                    f.isDirectory -> "📁"
                    isAfs -> "🗜️"
                    else -> "📄"
                }
                val sub = when {
                    f.isDirectory -> "Pasta"
                    isAfs -> "${formatSize(f.length())}  •  Arquivo AFS (.img)"
                    else -> formatSize(f.length())
                }
                return buildRowView(icon, f.name, sub, highlightBorder = isAfs)
            }
        }

        listView.setOnItemClickListener { _, _, pos, _ ->
            val file = sorted[pos]
            if (file.isDirectory) {
                showFolderMenuOrEnter(file)
            } else if (file.name.endsWith(".img", ignoreCase = true)) {
                showAfsContextMenu(file)
            } else {
                showGenericFileMenu(file)
            }
        }

        listView.setOnItemLongClickListener { _, _, pos, _ ->
            val file = sorted[pos]
            if (file.isDirectory) {
                showFolderOptionsDialog(file)
                true
            } else {
                false
            }
        }
    }

    private fun buildRowView(icon: String, title: String, subtitle: String, highlightBorder: Boolean): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 24, 32, 24)
            if (highlightBorder) {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#070D17"))
                    setStroke(2, Color.parseColor("#1D4ED8"))
                }
            } else {
                setBackgroundColor(Color.BLACK)
            }
        }

        val tvIcon = TextView(this).apply {
            text = icon
            textSize = 22f
            setPadding(0, 0, 28, 0)
        }

        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvTitle = TextView(this).apply {
            text = title
            setTextColor(Color.WHITE)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
        }

        val tvSub = TextView(this).apply {
            text = subtitle
            setTextColor(Color.parseColor("#7A8FA6"))
            textSize = 12f
        }

        textCol.addView(tvTitle)
        textCol.addView(tvSub)
        row.addView(tvIcon)
        row.addView(textCol)
        return row
    }

    private fun showAfsContextMenu(afsFile: File) {
        val baseName = afsFile.nameWithoutExtension
        val options = arrayOf(
            "👁️  Ver (Explorar conteúdo)",
            "📂  Extrair aqui",
            "📁  Extrair para $baseName/",
            "📤  Extrair e escolher pasta...",
            "✏️  Renomear",
            "⚙️  Gerar novo .img (AFS)"
        )

        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("${afsFile.name} (${formatSize(afsFile.length())})")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> openAfsViewer(afsFile)
                    1 -> startExtractTask(afsFile, currentDir)
                    2 -> startExtractTask(afsFile, File(currentDir, baseName))
                    3 -> {
                        pendingExtractAfs = afsFile
                        folderPickerLauncher.launch(null)
                    }
                    4 -> showRenameDialog(afsFile)
                    5 -> {
                        val folderCandidate = File(currentDir, baseName)
                        if (folderCandidate.exists() && folderCandidate.isDirectory) {
                            startRebuildTask(afsFile, folderCandidate)
                        } else {
                            toast("Extraia primeiro para '$baseName/' ou mantenha longo toque na pasta extraída para gerar o .img.")
                        }
                    }
                }
            }
            .show()
    }

    private fun showFolderMenuOrEnter(dir: File) {
        currentDir = dir
        refreshList()
    }

    private fun showFolderOptionsDialog(dir: File) {
        val options = arrayOf(
            "📂  Abrir pasta",
            "⚙️  Gerar novo .img (AFS) desta pasta",
            "✏️  Renomear pasta"
        )
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle(dir.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> {
                        currentDir = dir
                        refreshList()
                    }
                    1 -> {
                        val sameNameImg = File(dir.parentFile, "${dir.name}.img")
                        if (sameNameImg.exists()) {
                            startRebuildTask(sameNameImg, dir)
                        } else {
                            pendingRebuildDir = dir
                            toast("Selecione o ficheiro .img original de referência:")
                            refAfsPickerLauncher.launch(arrayOf("*/*"))
                        }
                    }
                    2 -> showRenameDialog(dir)
                }
            }
            .show()
    }

    private fun showGenericFileMenu(file: File) {
        val options = arrayOf("✏️  Renomear")
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle(file.name)
            .setItems(options) { _, _ -> showRenameDialog(file) }
            .show()
    }

    private fun showInternalEntryMenu(afsFile: File, archive: AfsArchive, entry: AfsEntryInfo) {
        val options = arrayOf(
            "📂  Extrair este ficheiro aqui (${currentDir.name}/)",
            "📁  Extrair este ficheiro para ${afsFile.nameWithoutExtension}/"
        )
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("${entry.sanitizedName} (${formatSize(entry.size)})")
            .setItems(options) { _, which ->
                val destDir = if (which == 0) currentDir else File(currentDir, afsFile.nameWithoutExtension)
                Thread {
                    try {
                        val extracted = archive.extractSingleEntry(entry, destDir)
                        runOnUiThread {
                            toast("Extraído: ${extracted?.absolutePath}")
                        }
                    } catch (e: Exception) {
                        runOnUiThread { toast("Erro: ${e.message}") }
                    }
                }.start()
            }
            .show()
    }

    private fun openAfsViewer(afsFile: File) {
        Thread {
            try {
                val archive = AfsArchive(afsFile)
                archive.inspect()
                runOnUiThread {
                    viewingAfsFile = afsFile
                    viewingArchive = archive
                    refreshList()
                }
            } catch (e: Exception) {
                runOnUiThread { toast("Erro ao abrir AFS: ${e.message}") }
            }
        }.start()
    }

    private fun showRenameDialog(target: File) {
        val input = EditText(this).apply {
            setText(target.name)
            setTextColor(Color.WHITE)
            setSelection(target.name.length)
        }
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Renomear")
            .setView(input)
            .setPositiveButton("Guardar") { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty() && newName != target.name) {
                    val dest = File(target.parentFile, newName)
                    if (target.renameTo(dest)) {
                        toast("Renomeado para $newName")
                        refreshList()
                    } else {
                        toast("Falha ao renomear.")
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showCreateFolderDialog() {
        val input = EditText(this).apply {
            hint = "Nome da nova pasta"
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
        }
        AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setTitle("Nova pasta")
            .setView(input)
            .setPositiveButton("Criar") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val newDir = File(currentDir, name)
                    if (newDir.mkdirs()) {
                        refreshList()
                    } else {
                        toast("Não foi possível criar a pasta.")
                    }
                }
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showProgressModal(titleText: String, fileName: String) {
        cancelFlag.set(false)
        isTaskRunning = true
        miniProgressBar.visibility = View.GONE

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(44, 36, 44, 36)
            setBackgroundColor(Color.parseColor("#080C14"))
        }

        tvDialogTitle = TextView(this).apply {
            text = titleText
            setTextColor(Color.WHITE)
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
        }

        tvDialogSub = TextView(this).apply {
            text = fileName
            setTextColor(Color.parseColor("#9BB2CC"))
            textSize = 13f
            setPadding(0, 12, 0, 20)
        }

        progressBarWidget = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
        }

        tvPercent = TextView(this).apply {
            text = "0%"
            setTextColor(Color.WHITE)
            textSize = 13f
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, 8, 0, 16)
        }

        val chkKeepScreenOn = CheckBox(this).apply {
            text = "Manter a tela ligada"
            setTextColor(Color.WHITE)
            isChecked = true
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            setOnCheckedChangeListener { _, checked ->
                if (checked) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 24, 0, 0)
        }

        val btnHide = createBlueGradientButton("OCULTAR").apply {
            setOnClickListener {
                progressDialog?.hide()
                if (isTaskRunning) {
                    miniProgressBar.visibility = View.VISIBLE
                }
            }
        }

        val btnCancel = Button(this).apply {
            text = "CANCELAR"
            setTextColor(Color.parseColor("#FF6B6B"))
            setBackgroundColor(Color.parseColor("#1A0D12"))
            setOnClickListener {
                cancelFlag.set(true)
                tvDialogSub?.text = "A cancelar..."
            }
        }

        btnRow.addView(btnHide)
        btnRow.addView(Space(this).apply { minimumWidth = 24 })
        btnRow.addView(btnCancel)

        container.addView(tvDialogTitle)
        container.addView(tvDialogSub)
        container.addView(progressBarWidget)
        container.addView(tvPercent)
        container.addView(chkKeepScreenOn)
        container.addView(btnRow)

        progressDialog = AlertDialog.Builder(this, AlertDialog.THEME_DEVICE_DEFAULT_DARK)
            .setView(container)
            .setCancelable(false)
            .create()
        progressDialog?.show()
    }

    private fun updateProgressModal(current: Int, total: Int, entryName: String) {
        val pct = if (total > 0) ((current * 100L) / total).toInt() else 0
        progressBarWidget?.progress = pct
        tvPercent?.text = "$pct%"
        tvDialogSub?.text = "Processando: $entryName ($current / $total)"
        tvMiniProgress.text = "A processar: $pct% ($current/$total) • Toque para ver"
    }

    private fun finishProgressModal(message: String) {
        isTaskRunning = false
        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        miniProgressBar.visibility = View.GONE
        progressDialog?.dismiss()
        progressDialog = null
        toast(message)
        refreshList()
    }

    private fun startExtractTask(afsFile: File, destDir: File) {
        showProgressModal("A extrair...", afsFile.name)
        Thread {
            try {
                val archive = AfsArchive(afsFile)
                val completed = archive.extractAllTo(
                    outputDir = destDir,
                    isCancelled = { cancelFlag.get() }
                ) { cur, tot, name ->
                    runOnUiThread { updateProgressModal(cur, tot, name) }
                }
                runOnUiThread {
                    if (completed) {
                        finishProgressModal("Extração concluída em ${destDir.name}/")
                    } else {
                        finishProgressModal("Extração cancelada pelo utilizador.")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { finishProgressModal("Erro na extração: ${e.message}") }
            }
        }.start()
    }

    private fun startRebuildTask(refAfsFile: File, sourceDir: File) {
        showProgressModal("A gerar novo .img...", sourceDir.name)
        Thread {
            try {
                val archive = AfsArchive(refAfsFile)
                val outAfs = File(sourceDir.parentFile ?: currentDir, "novo_${refAfsFile.name}")
                val completed = archive.rebuildFromDirectory(
                    inputDir = sourceDir,
                    outputAfsFile = outAfs,
                    isCancelled = { cancelFlag.get() }
                ) { cur, tot, name ->
                    runOnUiThread { updateProgressModal(cur, tot, name) }
                }
                runOnUiThread {
                    if (completed) {
                        finishProgressModal("Criado: ${outAfs.name}")
                    } else {
                        outAfs.delete()
                        finishProgressModal("Reconstrução cancelada.")
                    }
                }
            } catch (e: Exception) {
                runOnUiThread { finishProgressModal("Erro ao gerar .img: ${e.message}") }
            }
        }.start()
    }

    private fun makeBlueGradientDrawable(): GradientDrawable {
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#0052CC"), Color.parseColor("#00266B"))
        ).apply {
            cornerRadius = 18f
            setStroke(2, Color.parseColor("#2563EB"))
        }
    }

    private fun createBlueGradientButton(label: String): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 12f
            setTypeface(null, Typeface.BOLD)
            background = makeBlueGradientDrawable()
            setPadding(28, 12, 28, 12)
        }
    }

    private fun requestStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (_: Exception) {
                startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
            }
        }
    }

    private fun resolveFolderPath(treeUri: Uri): String? {
        val docId = DocumentsContract.getTreeDocumentId(treeUri)
        val parts = docId.split(":")
        return if (parts.size == 2 && parts[0].equals("primary", ignoreCase = true)) {
            "/storage/emulated/0/${parts[1]}"
        } else null
    }

    private fun copyUriToTemp(uri: Uri): File? {
        return try {
            val tmp = File(cacheDir, "ref_temp.img")
            contentResolver.openInputStream(uri)?.use { input ->
                tmp.outputStream().use { output -> input.copyTo(output) }
            }
            tmp
        } catch (_: Exception) {
            null
        }
    }

    private fun formatSize(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024) return String.format(Locale.ROOT, "%.1f KB", kb)
        val mb = kb / 1024.0
        if (mb < 1024) return String.format(Locale.ROOT, "%.2f MB", mb)
        val gb = mb / 1024.0
        return String.format(Locale.ROOT, "%.2f GB", gb)
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }
}