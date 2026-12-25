package com.examstudio.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 18+ built-in Indian Government Exam Presets with safe midpoint target KB values inside [minKb, maxKb]
 * plus SharedPreferences persistence for user-saved custom presets.
 */
object ExamPresets {

    enum class TargetTab {
        PHOTO, SIGN, PDF
    }

    data class Preset(
        val id: String,
        val examGroup: String,
        val title: String,
        val minKb: Int,
        val maxKb: Int,
        val widthPx: Int?,
        val heightPx: Int?,
        val format: ImageSizeEngine.OutputFormat,
        val targetTab: TargetTab,
        val requireDop: Boolean = false,
        val isPdf: Boolean = false,
        val isCustom: Boolean = false,
        val note: String = ""
    ) {
        val safeTargetKb: Int
            get() = ((minKb + maxKb) / 2).coerceAtLeast(10)

        fun summary(): String {
            val dim = if (widthPx != null && heightPx != null) "${widthPx}×${heightPx}px" else "Original ratio"
            val ext = if (isPdf) "PDF" else format.label
            val dop = if (requireDop) " · DOP" else ""
            return "$minKb–$maxKb KB · $dim · $ext$dop"
        }
    }

    private const val PREFS_NAME = "exam_studio_custom_presets"
    private const val KEY_CUSTOM = "presets_json"

    val builtIn: List<Preset> = listOf(
        // SSC
        Preset("ssc_photo", "SSC", "SSC CGL / CHSL / GD Photo", 20, 50, null, null, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, note = "Safe midpoint 35 KB"),
        Preset("ssc_sign", "SSC", "SSC CGL / CHSL / MTS Sign", 10, 20, 140, 60, ImageSizeEngine.OutputFormat.JPG, TargetTab.SIGN, note = "Safe midpoint 15 KB"),

        // UPSC
        Preset("upsc_photo", "UPSC", "UPSC CSE / NDA / CDS Photo", 20, 300, 350, 350, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, note = "1:1 square · 160 KB midpoint"),
        Preset("upsc_sign", "UPSC", "UPSC CSE / NDA / CDS Sign", 20, 300, 350, 150, ImageSizeEngine.OutputFormat.JPG, TargetTab.SIGN, note = "Safe midpoint 160 KB"),

        // Railways
        Preset("rrb_photo", "Railway", "RRB NTPC / Group D Photo", 30, 70, 320, 240, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, note = "Min 30 KB rule safe (50 KB)"),
        Preset("rrb_sign", "Railway", "RRB NTPC / Group D Sign", 30, 70, 140, 60, ImageSizeEngine.OutputFormat.JPG, TargetTab.SIGN, note = "Auto Increase ↑ safe (50 KB)"),

        // Banking
        Preset("ibps_photo", "Bank", "IBPS / SBI PO & Clerk Photo", 20, 50, 200, 230, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, note = "Safe midpoint 35 KB"),
        Preset("ibps_sign", "Bank", "IBPS / SBI PO & Clerk Sign", 10, 20, 140, 60, ImageSizeEngine.OutputFormat.JPG, TargetTab.SIGN, note = "Safe midpoint 15 KB"),
        Preset("ibps_thumb", "Bank", "IBPS Left Thumb Impression", 20, 50, 240, 240, ImageSizeEngine.OutputFormat.JPG, TargetTab.SIGN, note = "Use Thumb Cleaner mode"),

        // NEET / JEE
        Preset("neet_photo", "NEET / JEE", "NEET UG Passport Photo", 10, 200, null, null, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, requireDop = true, note = "With Name & DOP strip"),
        Preset("neet_postcard", "NEET / JEE", "NEET Postcard Photo (4×6)", 10, 200, 1200, 1800, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, requireDop = true, note = "White background + DOP"),
        Preset("jee_sign", "NEET / JEE", "JEE Main / NEET Signature", 4, 30, null, null, ImageSizeEngine.OutputFormat.JPG, TargetTab.SIGN, note = "Safe midpoint 17 KB"),

        // State Police / PSC
        Preset("up_police_photo", "State PSC", "UP Police / State PSC Photo", 20, 50, null, null, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, requireDop = true, note = "Name & DOP required"),
        Preset("up_police_sign", "State PSC", "UP Police / State PSC Sign", 5, 20, null, null, ImageSizeEngine.OutputFormat.JPG, TargetTab.SIGN, note = "Safe midpoint 13 KB"),

        // ID Cards
        Preset("pan_photo", "ID Cards", "PAN Card (NSDL / UTI) Photo", 20, 50, 213, 213, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, note = "200 DPI square photo"),
        Preset("pan_sign", "ID Cards", "PAN Card (NSDL / UTI) Sign", 10, 50, 400, 200, ImageSizeEngine.OutputFormat.JPG, TargetTab.SIGN, note = "200 DPI crisp black ink"),
        Preset("passport_photo", "ID Cards", "Passport Seva / Aadhaar", 20, 200, 413, 531, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, note = "3.5×4.5 cm @ 300 DPI"),

        // Documents & PDFs
        Preset("doc_jpg", "Docs & PDF", "Marksheet / Caste / Income JPG", 100, 300, null, null, ImageSizeEngine.OutputFormat.JPG, TargetTab.PHOTO, note = "200 KB midpoint"),
        Preset("doc_pdf_300", "Docs & PDF", "Document / Certificate PDF", 100, 300, null, null, ImageSizeEngine.OutputFormat.JPG, TargetTab.PDF, isPdf = true, note = "Target 200 KB PDF"),
        Preset("doc_pdf_1mb", "Docs & PDF", "Multi-Page Marksheet PDF", 300, 1024, null, null, ImageSizeEngine.OutputFormat.JPG, TargetTab.PDF, isPdf = true, note = "Target 650 KB PDF")
    )

