package com.examstudio.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Exam Studio — 100% Offline Indian Government Exam Photo, Signature, Thumbprint, PDF & Preset Studio.
 * Zero internet permissions, zero external dependencies, zero watermarks, zero ads.
 */
class MainActivity : Activity() {

    private enum class Tab(val label: String) {
        PHOTO("Photo"),
        SIGN("Sign"),
        PDF("PDF & Scan"),
        PRESETS("Presets"),
        SAVED("Saved")
    }

    private enum class SignSubMode(val label: String) {
        PAD("Draw Pad"),
        PAPER("Paper Sign"),
        THUMB("Thumb Clean")
    }

    private enum class PdfSubMode(val label: String) {
        PDF_BUILDER("Image → PDF"),
        PASSPORT_SHEET("Passport Sheet")
    }

    private enum class DimUnit(val label: String) {
        PX("px"), CM("cm"), MM("mm")
    }

    private enum class SizeUnit(val label: String, val mult: Long) {
        KB("KB", 1024L),
        MB("MB", 1024L * 1024L)
    }

    companion object {
        private const val REQ_PICK_PHOTO = 101
        private const val REQ_CAMERA_PHOTO = 102
        private const val REQ_PICK_SIGN = 103
        private const val REQ_CAMERA_SIGN = 104
        private const val REQ_PICK_PDF_IMAGES = 105
        private const val REQ_PICK_EXISTING_PDF = 106
        private const val REQ_PICK_SHEET_PHOTO = 107
        private const val REQ_PERM_CAMERA = 201
        private const val REQ_PERM_STORAGE = 202
    }

    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeTab = Tab.PHOTO
    private var pendingCameraFile: File? = null
    private var pendingCameraReq = 0

    // Root views
    private lateinit var contentHost: FrameLayout
    private lateinit var loadingOverlay: FrameLayout
    private lateinit var loadingText: TextView
    private lateinit var navButtons: MutableMap<Tab, TextView>

    // ===== PHOTO TAB STATE =====
    private var photoSource: ImageSizeEngine.LoadedSource? = null
    private var photoResult: ImageSizeEngine.ProcessResult? = null
    private var photoSizeMode = ImageSizeEngine.SizeMode.AUTO_FIT
    private var photoFormat = ImageSizeEngine.OutputFormat.JPG
    private var photoSizeUnit = SizeUnit.KB
    private var photoTargetValueText = "35"
    private var photoDimUnit = DimUnit.PX
    private var photoDpi = 200
    private var photoWidthText = ""
    private var photoHeightText = ""
    private var photoRotation = 0
    private var photoFlipH = false
    private var photoCropRatio = ImageSizeEngine.CropRatio.FREE
    private var photoDopEnabled = false
    private var photoDopName = ""
    private var photoDopDate = ""
    private var photoLastSaved: SavedStore.SavedItem? = null

    // ===== SIGN TAB STATE =====
    private var signSubMode = SignSubMode.PAD
    private var signPadView: SignaturePadView? = null
    private var signPaperSource: ImageSizeEngine.LoadedSource? = null
    private var signCleanedPreview: Bitmap? = null
    private var signResult: ImageSizeEngine.ProcessResult? = null
    private var signInkColor = Color.parseColor("#0A0A0A")
    private var signThickness = 9
    private var signAutoTrim = true
    private var signBrightness = 15
    private var signContrast = 35
    private var signPreserveHue = true
    private var signFormat = ImageSizeEngine.OutputFormat.JPG
    private var signSizeMode = ImageSizeEngine.SizeMode.AUTO_FIT
    private var signTargetKbText = "15"
    private var signWidthText = ""
    private var signHeightText = ""

    // ===== PDF & PASSPORT SHEET STATE =====
    private var pdfSubMode = PdfSubMode.PDF_BUILDER
    private val pdfPages = mutableListOf<Bitmap>()
    private var pdfBwScan = false
    private var pdfTargetUnit = SizeUnit.KB
    private var pdfTargetText = "200"
    private var pdfLastSaved: SavedStore.SavedItem? = null
    private var sheetPhoto: Bitmap? = null
    private var sheetPaper = PdfStudioEngine.SheetPaper.PHOTO_4X6
    private var sheetCount = 8
    private var sheetPreview: Bitmap? = null

