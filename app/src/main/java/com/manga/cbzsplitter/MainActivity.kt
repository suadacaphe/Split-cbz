package com.manga.cbzsplitter

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import com.manga.cbzsplitter.databinding.ActivityMainBinding
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private var inputFileUri: Uri? = null
    private var outputTreeUri: Uri? = null

    private val imageExts = setOf("jpg", "jpeg", "png", "webp", "gif", "bmp")

    private val pickFileLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            inputFileUri = uri
            val name = DocumentFile.fromSingleUri(this, uri)?.name ?: uri.lastPathSegment
            binding.tvSelectedFile.text = "File: $name"
        }
    }

    private val pickFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
            outputTreeUri = uri
            val name = DocumentFile.fromTreeUri(this, uri)?.name ?: uri.toString()
            binding.tvSelectedFolder.text = "Thư mục lưu: $name"
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnPickFile.setOnClickListener {
            pickFileLauncher.launch(arrayOf("*/*"))
        }

        binding.btnPickFolder.setOnClickListener {
            pickFolderLauncher.launch(null)
        }

        binding.btnStart.setOnClickListener {
            val inUri = inputFileUri
            val outUri = outputTreeUri
            if (inUri == null || outUri == null) {
                appendLog("Vui lòng chọn cả file nguồn và thư mục lưu.")
                return@setOnClickListener
            }
            val targetPages = binding.etPagesPerPart.text.toString().toIntOrNull() ?: 1000
            if (targetPages <= 0) {
                appendLog("Số trang phải lớn hơn 0.")
                return@setOnClickListener
            }
            startSplitting(inUri, outUri, targetPages)
        }
    }

    private fun startSplitting(inUri: Uri, outUri: Uri, targetPages: Int) {
        binding.btnStart.isEnabled = false
        binding.progressBar.visibility = View.VISIBLE
        binding.progressBar.isIndeterminate = true
        binding.tvLog.text = "Đang quét cấu trúc file...\n"

        CoroutineScope(Dispatchers.IO).launch {
            try {
                val srcDoc = DocumentFile.fromSingleUri(this@MainActivity, inUri)
                val rawName = srcDoc?.name ?: "manga.cbz"
                val baseName = rawName.substringBeforeLast(".")
                val outRoot = DocumentFile.fromTreeUri(this@MainActivity, outUri)
                    ?: throw IllegalStateException("Không mở được thư mục lưu.")

                // Pass 1: Check whether archive contains .jpg/.jpeg and .png
                var hasJpg = false
                var hasPng = false
                var totalImages = 0

                contentResolver.openInputStream(inUri)?.use { raw ->
                    ZipInputStream(BufferedInputStream(raw, 65536)).use { zin ->
                        var entry = zin.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val ext = entry.name.substringAfterLast('.', "").lowercase()
                                if (ext in imageExts) {
                                    totalImages++
                                    if (ext == "jpg" || ext == "jpeg") hasJpg = true
                                    if (ext == "png") hasPng = true
                                }
                            }
                            zin.closeEntry()
                            entry = zin.nextEntry
                        }
                    }
                }

                val useChapterPngRule = hasJpg && hasPng
                withContext(Dispatchers.Main) {
                    binding.progressBar.isIndeterminate = false
                    binding.progressBar.max = totalImages.coerceAtLeast(1)
                    binding.progressBar.progress = 0
                    val modeMsg = if (useChapterPngRule) {
                        "Tìm thấy $totalImages ảnh (có .jpg + .png): cắt >$targetPages trang và dừng ở .png."
                    } else {
                        "Tìm thấy $totalImages ảnh (không có .jpg hoặc thiếu .png): cắt đúng $targetPages trang/phần."
                    }
                    appendLog(modeMsg)
                }

                // Pass 2: Stream from beginning into CBZ parts
                var partNum = 1
                var countInPart = 0
                var processed = 0
                var currentZipOut: ZipOutputStream? = null
                val buffer = ByteArray(65536)

                fun openNextPart(): ZipOutputStream {
                    val partName = "%s_part%03d.cbz".format(baseName, partNum)
                    outRoot.findFile(partName)?.delete()
                    val partFile = outRoot.createFile("application/x-cbz", partName)
                        ?: throw IllegalStateException("Không tạo được file $partName")
                    val os = contentResolver.openOutputStream(partFile.uri)
                        ?: throw IllegalStateException("Không ghi được file $partName")
                    return ZipOutputStream(BufferedOutputStream(os, 65536)).apply {
                        setLevel(Deflater.NO_COMPRESSION)
                    }
                }

                fun closeCurrentPart() {
                    currentZipOut?.let { zout ->
                        zout.finish()
                        zout.close()
                        val finishedPart = partNum
                        val finishedCount = countInPart
                        runOnUiThread {
                            appendLog("Đã tạo: ${baseName}_part%03d.cbz ($finishedCount trang)".format(finishedPart))
                        }
                        partNum++
                        countInPart = 0
                    }
                    currentZipOut = null
                }

                contentResolver.openInputStream(inUri)?.use { raw ->
                    ZipInputStream(BufferedInputStream(raw, 65536)).use { zin ->
                        var entry = zin.nextEntry
                        while (entry != null) {
                            if (!entry.isDirectory) {
                                val ext = entry.name.substringAfterLast('.', "").lowercase()
                                if (ext in imageExts) {
                                    if (currentZipOut == null) {
                                        currentZipOut = openNextPart()
                                    }
                                    val zout = currentZipOut!!
                                    zout.putNextEntry(ZipEntry(entry.name))
                                    var read: Int
                                    while (zin.read(buffer).also { read = it } != -1) {
                                        zout.write(buffer, 0, read)
                                    }
                                    zout.closeEntry()

                                    countInPart++
                                    processed++

                                    if (processed % 50 == 0 || processed == totalImages) {
                                        val p = processed
                                        runOnUiThread { binding.progressBar.progress = p }
                                    }

                                    val shouldClose = if (useChapterPngRule) {
                                        countInPart > targetPages && ext == "png"
                                    } else {
                                        countInPart >= targetPages
                                    }
                                    if (shouldClose) {
                                        closeCurrentPart()
                                    }
                                }
                            }
                            zin.closeEntry()
                            entry = zin.nextEntry
                        }
                    }
                }

                if (countInPart > 0) {
                    closeCurrentPart()
                }

                withContext(Dispatchers.Main) {
                    appendLog("Hoàn tất!")
                    binding.btnStart.isEnabled = true
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    appendLog("Lỗi: ${e.message}")
                    binding.btnStart.isEnabled = true
                }
            }
        }
    }

    private fun appendLog(msg: String) {
        binding.tvLog.append("$msg\n")
    }
}