    fun loadCustom(context: Context): List<Preset> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_CUSTOM, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<Preset>()
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val fmtName = obj.optString("format", "JPG")
                val fmt = ImageSizeEngine.OutputFormat.values().firstOrNull { it.name == fmtName }
                    ?: ImageSizeEngine.OutputFormat.JPG
                val tabName = obj.optString("targetTab", "PHOTO")
                val tab = TargetTab.values().firstOrNull { it.name == tabName } ?: TargetTab.PHOTO
                val w = if (obj.isNull("widthPx")) null else obj.optInt("widthPx")
                val h = if (obj.isNull("heightPx")) null else obj.optInt("heightPx")
                list.add(
                    Preset(
                        id = obj.getString("id"),
                        examGroup = "Custom",
                        title = obj.getString("title"),
                        minKb = obj.getInt("minKb"),
                        maxKb = obj.getInt("maxKb"),
                        widthPx = w?.takeIf { it > 0 },
                        heightPx = h?.takeIf { it > 0 },
                        format = fmt,
                        targetTab = tab,
                        requireDop = obj.optBoolean("requireDop", false),
                        isPdf = obj.optBoolean("isPdf", false),
                        isCustom = true,
                        note = obj.optString("note", "Custom preset")
                    )
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveCustom(context: Context, preset: Preset) {
        val current = loadCustom(context).toMutableList()
        current.add(0, preset.copy(isCustom = true))
        persistCustom(context, current)
    }

    fun deleteCustom(context: Context, id: String) {
        val current = loadCustom(context).filterNot { it.id == id }
        persistCustom(context, current)
    }

    private fun persistCustom(context: Context, list: List<Preset>) {
        val arr = JSONArray()
        for (p in list) {
            val obj = JSONObject()
                .put("id", p.id)
                .put("title", p.title)
                .put("minKb", p.minKb)
                .put("maxKb", p.maxKb)
                .put("widthPx", p.widthPx ?: JSONObject.NULL)
                .put("heightPx", p.heightPx ?: JSONObject.NULL)
                .put("format", p.format.name)
                .put("targetTab", p.targetTab.name)
                .put("requireDop", p.requireDop)
                .put("isPdf", p.isPdf)
                .put("note", p.note)
            arr.put(obj)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_CUSTOM, arr.toString())
            .apply()
    }
}