    // ===== PRESETS TAB STATE =====
    private var presetFilter = "All"

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        navButtons = mutableMapOf()
        buildShell()
        switchTab(Tab.PHOTO)
    }

    override fun onDestroy() {
        super.onDestroy()
        executor.shutdownNow()
    }

    private fun buildShell() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(UiKit.BG_BASE)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        // Top Bar
        val header = UiKit.row(this).apply {
            setBackgroundColor(0xFF0A0F1A.toInt())
            setPadding(UiKit.dp(this@MainActivity, 16), UiKit.dp(this@MainActivity, 12), UiKit.dp(this@MainActivity, 16), UiKit.dp(this@MainActivity, 12))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = UiKit.weightLp(1f)
        }
        titleCol.addView(UiKit.label(this, "Exam Studio", 19f, UiKit.TEXT_PRIMARY, true))
        titleCol.addView(UiKit.label(this, "Photo, Signature, Thumb & PDF Toolkit", 11f, UiKit.TEXT_SECONDARY))
        header.addView(titleCol)

        val offlineBadge = TextView(this).apply {
            text = "100% OFFLINE"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setTextColor(UiKit.EMERALD)
            background = UiKit.roundedBg(0xFF064E3B.toInt(), 8, this@MainActivity, UiKit.EMERALD, 1)
            setPadding(UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 4))
        }
        header.addView(offlineBadge)
        root.addView(header)

        // Subtle divider
        root.addView(View(this).apply {
            setBackgroundColor(UiKit.BORDER)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this@MainActivity, 1))
        })

        // Content container + loading overlay
        val frame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        contentHost = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        frame.addView(contentHost)

        loadingOverlay = FrameLayout(this).apply {
            setBackgroundColor(0xAA070A10.toInt())
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            val box = LinearLayout(this@MainActivity).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = UiKit.roundedBg(UiKit.BG_CARD, 16, this@MainActivity, UiKit.BORDER, 1)
                setPadding(UiKit.dp(this@MainActivity, 28), UiKit.dp(this@MainActivity, 20), UiKit.dp(this@MainActivity, 28), UiKit.dp(this@MainActivity, 20))
                addView(ProgressBar(this@MainActivity))
                loadingText = UiKit.label(this@MainActivity, "Processing...", 13f, UiKit.TEXT_PRIMARY, true).apply {
                    setPadding(0, UiKit.dp(this@MainActivity, 10), 0, 0)
                }
                addView(loadingText)
            }
            addView(box, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        frame.addView(loadingOverlay)
        root.addView(frame)

        // Bottom Navigation
        root.addView(View(this).apply {
            setBackgroundColor(UiKit.BORDER)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this@MainActivity, 1))
        })
        val bottomBar = UiKit.row(this).apply {
            setBackgroundColor(0xFF0A0F1A.toInt())
            setPadding(UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 6), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 8))
        }
        for (tab in Tab.values()) {
            val btn = TextView(this).apply {
                text = tab.label
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setPadding(UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 10), UiKit.dp(this@MainActivity, 4), UiKit.dp(this@MainActivity, 10))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { switchTab(tab) }
            }
            navButtons[tab] = btn
            bottomBar.addView(btn)
        }
        root.addView(bottomBar)

        setContentView(root)
    }

    private fun switchTab(tab: Tab) {
        activeTab = tab
        for ((t, btn) in navButtons) {
            val active = t == tab
            btn.setTextColor(if (active) UiKit.EMERALD else UiKit.TEXT_SECONDARY)
            btn.typeface = Typeface.create(Typeface.SANS_SERIF, if (active) Typeface.BOLD else Typeface.NORMAL)
            btn.background = if (active) UiKit.roundedBg(0xFF0C231D.toInt(), 10, this, 0xFF14533F.toInt(), 1) else null
        }
        renderActiveTab()
    }

    private fun renderActiveTab() {
        contentHost.removeAllViews()
        val scroll = ScrollView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.dp(this@MainActivity, 14)
            setPadding(p, p, p, UiKit.dp(this@MainActivity, 24))
        }
        when (activeTab) {
            Tab.PHOTO -> buildPhotoTab(body)
            Tab.SIGN -> buildSignTab(body)
            Tab.PDF -> buildPdfTab(body)
            Tab.PRESETS -> buildPresetsTab(body)
            Tab.SAVED -> buildSavedTab(body)
        }
        scroll.addView(body)
        contentHost.addView(scroll)
    }

    private fun showLoading(msg: String) {
        mainHandler.post {
            loadingText.text = msg
            loadingOverlay.visibility = View.VISIBLE
        }
    }

    private fun hideLoading() {
        mainHandler.post {
            loadingOverlay.visibility = View.GONE
        }
    }

    private fun toast(msg: String) {
        mainHandler.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
    }

    // =========================================================================
    // TAB 1: PHOTO & EXACT SIZE STUDIO
    // =========================================================================
    private fun buildPhotoTab(root: LinearLayout) {
        // Picker card
        val pickCard = UiKit.card(this)
        pickCard.addView(UiKit.sectionTitle(this, "1. Select Photo (Gallery or Camera)"))
        val pickRow = UiKit.row(this)
        pickRow.addView(UiKit.primaryButton(this, "Pick Gallery", UiKit.EMERALD) {
            launchGallery(REQ_PICK_PHOTO, multiple = false)
        }.apply { layoutParams = UiKit.weightLp(1f, 8, this@MainActivity) })
        pickRow.addView(UiKit.primaryButton(this, "Open Camera", UiKit.SKY) {
            launchCamera(REQ_CAMERA_PHOTO)
        }.apply { layoutParams = UiKit.weightLp(1f) })
        pickCard.addView(pickRow)
        if (photoSource == null) {
            pickCard.addView(UiKit.subtleNote(this, "Supports JPG, JPEG, PNG, WEBP up to 4096 px with EXIF rotation preserved."))
        }
        root.addView(pickCard)

        // Before -> After live preview card
        photoSource?.let { src ->
            val previewCard = UiKit.card(this)
            previewCard.addView(UiKit.sectionTitle(this, "Before → After Preview"))
            val previewRow = UiKit.row(this, Gravity.TOP)

            val beforeBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = UiKit.weightLp(1f, 8, this@MainActivity)
                background = UiKit.roundedBg(UiKit.BG_INPUT, 12, this@MainActivity, UiKit.BORDER, 1)
                setPadding(UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 8))
            }
            val beforeImg = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(ImageSizeEngine.makeSafePreview(src.bitmap, 450))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this@MainActivity, 145))
            }
            beforeBox.addView(beforeImg)
            beforeBox.addView(UiKit.label(this, "Original", 11f, UiKit.TEXT_SECONDARY, true))
            beforeBox.addView(UiKit.label(this, "${ImageSizeEngine.formatBytes(src.originalByteCount)} · ${src.originalWidth}×${src.originalHeight}", 10.5f, UiKit.TEXT_PRIMARY))

            val afterBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = UiKit.weightLp(1f)
                background = UiKit.roundedBg(UiKit.BG_INPUT, 12, this@MainActivity, UiKit.EMERALD, 1)
                setPadding(UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 8))
            }
            val res = photoResult
            val afterImg = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setImageBitmap(res?.previewBitmap ?: ImageSizeEngine.makeSafePreview(src.bitmap, 450))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this@MainActivity, 145))
            }
            afterBox.addView(afterImg)
            if (res != null) {
                afterBox.addView(UiKit.label(this, res.actionNote, 11f, UiKit.EMERALD, true))
                afterBox.addView(UiKit.label(this, "${ImageSizeEngine.formatBytes(res.bytes.size.toLong())} · ${res.finalWidth}×${res.finalHeight} · ${res.format.label}", 10.5f, UiKit.TEXT_PRIMARY))
            } else {
                afterBox.addView(UiKit.label(this, "Ready to process", 11f, UiKit.SKY, true))
                afterBox.addView(UiKit.label(this, "Tap Generate below", 10.5f, UiKit.TEXT_SECONDARY))
            }

            previewRow.addView(beforeBox)
            previewRow.addView(afterBox)
            previewCard.addView(previewRow)
            root.addView(previewCard)
        }

        // Size & Format card
        val sizeCard = UiKit.card(this)
        sizeCard.addView(UiKit.sectionTitle(this, "2. Exact Target File Size (Compress OR Increase)"))

        val (modeScroll, modeRow) = UiKit.chipStrip(this)
        for (m in ImageSizeEngine.SizeMode.values()) {
            val activeCol = if (m == ImageSizeEngine.SizeMode.INCREASE) UiKit.PURPLE else UiKit.EMERALD
            modeRow.addView(UiKit.chip(this, m.label, photoSizeMode == m, activeCol) {
                photoSizeMode = m
                renderActiveTab()
            })
        }
        sizeCard.addView(modeScroll)

        sizeCard.addView(UiKit.spacer(this, heightDp = 10))
        val targetRow = UiKit.row(this)
        val targetInput = UiKit.input(this, "Target (blank = keep)", decimal = true).apply {
            setText(photoTargetValueText)
            layoutParams = UiKit.weightLp(1f, 8, this@MainActivity)
            addTextChangedListener(simpleWatcher { photoTargetValueText = it })
        }
        targetRow.addView(targetInput)
        for (u in SizeUnit.values()) {
            targetRow.addView(UiKit.chip(this, u.label, photoSizeUnit == u, UiKit.SKY) {
                photoSizeUnit = u
                renderActiveTab()
            })
        }
        sizeCard.addView(targetRow)

        val quickValues = listOf(
            "10 KB" to (10 to SizeUnit.KB),
            "20 KB" to (20 to SizeUnit.KB),
            "50 KB" to (50 to SizeUnit.KB),
            "100 KB" to (100 to SizeUnit.KB),
            "200 KB" to (200 to SizeUnit.KB),
            "500 KB" to (500 to SizeUnit.KB),
            "1 MB" to (1 to SizeUnit.MB),
            "2 MB" to (2 to SizeUnit.MB),
            "5 MB" to (5 to SizeUnit.MB),
            "10 MB" to (10 to SizeUnit.MB),
            "20 MB" to (20 to SizeUnit.MB)
        )
        val (qScroll, qRow) = UiKit.chipStrip(this)
        for ((label, pair) in quickValues) {
            val active = photoTargetValueText == pair.first.toString() && photoSizeUnit == pair.second
            qRow.addView(UiKit.chip(this, label, active, UiKit.PURPLE) {
                photoTargetValueText = pair.first.toString()
                photoSizeUnit = pair.second
                renderActiveTab()
            })
        }
        sizeCard.addView(qScroll)

        sizeCard.addView(UiKit.spacer(this, heightDp = 10))
        sizeCard.addView(UiKit.label(this, "Output Format", 12f, UiKit.TEXT_SECONDARY, true))
        val (fmtScroll, fmtRow) = UiKit.chipStrip(this)
        for (fmt in ImageSizeEngine.OutputFormat.values()) {
            fmtRow.addView(UiKit.chip(this, fmt.label, photoFormat == fmt, UiKit.SKY) {
                photoFormat = fmt
                renderActiveTab()
            })
        }
        sizeCard.addView(fmtScroll)
        root.addView(sizeCard)

        // Dimensions & Crop card
        val dimCard = UiKit.card(this)
        dimCard.addView(UiKit.sectionTitle(this, "3. Dimensions, Crop & Rotate"))
        dimCard.addView(UiKit.subtleNote(this, "Leave blank to preserve Original Resolution & Ratio (never shrinks secretly)."))

        val (unitScroll, unitRow) = UiKit.chipStrip(this)
        for (u in DimUnit.values()) {
            unitRow.addView(UiKit.chip(this, u.label, photoDimUnit == u, UiKit.SKY) {
                photoDimUnit = u
                renderActiveTab()
            })
        }
        if (photoDimUnit != DimUnit.PX) {
            for (dpi in listOf(72, 150, 200, 300)) {
                unitRow.addView(UiKit.chip(this, "$dpi DPI", photoDpi == dpi, UiKit.PURPLE) {
                    photoDpi = dpi
                    renderActiveTab()
                })
            }
        }
        dimCard.addView(unitScroll)

        dimCard.addView(UiKit.spacer(this, heightDp = 8))
        val dimRow = UiKit.row(this)
        dimRow.addView(UiKit.input(this, "Width (${photoDimUnit.label})", decimal = true).apply {
            setText(photoWidthText)
            layoutParams = UiKit.weightLp(1f, 8, this@MainActivity)
            addTextChangedListener(simpleWatcher { photoWidthText = it })
        })
        dimRow.addView(UiKit.input(this, "Height (${photoDimUnit.label})", decimal = true).apply {
            setText(photoHeightText)
            layoutParams = UiKit.weightLp(1f, 8, this@MainActivity)
            addTextChangedListener(simpleWatcher { photoHeightText = it })
        })
        dimRow.addView(UiKit.secondaryButton(this, "Reset") {
            photoWidthText = ""
            photoHeightText = ""
            photoCropRatio = ImageSizeEngine.CropRatio.FREE
            photoRotation = 0
            photoFlipH = false
            renderActiveTab()
        })
        dimCard.addView(dimRow)

        val (cropScroll, cropRow) = UiKit.chipStrip(this)
        for (ratio in ImageSizeEngine.CropRatio.values()) {
            cropRow.addView(UiKit.chip(this, ratio.label, photoCropRatio == ratio, UiKit.EMERALD) {
                photoCropRatio = ratio
                renderActiveTab()
            })
        }
        dimCard.addView(cropScroll)

        dimCard.addView(UiKit.spacer(this, heightDp = 8))
        val xformRow = UiKit.row(this)
        xformRow.addView(UiKit.secondaryButton(this, "Rotate 90° (${photoRotation}°)") {
            photoRotation = (photoRotation + 90) % 360
            renderActiveTab()
        }.apply { layoutParams = UiKit.weightLp(1f, 8, this@MainActivity) })
        xformRow.addView(UiKit.secondaryButton(this, if (photoFlipH) "Flipped ✓" else "Flip Horizontal") {
            photoFlipH = !photoFlipH
            renderActiveTab()
        }.apply { layoutParams = UiKit.weightLp(1f) })
        dimCard.addView(xformRow)
        root.addView(dimCard)

        // DOP Strip card
        val dopCard = UiKit.card(this)
        val dopCheck = CheckBox(this).apply {
            text = "Add Official Name & Date of Photo (DOP) Strip"
            setTextColor(UiKit.TEXT_PRIMARY)
            isChecked = photoDopEnabled
            setOnCheckedChangeListener { _, checked ->
                photoDopEnabled = checked
                renderActiveTab()
            }
        }
        dopCard.addView(dopCheck)
        if (photoDopEnabled) {
            dopCard.addView(UiKit.spacer(this, heightDp = 6))
            dopCard.addView(UiKit.input(this, "FULL NAME (e.g. RAHUL SHARMA)").apply {
                setText(photoDopName)
                addTextChangedListener(simpleWatcher { photoDopName = it })
            })
            dopCard.addView(UiKit.spacer(this, heightDp = 8))
            val dateRow = UiKit.row(this)
            dateRow.addView(UiKit.input(this, "DD-MM-YYYY").apply {
                setText(photoDopDate)
                layoutParams = UiKit.weightLp(1f, 8, this@MainActivity)
                addTextChangedListener(simpleWatcher { photoDopDate = it })
            })
            dateRow.addView(UiKit.secondaryButton(this, "Today's Date") {
                photoDopDate = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date())
                renderActiveTab()
            })
            dopCard.addView(dateRow)
        }
        root.addView(dopCard)

        // Action Buttons
        val actionCard = UiKit.card(this)
        actionCard.addView(UiKit.primaryButton(this, "Preview & Save to Gallery", UiKit.EMERALD) {
            processAndSavePhoto()
        })
        photoLastSaved?.let { saved ->
            actionCard.addView(UiKit.spacer(this, heightDp = 8))
            actionCard.addView(UiKit.label(this, "Saved: ${saved.displayName} (${ImageSizeEngine.formatBytes(saved.byteSize)})", 12f, UiKit.EMERALD, true))
            val shareRow = UiKit.row(this).apply { setPadding(0, UiKit.dp(this@MainActivity, 8), 0, 0) }
            shareRow.addView(UiKit.secondaryButton(this, "Open") { openSaved(saved) }.apply { layoutParams = UiKit.weightLp(1f, 8, this@MainActivity) })
            shareRow.addView(UiKit.secondaryButton(this, "Share") { shareSaved(saved) }.apply { layoutParams = UiKit.weightLp(1f) })
            actionCard.addView(shareRow)
        }
        root.addView(actionCard)
    }

    private fun processAndSavePhoto() {
        val src = photoSource
        if (src == null) {
            toast("Please select or capture a photo first.")
            return
        }
        val targetBytes = parseTargetBytes(photoTargetValueText, photoSizeUnit)
        val reqW = parseDimensionPx(photoWidthText, photoDimUnit, photoDpi)
        val reqH = parseDimensionPx(photoHeightText, photoDimUnit, photoDpi)

        val options = ImageSizeEngine.ProcessOptions(
            format = photoFormat,
            sizeMode = photoSizeMode,
            targetBytes = targetBytes,
            targetWidthPx = reqW,
            targetHeightPx = reqH,
            rotationDegrees = photoRotation,
            flipHorizontal = photoFlipH,
            cropRatio = photoCropRatio,
            dopEnabled = photoDopEnabled,
            dopName = photoDopName,
            dopDate = photoDopDate
        )

        showLoading("Processing photo...")
        executor.execute {
            try {
                val res = ImageSizeEngine.process(src.bitmap, src.originalBytes, src.detectedFormat, options)
                val fileName = "ExamPhoto_${System.currentTimeMillis()}.${res.format.ext}"
                val saved = SavedStore.saveImage(
                    this, res.bytes, fileName, res.format.mime,
                    res.format.label, res.finalWidth, res.finalHeight, res.previewBitmap
                )
                mainHandler.post {
                    photoResult = res
                    photoLastSaved = saved
                    hideLoading()
                    toast("${res.actionNote}: ${ImageSizeEngine.formatBytes(saved.byteSize)}")
                    renderActiveTab()
                }
            } catch (e: Throwable) {
                hideLoading()
                toast("Error: ${e.message ?: "Processing failed"}")
            }
        }
    }

    // =========================================================================
    // TAB 2: PRO SIGNATURE & THUMB STUDIO
    // =========================================================================
    private fun buildSignTab(root: LinearLayout) {
        val modeCard = UiKit.card(this)
        modeCard.addView(UiKit.sectionTitle(this, "Signature & Thumb Impression Studio"))
        val (modeScroll, modeRow) = UiKit.chipStrip(this)
        for (m in SignSubMode.values()) {
            modeRow.addView(UiKit.chip(this, m.label, signSubMode == m, UiKit.EMERALD) {
                signSubMode = m
                signResult = null
                renderActiveTab()
            })
        }
        modeCard.addView(modeScroll)
        root.addView(modeCard)

        if (signSubMode == SignSubMode.PAD) {
            val padCard = UiKit.card(this)
            val pad = signPadView ?: SignaturePadView(this).also {
                it.setInkColor(signInkColor)
                it.setStrokeThickness(signThickness.toFloat())
                signPadView = it
            }
            (pad.parent as? ViewGroup)?.removeView(pad)
            pad.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this, 220))
            pad.background = UiKit.roundedBg(Color.WHITE, 12, this, UiKit.BORDER, 1)
            padCard.addView(pad)

            padCard.addView(UiKit.spacer(this, heightDp = 10))
            val colorRow = UiKit.row(this)
            val inks = listOf(
                "Black" to Color.parseColor("#0A0A0A"),
                "Blue" to Color.parseColor("#1D4ED8"),
                "Dark Navy" to Color.parseColor("#0F172A")
            )
            for ((name, col) in inks) {
                colorRow.addView(UiKit.chip(this, name, signInkColor == col, UiKit.SKY) {
                    signInkColor = col
                    pad.setInkColor(col)
                    renderActiveTab()
                })
            }
            padCard.addView(colorRow)

            padCard.addView(UiKit.spacer(this, heightDp = 8))
            padCard.addView(UiKit.label(this, "Stroke Thickness: $signThickness px", 12f, UiKit.TEXT_SECONDARY))
            padCard.addView(SeekBar(this).apply {
                max = 22
                progress = (signThickness - 2).coerceIn(0, 22)
                setOnSeekBarChangeListener(simpleSeek { p ->
                    signThickness = p + 2
                    pad.setStrokeThickness(signThickness.toFloat())
                })
            })

            val toolRow = UiKit.row(this).apply { setPadding(0, UiKit.dp(this@MainActivity, 6), 0, 0) }
            toolRow.addView(UiKit.secondaryButton(this, "Undo") { pad.undo() }.apply { layoutParams = UiKit.weightLp(1f, 6, this@MainActivity) })
            toolRow.addView(UiKit.secondaryButton(this, "Redo") { pad.redo() }.apply { layoutParams = UiKit.weightLp(1f, 6, this@MainActivity) })
            toolRow.addView(UiKit.secondaryButton(this, "Clear") { pad.clear() }.apply { layoutParams = UiKit.weightLp(1f) })
            padCard.addView(toolRow)

            padCard.addView(CheckBox(this).apply {
                text = "Auto-trim extra white margins"
                setTextColor(UiKit.TEXT_PRIMARY)
                isChecked = signAutoTrim
                setOnCheckedChangeListener { _, checked -> signAutoTrim = checked }
            })
            root.addView(padCard)
        } else {
            val cleanCard = UiKit.card(this)
            val title = if (signSubMode == SignSubMode.THUMB) "Upload Thumbprint Paper Photo" else "Upload Signature Paper Photo"
            cleanCard.addView(UiKit.sectionTitle(this, title))
            val pickRow = UiKit.row(this)
            pickRow.addView(UiKit.primaryButton(this, "Pick Photo", UiKit.EMERALD) {
                launchGallery(REQ_PICK_SIGN, multiple = false)
            }.apply { layoutParams = UiKit.weightLp(1f, 8, this@MainActivity) })
            pickRow.addView(UiKit.primaryButton(this, "Camera", UiKit.SKY) {
                launchCamera(REQ_CAMERA_SIGN)
            }.apply { layoutParams = UiKit.weightLp(1f) })
            cleanCard.addView(pickRow)

            signPaperSource?.let { src ->
                cleanCard.addView(UiKit.spacer(this, heightDp = 10))
                val previewRow = UiKit.row(this)
                previewRow.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = UiKit.roundedBg(UiKit.BG_INPUT, 10, this@MainActivity, UiKit.BORDER, 1)
                    setImageBitmap(ImageSizeEngine.makeSafePreview(src.bitmap, 420))
                    layoutParams = LinearLayout.LayoutParams(0, UiKit.dp(this@MainActivity, 120), 1f).apply {
                        rightMargin = UiKit.dp(this@MainActivity, 8)
                    }
                })
                previewRow.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = UiKit.roundedBg(Color.WHITE, 10, this@MainActivity, UiKit.EMERALD, 1)
                    setImageBitmap(signCleanedPreview ?: ImageSizeEngine.makeSafePreview(src.bitmap, 420))
                    layoutParams = LinearLayout.LayoutParams(0, UiKit.dp(this@MainActivity, 120), 1f)
                })
                cleanCard.addView(previewRow)
            }

            cleanCard.addView(UiKit.spacer(this, heightDp = 10))
            cleanCard.addView(UiKit.label(this, "Shadow Removal (Brightness): $signBrightness", 12f, UiKit.TEXT_SECONDARY))
            cleanCard.addView(SeekBar(this).apply {
                max = 120
                progress = (signBrightness + 60).coerceIn(0, 120)
                setOnSeekBarChangeListener(simpleSeek { p -> signBrightness = p - 60 })
            })
            cleanCard.addView(UiKit.label(this, "Ink Crispness (Contrast): $signContrast", 12f, UiKit.TEXT_SECONDARY))
            cleanCard.addView(SeekBar(this).apply {
                max = 120
                progress = (signContrast + 30).coerceIn(0, 120)
                setOnSeekBarChangeListener(simpleSeek { p -> signContrast = p - 30 })
            })
            cleanCard.addView(CheckBox(this).apply {
                text = "Preserve blue/black ink color"
                setTextColor(UiKit.TEXT_PRIMARY)
                isChecked = signPreserveHue
                setOnCheckedChangeListener { _, checked -> signPreserveHue = checked }
            })
            cleanCard.addView(CheckBox(this).apply {
                text = "Auto-trim extra white margins"
                setTextColor(UiKit.TEXT_PRIMARY)
                isChecked = signAutoTrim
                setOnCheckedChangeListener { _, checked -> signAutoTrim = checked }
            })
            cleanCard.addView(UiKit.secondaryButton(this, "Clean Paper Background → #FFFFFF") {
                runPaperCleanPreview()
            })
            root.addView(cleanCard)
        }

        // Export Settings Card
        val exportCard = UiKit.card(this)
        exportCard.addView(UiKit.sectionTitle(this, "Export Settings (Supports Min KB Increase ↑)"))

        val (chipScroll, chipRow) = UiKit.chipStrip(this)
        val presets = listOf(
            "10–20 KB" to Triple("15", "", ""),
            "30–70 KB" to Triple("50", "", ""),
            "140×60" to Triple("15", "140", "60"),
            "350×150" to Triple("50", "350", "150")
        )
        for ((lbl, vals) in presets) {
            chipRow.addView(UiKit.chip(this, lbl, false, UiKit.PURPLE) {
                signTargetKbText = vals.first
                signWidthText = vals.second
                signHeightText = vals.third
                renderActiveTab()
            })
        }
        exportCard.addView(chipScroll)

        exportCard.addView(UiKit.spacer(this, heightDp = 8))
        val targetRow = UiKit.row(this)
        targetRow.addView(UiKit.input(this, "Target KB", decimal = true).apply {
            setText(signTargetKbText)
            layoutParams = UiKit.weightLp(1f, 8, this@MainActivity)
            addTextChangedListener(simpleWatcher { signTargetKbText = it })
        })
        targetRow.addView(UiKit.input(this, "W px", numeric = true).apply {
            setText(signWidthText)
            layoutParams = UiKit.weightLp(0.8f, 8, this@MainActivity)
            addTextChangedListener(simpleWatcher { signWidthText = it })
        })
        targetRow.addView(UiKit.input(this, "H px", numeric = true).apply {
            setText(signHeightText)
            layoutParams = UiKit.weightLp(0.8f)
            addTextChangedListener(simpleWatcher { signHeightText = it })
        })
        exportCard.addView(targetRow)

        val (mScroll, mRow) = UiKit.chipStrip(this)
        for (m in ImageSizeEngine.SizeMode.values()) {
            mRow.addView(UiKit.chip(this, m.label, signSizeMode == m, UiKit.EMERALD) {
                signSizeMode = m
                renderActiveTab()
            })
        }
        for (f in ImageSizeEngine.OutputFormat.values()) {
            mRow.addView(UiKit.chip(this, f.label, signFormat == f, UiKit.SKY) {
                signFormat = f
                renderActiveTab()
            })
        }
        exportCard.addView(mScroll)

        exportCard.addView(UiKit.spacer(this, heightDp = 10))
        exportCard.addView(UiKit.primaryButton(this, "Save ${if (signSubMode == SignSubMode.THUMB) "Thumbprint" else "Signature"}", UiKit.EMERALD) {
            exportAndSaveSign()
        })
        signResult?.let { res ->
            exportCard.addView(UiKit.subtleNote(this, "${res.actionNote}: ${ImageSizeEngine.formatBytes(res.bytes.size.toLong())} · ${res.finalWidth}×${res.finalHeight} · ${res.format.label}"))
        }
        root.addView(exportCard)
    }

    private fun runPaperCleanPreview() {
        val src = signPaperSource
        if (src == null) {
            toast("Pick a paper photo first.")
            return
        }
        showLoading("Removing shadows...")
        val mode = if (signSubMode == SignSubMode.THUMB) SignatureCleaner.CleanMode.THUMB_PRINT else SignatureCleaner.CleanMode.SIGNATURE
        executor.execute {
            val cleaned = SignatureCleaner.clean(src.bitmap, mode, signBrightness, signContrast, signPreserveHue, signAutoTrim)
            mainHandler.post {
                signCleanedPreview = cleaned
                hideLoading()
                toast("Paper cleaned to pure #FFFFFF")
                renderActiveTab()
            }
        }
    }

    private fun exportAndSaveSign() {
        val baseBitmap = if (signSubMode == SignSubMode.PAD) {
            signPadView?.exportBitmap(autoTrim = signAutoTrim, paddingPx = 22)
        } else {
            val src = signPaperSource?.bitmap
            if (src == null) null
            else signCleanedPreview ?: SignatureCleaner.clean(
                src,
                if (signSubMode == SignSubMode.THUMB) SignatureCleaner.CleanMode.THUMB_PRINT else SignatureCleaner.CleanMode.SIGNATURE,
                signBrightness, signContrast, signPreserveHue, signAutoTrim
            )
        }

        if (baseBitmap == null) {
            toast(if (signSubMode == SignSubMode.PAD) "Draw your signature first." else "Pick a paper photo first.")
            return
        }

        val targetBytes = parseTargetBytes(signTargetKbText, SizeUnit.KB)
        val reqW = signWidthText.trim().toIntOrNull()?.takeIf { it > 0 }
        val reqH = signHeightText.trim().toIntOrNull()?.takeIf { it > 0 }
        val options = ImageSizeEngine.ProcessOptions(
            format = signFormat,
            sizeMode = signSizeMode,
            targetBytes = targetBytes,
            targetWidthPx = reqW,
            targetHeightPx = reqH,
            preserveOriginalWhenUnedited = false
        )

        showLoading("Exporting...")
        executor.execute {
            try {
                val res = ImageSizeEngine.process(baseBitmap, null, null, options)
                val prefix = if (signSubMode == SignSubMode.THUMB) "ExamThumb" else "ExamSign"
                val saved = SavedStore.saveImage(
                    this, res.bytes, "${prefix}_${System.currentTimeMillis()}.${res.format.ext}",
                    res.format.mime, res.format.label, res.finalWidth, res.finalHeight, res.previewBitmap
                )
                mainHandler.post {
                    signResult = res
                    hideLoading()
                    toast("Saved ${ImageSizeEngine.formatBytes(saved.byteSize)} to Pictures/ExamStudio")
                    renderActiveTab()
                }
            } catch (e: Throwable) {
                hideLoading()
                toast("Export failed: ${e.message}")
            }
        }
    }

    // =========================================================================
    // TAB 3: PDF & SCAN + PASSPORT PHOTO SHEET
    // =========================================================================
    private fun buildPdfTab(root: LinearLayout) {
        val topCard = UiKit.card(this)
        topCard.addView(UiKit.sectionTitle(this, "PDF Studio & Passport Sheet"))
        val (subScroll, subRow) = UiKit.chipStrip(this)
        for (m in PdfSubMode.values()) {
            subRow.addView(UiKit.chip(this, m.label, pdfSubMode == m, UiKit.PURPLE) {
                pdfSubMode = m
                renderActiveTab()
            })
        }
        topCard.addView(subScroll)
        root.addView(topCard)

        if (pdfSubMode == PdfSubMode.PDF_BUILDER) {
            val addCard = UiKit.card(this)
            addCard.addView(UiKit.sectionTitle(this, "Add Document Pages or Import PDF"))
            val addRow = UiKit.row(this)
            addRow.addView(UiKit.primaryButton(this, "Add Photos", UiKit.EMERALD) {
                launchGallery(REQ_PICK_PDF_IMAGES, multiple = true)
            }.apply { layoutParams = UiKit.weightLp(1f, 8, this@MainActivity) })
            addRow.addView(UiKit.primaryButton(this, "Import PDF", UiKit.PURPLE) {
                val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
                    type = "application/pdf"
                    addCategory(Intent.CATEGORY_OPENABLE)
                }
                startActivityForResult(Intent.createChooser(intent, "Select PDF"), REQ_PICK_EXISTING_PDF)
            }.apply { layoutParams = UiKit.weightLp(1f) })
            addCard.addView(addRow)
            addCard.addView(CheckBox(this).apply {
                text = "Auto-enhance B&W document scan filter"
                setTextColor(UiKit.TEXT_PRIMARY)
                isChecked = pdfBwScan
                setOnCheckedChangeListener { _, checked -> pdfBwScan = checked }
            })
            root.addView(addCard)

            if (pdfPages.isNotEmpty()) {
                val pagesCard = UiKit.card(this)
                pagesCard.addView(UiKit.sectionTitle(this, "Pages (${pdfPages.size}) — Reorder or Rotate"))
                pdfPages.forEachIndexed { idx, bmp ->
                    val itemRow = UiKit.row(this).apply {
                        background = UiKit.roundedBg(UiKit.BG_INPUT, 10, this@MainActivity, UiKit.BORDER, 1)
                        setPadding(UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 6), UiKit.dp(this@MainActivity, 8), UiKit.dp(this@MainActivity, 6))
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                            bottomMargin = UiKit.dp(this@MainActivity, 6)
                        }
                    }
                    itemRow.addView(ImageView(this).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        setImageBitmap(ImageSizeEngine.makeSafePreview(bmp, 120))
                        layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@MainActivity, 44), UiKit.dp(this@MainActivity, 54)).apply {
                            rightMargin = UiKit.dp(this@MainActivity, 10)
                        }
                    })
                    itemRow.addView(UiKit.label(this, "Page ${idx + 1}", 12.5f, UiKit.TEXT_PRIMARY, true).apply {
                        layoutParams = UiKit.weightLp(1f)
                    })
                    itemRow.addView(UiKit.secondaryButton(this, "↑") {
                        if (idx > 0) {
                            val tmp = pdfPages[idx - 1]
                            pdfPages[idx - 1] = pdfPages[idx]
                            pdfPages[idx] = tmp
                            renderActiveTab()
                        }
                    })
                    itemRow.addView(UiKit.spacer(this, widthDp = 4))
                    itemRow.addView(UiKit.secondaryButton(this, "↓") {
                        if (idx < pdfPages.lastIndex) {
                            val tmp = pdfPages[idx + 1]
                            pdfPages[idx + 1] = pdfPages[idx]
                            pdfPages[idx] = tmp
                            renderActiveTab()
                        }
                    })
                    itemRow.addView(UiKit.spacer(this, widthDp = 4))
                    itemRow.addView(UiKit.secondaryButton(this, "↻") {
                        val m = Matrix().apply { postRotate(90f) }
                        pdfPages[idx] = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                        renderActiveTab()
                    })
                    itemRow.addView(UiKit.spacer(this, widthDp = 4))
                    itemRow.addView(UiKit.secondaryButton(this, "✕") {
                        pdfPages.removeAt(idx)
                        renderActiveTab()
                    })
                    pagesCard.addView(itemRow)
                }
                root.addView(pagesCard)
            }

            val outCard = UiKit.card(this)
            outCard.addView(UiKit.sectionTitle(this, "Exact PDF Target Size"))
            val targetRow = UiKit.row(this)
            targetRow.addView(UiKit.input(this, "Target (blank = auto)", decimal = true).apply {
                setText(pdfTargetText)
                layoutParams = UiKit.weightLp(1f, 8, this@MainActivity)
                addTextChangedListener(simpleWatcher { pdfTargetText = it })
            })
            for (u in SizeUnit.values()) {
                targetRow.addView(UiKit.chip(this, u.label, pdfTargetUnit == u, UiKit.SKY) {
                    pdfTargetUnit = u
                    renderActiveTab()
                })
            }
            outCard.addView(targetRow)

            val (qScroll, qRow) = UiKit.chipStrip(this)
            listOf(
                "100 KB" to (100 to SizeUnit.KB),
                "200 KB" to (200 to SizeUnit.KB),
                "300 KB" to (300 to SizeUnit.KB),
                "500 KB" to (500 to SizeUnit.KB),
                "1 MB" to (1 to SizeUnit.MB),
                "2 MB" to (2 to SizeUnit.MB),
                "5 MB" to (5 to SizeUnit.MB)
            ).forEach { (lbl, pair) ->
                qRow.addView(UiKit.chip(this, lbl, pdfTargetText == pair.first.toString() && pdfTargetUnit == pair.second, UiKit.PURPLE) {
                    pdfTargetText = pair.first.toString()
                    pdfTargetUnit = pair.second
                    renderActiveTab()
                })
            }
            outCard.addView(qScroll)
            outCard.addView(UiKit.spacer(this, heightDp = 10))
            outCard.addView(UiKit.primaryButton(this, "Build & Save PDF to Downloads/ExamStudio", UiKit.PURPLE) {
                buildAndSavePdf()
            })
            pdfLastSaved?.let { saved ->
                outCard.addView(UiKit.subtleNote(this, "Saved: ${saved.displayName} (${ImageSizeEngine.formatBytes(saved.byteSize)})"))
            }
            root.addView(outCard)
        } else {
            // Passport Photo Sheet Generator
            val sheetCard = UiKit.card(this)
            sheetCard.addView(UiKit.sectionTitle(this, "Printable Passport Photo Sheet (300 DPI)"))
            sheetCard.addView(UiKit.primaryButton(this, "Choose Passport Photo", UiKit.EMERALD) {
                launchGallery(REQ_PICK_SHEET_PHOTO, multiple = false)
            })
            sheetCard.addView(UiKit.spacer(this, heightDp = 10))
            val (pScroll, pRow) = UiKit.chipStrip(this)
            for (p in PdfStudioEngine.SheetPaper.values()) {
                pRow.addView(UiKit.chip(this, p.label, sheetPaper == p, UiKit.SKY) {
                    sheetPaper = p
                    renderActiveTab()
                })
            }
            for (c in listOf(4, 6, 8, 12)) {
                pRow.addView(UiKit.chip(this, "$c Photos", sheetCount == c, UiKit.PURPLE) {
                    sheetCount = c
                    renderActiveTab()
                })
            }
            sheetCard.addView(pScroll)

            sheetPreview?.let { prev ->
                sheetCard.addView(UiKit.spacer(this, heightDp = 10))
                sheetCard.addView(ImageView(this).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    background = UiKit.roundedBg(Color.WHITE, 10, this@MainActivity, UiKit.BORDER, 1)
                    setImageBitmap(ImageSizeEngine.makeSafePreview(prev, 650))
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, UiKit.dp(this@MainActivity, 250))
                })
            }

            sheetCard.addView(UiKit.spacer(this, heightDp = 10))
            sheetCard.addView(UiKit.primaryButton(this, "Generate & Save Sheet", UiKit.PURPLE) {
                generateAndSaveSheet()
            })
            root.addView(sheetCard)
        }
    }

    private fun buildAndSavePdf() {
        if (pdfPages.isEmpty()) {
            toast("Add at least 1 photo or PDF first.")
            return
        }
        val targetBytes = parseTargetBytes(pdfTargetText, pdfTargetUnit)
        showLoading("Building PDF...")
        val snapshot = pdfPages.toList()
        executor.execute {
            try {
                val res = PdfStudioEngine.buildPdf(snapshot, pdfBwScan, targetBytes)
                val saved = SavedStore.savePdf(this, res.bytes, "ExamDoc_${System.currentTimeMillis()}.pdf", res.pageCount, snapshot.firstOrNull())
                mainHandler.post {
                    pdfLastSaved = saved
                    hideLoading()
                    toast("${res.actionNote}: ${ImageSizeEngine.formatBytes(saved.byteSize)}")
                    renderActiveTab()
                }
            } catch (e: Throwable) {
                hideLoading()
                toast("PDF error: ${e.message}")
            }
        }
    }

    private fun generateAndSaveSheet() {
        val photo = sheetPhoto ?: photoSource?.bitmap
        if (photo == null) {
            toast("Choose a passport photo first.")
            return
        }
        showLoading("Rendering 300 DPI sheet...")
        executor.execute {
            try {
                val sheet = PdfStudioEngine.generatePassportSheet(photo, sheetPaper, sheetCount)
                val bytes = ImageSizeEngine.encodeBitmap(sheet, ImageSizeEngine.OutputFormat.JPG, 95)
                val saved = SavedStore.saveImage(
                    this, bytes, "PassportSheet_${sheetCount}_${System.currentTimeMillis()}.jpg",
                    "image/jpeg", "JPG", sheet.width, sheet.height, sheet
                )
                mainHandler.post {
                    sheetPreview = sheet
                    hideLoading()
                    toast("Sheet saved (${ImageSizeEngine.formatBytes(saved.byteSize)})")
                    renderActiveTab()
                }
            } catch (e: Throwable) {
                hideLoading()
                toast("Sheet error: ${e.message}")
            }
        }
    }

    // =========================================================================
    // TAB 4: INDIAN GOVT EXAM PRESETS
    // =========================================================================
    private fun buildPresetsTab(root: LinearLayout) {
        val topCard = UiKit.card(this)
        val headerRow = UiKit.row(this)
        headerRow.addView(UiKit.label(this, "Indian Govt Exam Presets", 15f, UiKit.TEXT_PRIMARY, true).apply {
            layoutParams = UiKit.weightLp(1f)
        })
        headerRow.addView(UiKit.secondaryButton(this, "+ Custom Preset") { showAddPresetDialog() })
        topCard.addView(headerRow)
        topCard.addView(UiKit.subtleNote(this, "1-tap auto-fills safe midpoint KB inside [min, max] limits so uploads pass both minimum & maximum checks."))

        val groups = listOf("All", "SSC", "UPSC", "Railway", "Bank", "NEET / JEE", "State PSC", "ID Cards", "Docs & PDF", "Custom")
        val (gScroll, gRow) = UiKit.chipStrip(this)
        for (g in groups) {
            gRow.addView(UiKit.chip(this, g, presetFilter == g, UiKit.EMERALD) {
                presetFilter = g
                renderActiveTab()
            })
        }
        topCard.addView(gScroll)
        root.addView(topCard)

        val allPresets = ExamPresets.loadCustom(this) + ExamPresets.builtIn
        val filtered = if (presetFilter == "All") allPresets else allPresets.filter { it.examGroup == presetFilter }

        if (filtered.isEmpty()) {
            val emptyCard = UiKit.card(this)
            emptyCard.addView(UiKit.subtleNote(this, "No presets in this category yet. Tap '+ Custom Preset' to add one."))
            root.addView(emptyCard)
            return
        }

        for (p in filtered) {
            val card = UiKit.card(this, 12)
            val row = UiKit.row(this)
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = UiKit.weightLp(1f, 8, this@MainActivity)
            }
            col.addView(UiKit.label(this, p.title, 13.5f, UiKit.TEXT_PRIMARY, true))
            col.addView(UiKit.label(this, p.summary(), 11.5f, UiKit.EMERALD))
            if (p.note.isNotBlank()) {
                col.addView(UiKit.label(this, p.note, 11f, UiKit.TEXT_SECONDARY))
            }
            row.addView(col)
            row.addView(UiKit.primaryButton(this, "Apply", if (p.isPdf) UiKit.PURPLE else UiKit.EMERALD) {
                applyPreset(p)
            })
            if (p.isCustom) {
                row.addView(UiKit.spacer(this, widthDp = 6))
                row.addView(UiKit.secondaryButton(this, "✕") {
                    ExamPresets.deleteCustom(this, p.id)
                    renderActiveTab()
                })
            }
            card.addView(row)
            root.addView(card)
        }
    }

    private fun applyPreset(p: ExamPresets.Preset) {
        when (p.targetTab) {
            ExamPresets.TargetTab.PHOTO -> {
                photoFormat = p.format
                photoSizeMode = ImageSizeEngine.SizeMode.AUTO_FIT
                photoSizeUnit = SizeUnit.KB
                photoTargetValueText = p.safeTargetKb.toString()
                photoDimUnit = DimUnit.PX
                photoWidthText = p.widthPx?.toString() ?: ""
                photoHeightText = p.heightPx?.toString() ?: ""
                photoDopEnabled = p.requireDop
                if (p.requireDop && photoDopDate.isBlank()) {
                    photoDopDate = SimpleDateFormat("dd-MM-yyyy", Locale.getDefault()).format(Date())
                }
                toast("Applied ${p.title} (${p.safeTargetKb} KB)")
                switchTab(Tab.PHOTO)
            }
            ExamPresets.TargetTab.SIGN -> {
                signSubMode = if (p.title.contains("Thumb", ignoreCase = true)) SignSubMode.THUMB else SignSubMode.PAD
                signFormat = p.format
                signSizeMode = ImageSizeEngine.SizeMode.AUTO_FIT
                signTargetKbText = p.safeTargetKb.toString()
                signWidthText = p.widthPx?.toString() ?: ""
                signHeightText = p.heightPx?.toString() ?: ""
                toast("Applied ${p.title} (${p.safeTargetKb} KB)")
                switchTab(Tab.SIGN)
            }
            ExamPresets.TargetTab.PDF -> {
                pdfSubMode = PdfSubMode.PDF_BUILDER
                pdfTargetUnit = SizeUnit.KB
                pdfTargetText = p.safeTargetKb.toString()
                toast("Applied ${p.title} (${p.safeTargetKb} KB PDF)")
                switchTab(Tab.PDF)
            }
        }
    }

    private fun showAddPresetDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiKit.dp(this@MainActivity, 16)
            setPadding(p, p, p, p)
        }
        val titleEt = UiKit.input(this, "Preset Name (e.g. MP Patwari Photo)")
        val minEt = UiKit.input(this, "Min KB (e.g. 20)", numeric = true)
        val maxEt = UiKit.input(this, "Max KB (e.g. 50)", numeric = true)
        val wEt = UiKit.input(this, "Width px (optional)", numeric = true)
        val hEt = UiKit.input(this, "Height px (optional)", numeric = true)
        val dopCb = CheckBox(this).apply {
            text = "Requires Name & DOP strip"
            setTextColor(UiKit.TEXT_PRIMARY)
        }
        box.addView(titleEt)
        box.addView(UiKit.spacer(this, heightDp = 6))
        box.addView(minEt)
        box.addView(UiKit.spacer(this, heightDp = 6))
        box.addView(maxEt)
        box.addView(UiKit.spacer(this, heightDp = 6))
        box.addView(wEt)
        box.addView(UiKit.spacer(this, heightDp = 6))
        box.addView(hEt)
        box.addView(dopCb)

        AlertDialog.Builder(this)
            .setTitle("Save Custom Preset")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val title = titleEt.text.toString().trim()
                val minKb = minEt.text.toString().toIntOrNull() ?: 20
                val maxKb = maxEt.text.toString().toIntOrNull() ?: 50
                if (title.isBlank()) {
                    toast("Enter a preset name")
                    return@setPositiveButton
                }
                val preset = ExamPresets.Preset(
                    id = "custom_${System.currentTimeMillis()}",
                    examGroup = "Custom",
                    title = title,
                    minKb = minKb,
                    maxKb = maxOf(minKb, maxKb),
                    widthPx = wEt.text.toString().toIntOrNull(),
                    heightPx = hEt.text.toString().toIntOrNull(),
                    format = ImageSizeEngine.OutputFormat.JPG,
                    targetTab = ExamPresets.TargetTab.PHOTO,
                    requireDop = dopCb.isChecked,
                    isCustom = true,
                    note = "Custom saved preset"
                )
                ExamPresets.saveCustom(this, preset)
                presetFilter = "Custom"
                renderActiveTab()
                toast("Custom preset saved!")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    // =========================================================================
    // TAB 5: SAVED HISTORY & GALLERY
    // =========================================================================
    private fun buildSavedTab(root: LinearLayout) {
        val items = SavedStore.getAll(this)
        val header = UiKit.card(this)
        header.addView(UiKit.sectionTitle(this, "Saved Exports (${items.size})"))
        header.addView(UiKit.subtleNote(this, "Photos save to Pictures/ExamStudio/ and PDFs save to Downloads/ExamStudio/."))
        root.addView(header)

        if (items.isEmpty()) {
            val empty = UiKit.card(this)
            empty.addView(UiKit.label(this, "No saved files yet.", 13.5f, UiKit.TEXT_PRIMARY, true))
            empty.addView(UiKit.subtleNote(this, "Process a photo, signature, PDF, or passport sheet to see it here with 1-tap Open & Share."))
            root.addView(empty)
            return
        }

        for (item in items) {
            val card = UiKit.card(this, 10)
            val row = UiKit.row(this)
            val thumb = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = UiKit.roundedBg(UiKit.BG_INPUT, 8, this@MainActivity, UiKit.BORDER, 1)
                layoutParams = LinearLayout.LayoutParams(UiKit.dp(this@MainActivity, 54), UiKit.dp(this@MainActivity, 54)).apply {
                    rightMargin = UiKit.dp(this@MainActivity, 10)
                }
            }
            item.thumbPath?.let { path ->
                val f = File(path)
                if (f.exists()) {
                    BitmapFactory.decodeFile(f.absolutePath)?.let { thumb.setImageBitmap(it) }
                }
            }
            row.addView(thumb)

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = UiKit.weightLp(1f)
            }
            info.addView(UiKit.label(this, item.displayName, 12.5f, UiKit.TEXT_PRIMARY, true))
            info.addView(UiKit.label(this, "${ImageSizeEngine.formatBytes(item.byteSize)} · ${item.widthPx}×${item.heightPx} · ${item.formatLabel}", 11f, UiKit.EMERALD))
            info.addView(UiKit.label(this, item.folderLabel, 10.5f, UiKit.TEXT_SECONDARY))
            row.addView(info)
            card.addView(row)

            val btnRow = UiKit.row(this).apply { setPadding(0, UiKit.dp(this@MainActivity, 8), 0, 0) }
            btnRow.addView(UiKit.secondaryButton(this, "Open") { openSaved(item) }.apply { layoutParams = UiKit.weightLp(1f, 6, this@MainActivity) })
            btnRow.addView(UiKit.secondaryButton(this, "Share") { shareSaved(item) }.apply { layoutParams = UiKit.weightLp(1f, 6, this@MainActivity) })
            btnRow.addView(UiKit.secondaryButton(this, "Delete") {
                AlertDialog.Builder(this)
                    .setTitle("Delete file?")
                    .setMessage("Remove ${item.displayName} from device?")
                    .setPositiveButton("Delete") { _, _ ->
                        SavedStore.deleteItem(this, item)
                        renderActiveTab()
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }.apply { layoutParams = UiKit.weightLp(1f) })
            card.addView(btnRow)
            root.addView(card)
        }
    }

    private fun openSaved(item: SavedStore.SavedItem) {
        try {
            val uri = SavedStore.getShareableUri(this, item)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, item.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Open with"))
        } catch (e: Throwable) {
            toast("No app found to open this file.")
        }
    }

    private fun shareSaved(item: SavedStore.SavedItem) {
        try {
            val uri = SavedStore.getShareableUri(this, item)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share via"))
        } catch (e: Throwable) {
            toast("Share failed: ${e.message}")
        }
    }

    // =========================================================================
    // GALLERY / CAMERA / PERMISSIONS
    // =========================================================================
    private fun launchGallery(reqCode: Int, multiple: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.WRITE_EXTERNAL_STORAGE, Manifest.permission.READ_EXTERNAL_STORAGE), REQ_PERM_STORAGE)
        }
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
            if (multiple) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
        }
        startActivityForResult(Intent.createChooser(intent, "Select Image"), reqCode)
    }

    private fun launchCamera(reqCode: Int) {
        if (checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            pendingCameraReq = reqCode
            requestPermissions(arrayOf(Manifest.permission.CAMERA), REQ_PERM_CAMERA)
            return
        }
        try {
            val tmpFile = ExamFileProvider.getCameraTempFile(this)
            pendingCameraFile = tmpFile
            val uri = ExamFileProvider.getUriForFile(this, tmpFile)
            val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
                putExtra(MediaStore.EXTRA_OUTPUT, uri)
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivityForResult(intent, reqCode)
        } catch (e: Throwable) {
            toast("Camera unavailable: ${e.message}")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERM_CAMERA && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            launchCamera(pendingCameraReq)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return

        when (requestCode) {
            REQ_PICK_PHOTO -> data?.data?.let { loadPhotoUri(it) }
            REQ_CAMERA_PHOTO -> pendingCameraFile?.let { file ->
                if (file.exists()) loadPhotoUri(Uri.fromFile(file))
            }
            REQ_PICK_SIGN -> data?.data?.let { loadSignUri(it) }
            REQ_CAMERA_SIGN -> pendingCameraFile?.let { file ->
                if (file.exists()) loadSignUri(Uri.fromFile(file))
            }
            REQ_PICK_SHEET_PHOTO -> data?.data?.let { uri ->
                showLoading("Loading photo...")
                executor.execute {
                    try {
                        val loaded = ImageSizeEngine.loadFromUri(this, uri, maxDim = 2000)
                        mainHandler.post {
                            sheetPhoto = loaded.bitmap
                            sheetPreview = PdfStudioEngine.generatePassportSheet(loaded.bitmap, sheetPaper, sheetCount)
                            hideLoading()
                            renderActiveTab()
                        }
                    } catch (e: Throwable) {
                        hideLoading()
                        toast("Load failed: ${e.message}")
                    }
                }
            }
            REQ_PICK_PDF_IMAGES -> {
                val uris = mutableListOf<Uri>()
                val clip = data?.clipData
                val singleUri = data?.data
                if (clip != null) {
                    for (i in 0 until clip.itemCount) uris.add(clip.getItemAt(i).uri)
                } else if (singleUri != null) {
                    uris.add(singleUri)
                }
                if (uris.isNotEmpty()) {
                    showLoading("Adding ${uris.size} image(s)...")
                    executor.execute {
                        try {
                            val loaded = uris.map { ImageSizeEngine.loadFromUri(this, it, maxDim = 2000).bitmap }
                            mainHandler.post {
                                pdfPages.addAll(loaded)
                                hideLoading()
                                renderActiveTab()
                            }
                        } catch (e: Throwable) {
                            hideLoading()
                            toast("Image load failed: ${e.message}")
                        }
                    }
                }
            }
            REQ_PICK_EXISTING_PDF -> data?.data?.let { uri ->
                showLoading("Importing PDF pages...")
                executor.execute {
                    try {
                        val imported = PdfStudioEngine.importPdfPages(this, uri)
                        mainHandler.post {
                            pdfPages.addAll(imported)
                            hideLoading()
                            toast("Imported ${imported.size} page(s)")
                            renderActiveTab()
                        }
                    } catch (e: Throwable) {
                        hideLoading()
                        toast("PDF import failed: ${e.message}")
                    }
                }
            }
        }
    }

    private fun loadPhotoUri(uri: Uri) {
        showLoading("Loading high-res image...")
        executor.execute {
            try {
                val loaded = ImageSizeEngine.loadFromUri(this, uri)
                mainHandler.post {
                    photoSource = loaded
                    photoResult = null
                    photoLastSaved = null
                    photoRotation = 0
                    photoFlipH = false
                    hideLoading()
                    renderActiveTab()
                }
            } catch (e: Throwable) {
                hideLoading()
                toast("Could not load photo: ${e.message}")
            }
        }
    }

    private fun loadSignUri(uri: Uri) {
        showLoading("Loading paper photo...")
        executor.execute {
            try {
                val loaded = ImageSizeEngine.loadFromUri(this, uri, maxDim = 2200)
                val mode = if (signSubMode == SignSubMode.THUMB) SignatureCleaner.CleanMode.THUMB_PRINT else SignatureCleaner.CleanMode.SIGNATURE
                val cleaned = SignatureCleaner.clean(loaded.bitmap, mode, signBrightness, signContrast, signPreserveHue, signAutoTrim)
                mainHandler.post {
                    signPaperSource = loaded
                    signCleanedPreview = cleaned
                    hideLoading()
                    renderActiveTab()
                }
            } catch (e: Throwable) {
                hideLoading()
                toast("Could not load sign photo: ${e.message}")
            }
        }
    }

    // =========================================================================
    // HELPERS
    // =========================================================================
    private fun parseTargetBytes(text: String, unit: SizeUnit): Long? {
        val v = text.trim().toDoubleOrNull() ?: return null
        if (v <= 0.0) return null
        return (v * unit.mult).toLong().coerceIn(1024L, ImageSizeEngine.MAX_TARGET_BYTES)
    }

    private fun parseDimensionPx(text: String, unit: DimUnit, dpi: Int): Int? {
        val v = text.trim().toDoubleOrNull() ?: return null
        if (v <= 0.0) return null
        return when (unit) {
            DimUnit.PX -> v.roundToInt()
            DimUnit.CM -> ((v / 2.54) * dpi).roundToInt()
            DimUnit.MM -> ((v / 25.4) * dpi).roundToInt()
        }.coerceIn(16, ImageSizeEngine.MAX_DIMENSION_PX)
    }

    private fun simpleWatcher(onChanged: (String) -> Unit): TextWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
        override fun afterTextChanged(s: Editable?) { onChanged(s?.toString() ?: "") }
    }

    private fun simpleSeek(onProgress: (Int) -> Unit): SeekBar.OnSeekBarChangeListener = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser) onProgress(progress)
        }
        override fun onStartTrackingTouch(seekBar: SeekBar?) {}
        override fun onStopTrackingTouch(seekBar: SeekBar?) {}
    }
}
