package com.zerokun265.znotes

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.R as MaterialR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.zerokun265.znotes.core.AppSettings
import com.zerokun265.znotes.core.ColorPalette
import com.zerokun265.znotes.core.OcrModelCatalog
import com.zerokun265.znotes.core.OcrModelKind
import com.zerokun265.znotes.core.OcrModelSpec
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reusable Material 3 UI sheets & dialogs for Offline OCR, Math-to-LaTeX,
 * Live MathJax SVG Formula Editing, Downloadable Model Manager, and Custom Shorthands.
 */
object OcrUiHelper {

    private val QUICK_LATEX_SNIPPETS = listOf(
        """\frac{}{}""",
        """\partial """,
        """\forall """,
        """\exists """,
        """\nabla """,
        """\int """,
        """\sum """,
        """\vec{}""",
        """\sqrt{}""",
        """\Rightarrow """,
        """\in """,
        """\mathbb{R}"""
    )

    fun copyToClipboard(context: Context, label: String, text: String, toastRes: Int = R.string.copied) {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
        Toast.makeText(context, context.getString(toastRes), Toast.LENGTH_SHORT).show()
    }

    private fun isContextAlive(context: Context): Boolean {
        val act = context as? android.app.Activity ?: return true
        return !act.isFinishing && !act.isDestroyed
    }

    /**
     * Checks whether [spec] is downloaded locally; if not, prompts the user to download it
     * right away with a live progress bar, then invokes [onReady] once installed.
     */
    fun ensureModelReadyOrDownload(
        context: Context,
        spec: OcrModelSpec,
        onCancelled: (() -> Unit)? = null,
        onReady: () -> Unit
    ) {
        if (OcrModelManager.isInstalled(context, spec.id)) {
            onReady()
            return
        }
        if (!isContextAlive(context)) {
            onCancelled?.invoke()
            return
        }
        var started = false
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.ocr_model_missing_title))
            .setMessage(context.getString(R.string.ocr_model_missing_msg, spec.displayName, spec.approxSizeMb, spec.license))
            .setPositiveButton(context.getString(R.string.ocr_download_now)) { _, _ ->
                started = true
                runModelDownloadWithProgress(context, spec, onCancelled = onCancelled) { onReady() }
            }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .setOnDismissListener {
                if (!started) onCancelled?.invoke()
            }
            .show()
    }

    /** Downloads [spec] on a background thread with a cancellable live Material progress dialog. */
    fun runModelDownloadWithProgress(
        context: Context,
        spec: OcrModelSpec,
        onCancelled: (() -> Unit)? = null,
        onSuccess: () -> Unit
    ) {
        if (!isContextAlive(context)) {
            onCancelled?.invoke()
            return
        }
        val cancelled = AtomicBoolean(false)
        val main = Handler(Looper.getMainLooper())

        val progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = 0
            isIndeterminate = false
        }
        val statusTxt = TextView(context).apply {
            text = "0.0 / ${String.format(Locale.US, "%.1f", spec.approxSizeMb)} MB"
            textSize = 13f
            setPadding(0, UiUtils.dp(context, 8), 0, 0)
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 22)
            setPadding(p, UiUtils.dp(context, 14), p, UiUtils.dp(context, 6))
            addView(progressBar)
            addView(statusTxt)
        }

        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.ocr_downloading_title, spec.displayName))
            .setView(box)
            .setCancelable(false)
            .setNegativeButton(context.getString(R.string.cancel)) { _, _ -> cancelled.set(true) }
            .show()

        Thread {
            val res = runCatching {
                OcrModelManager.downloadModel(context, spec, cancelled) { done, total, file ->
                    val pct = ((done.toDouble() / total.coerceAtLeast(1L)) * 1000.0).toInt().coerceIn(0, 1000)
                    val doneMb = done / (1024f * 1024f)
                    val totMb = total / (1024f * 1024f)
                    main.post {
                        if (!isContextAlive(context)) return@post
                        progressBar.progress = pct
                        statusTxt.text = String.format(Locale.US, "%.1f / %.1f MB · %s", doneMb, totMb, file)
                    }
                }
            }
            main.post {
                if (!isContextAlive(context)) {
                    onCancelled?.invoke()
                    return@post
                }
                runCatching { if (dlg.isShowing) dlg.dismiss() }
                res.onSuccess {
                    Toast.makeText(context, context.getString(R.string.ocr_download_done), Toast.LENGTH_SHORT).show()
                    onSuccess()
                }.onFailure { err ->
                    if (!cancelled.get()) {
                        Toast.makeText(
                            context,
                            context.getString(R.string.ocr_download_failed, err.message ?: context.getString(R.string.error_generic)),
                            Toast.LENGTH_LONG
                        ).show()
                    }
                    onCancelled?.invoke()
                }
            }
        }.start()
    }

    /** Interactive dialog to download, delete, and select active offline OCR & Math models. */
    fun showModelManagerDialog(
        context: Context,
        settings: AppSettings,
        onSettingsChanged: (AppSettings) -> Unit
    ) {
        var curSettings = settings
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 8), p, UiUtils.dp(context, 12))
        }
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)
        val surfaceVar = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainer, Color.LTGRAY)

        fun populate() {
            container.removeAllViews()
            fun addHeader(title: String) {
                container.addView(TextView(context).apply {
                    text = title
                    textSize = 13f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(primary)
                    setPadding(0, UiUtils.dp(context, 10), 0, UiUtils.dp(context, 6))
                })
            }

            fun addModelRow(spec: OcrModelSpec) {
                val installed = OcrModelManager.isInstalled(context, spec.id)
                val isActive = if (spec.kind == OcrModelKind.TEXT) {
                    curSettings.ocrTextModelId == spec.id
                } else {
                    curSettings.ocrMathModelId == spec.id
                }
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    val p = UiUtils.dp(context, 12)
                    setPadding(p, p, p, p)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiUtils.dpF(context, 12f)
                        setColor(surfaceVar)
                        setStroke(
                            UiUtils.dp(context, if (isActive) 2 else 1),
                            if (isActive) primary else Color.argb(60, 128, 128, 128)
                        )
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = UiUtils.dp(context, 8) }
                }
                card.addView(TextView(context).apply {
                    text = spec.displayName
                    textSize = 14.5f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(onSurface)
                })
                val statusStr = if (installed) {
                    val mb = OcrModelManager.installedBytes(context, spec.id) / (1024f * 1024f)
                    "${context.getString(R.string.ocr_model_installed, mb)} · ${spec.license}"
                } else {
                    "${context.getString(R.string.ocr_model_not_installed, spec.approxSizeMb)} · ${spec.license}"
                }
                card.addView(TextView(context).apply {
                    text = statusStr
                    textSize = 12f
                    setTextColor(muted)
                    setPadding(0, UiUtils.dp(context, 2), 0, UiUtils.dp(context, 4))
                })

                val (prosRes, consRes) = modelProsConsRes(spec.id)
                val prosColor = if (UiUtils.isDarkTheme(context)) Color.parseColor("#FF4ADE80") else Color.parseColor("#FF15803D")
                if (prosRes != 0) {
                    card.addView(TextView(context).apply {
                        text = "+ ${context.getString(prosRes)}"
                        textSize = 12f
                        setTextColor(prosColor)
                        setPadding(0, UiUtils.dp(context, 2), 0, UiUtils.dp(context, 2))
                    })
                }
                if (consRes != 0) {
                    card.addView(TextView(context).apply {
                        text = "− ${context.getString(consRes)}"
                        textSize = 12f
                        setTextColor(muted)
                        setPadding(0, 0, 0, UiUtils.dp(context, 8))
                    })
                }

                val btnRow = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                if (isActive) {
                    btnRow.addView(TextView(context).apply {
                        text = context.getString(R.string.ocr_model_active_badge)
                        textSize = 12f
                        setTypeface(typeface, Typeface.BOLD)
                        setTextColor(primary)
                        setPadding(UiUtils.dp(context, 10), UiUtils.dp(context, 4), UiUtils.dp(context, 10), UiUtils.dp(context, 4))
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = UiUtils.dpF(context, 10f)
                            setColor(Color.argb(32, Color.red(primary), Color.green(primary), Color.blue(primary)))
                        }
                    })
                } else {
                    btnRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                        text = context.getString(R.string.ocr_model_use_btn)
                        textSize = 12f
                        setOnClickListener {
                            curSettings = if (spec.kind == OcrModelKind.TEXT) {
                                curSettings.copy(ocrTextModelId = spec.id)
                            } else {
                                curSettings.copy(ocrMathModelId = spec.id)
                            }
                            onSettingsChanged(curSettings)
                            populate()
                        }
                    })
                }
                btnRow.addView(View(context).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
                if (installed) {
                    btnRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                        text = context.getString(R.string.action_delete)
                        textSize = 12f
                        setTextColor(Color.parseColor("#FFDC2626"))
                        setOnClickListener {
                            OcrModelManager.deleteModel(context, spec.id)
                            populate()
                        }
                    })
                } else {
                    btnRow.addView(MaterialButton(context).apply {
                        text = context.getString(R.string.ocr_model_download_btn)
                        textSize = 12f
                        setOnClickListener {
                            runModelDownloadWithProgress(context, spec) { populate() }
                        }
                    })
                }
                card.addView(btnRow)
                container.addView(card)
            }

            addHeader(context.getString(R.string.ocr_text_models_header))
            OcrModelCatalog.textModels().forEach(::addModelRow)
            addHeader(context.getString(R.string.ocr_math_models_header))
            OcrModelCatalog.mathModels().forEach(::addModelRow)
        }

        populate()
        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.ocr_manage_models))
            .setView(ScrollView(context).apply { addView(container) })
            .setPositiveButton(context.getString(R.string.close), null)
            .show()
    }

    /**
     * Quick one-off model picker ("More OCR") so the user can run text or math OCR with any
     * model (including comparing models or picking a heavier model for one equation) without
     * changing their global default in Settings.
     */
    fun showModelRunPickerDialog(
        context: Context,
        settings: AppSettings,
        onPickModel: (OcrModelSpec) -> Unit
    ) {
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val primary = UiUtils.colorPrimary(context)
        val surfaceVar = UiUtils.themeColor(context, MaterialR.attr.colorSurfaceContainer, Color.LTGRAY)
        val prosColor = if (UiUtils.isDarkTheme(context)) Color.parseColor("#FF4ADE80") else Color.parseColor("#FF15803D")

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 16)
            setPadding(p, UiUtils.dp(context, 6), p, UiUtils.dp(context, 10))
        }
        lateinit var dlg: androidx.appcompat.app.AlertDialog

        fun addHeader(title: String) {
            container.addView(TextView(context).apply {
                text = title
                textSize = 13f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(primary)
                setPadding(0, UiUtils.dp(context, 10), 0, UiUtils.dp(context, 6))
            })
        }

        fun addPickCard(spec: OcrModelSpec) {
            val installed = OcrModelManager.isInstalled(context, spec.id)
            val isDefault = if (spec.kind == OcrModelKind.TEXT) {
                settings.ocrTextModelId == spec.id
            } else {
                settings.ocrMathModelId == spec.id
            }
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                val p = UiUtils.dp(context, 12)
                setPadding(p, p, p, p)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = UiUtils.dpF(context, 12f)
                    setColor(surfaceVar)
                    setStroke(
                        UiUtils.dp(context, if (isDefault) 2 else 1),
                        if (isDefault) primary else Color.argb(60, 128, 128, 128)
                    )
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = UiUtils.dp(context, 8) }
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    dlg.dismiss()
                    onPickModel(spec)
                }
            }
            val titleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(TextView(context).apply {
                text = spec.displayName
                textSize = 14f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(onSurface)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            if (isDefault) {
                titleRow.addView(TextView(context).apply {
                    text = context.getString(R.string.ocr_model_default_badge)
                    textSize = 11f
                    setTypeface(typeface, Typeface.BOLD)
                    setTextColor(primary)
                    setPadding(UiUtils.dp(context, 8), UiUtils.dp(context, 2), UiUtils.dp(context, 8), UiUtils.dp(context, 2))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = UiUtils.dpF(context, 8f)
                        setColor(Color.argb(30, Color.red(primary), Color.green(primary), Color.blue(primary)))
                    }
                })
            }
            card.addView(titleRow)

            val statusStr = if (installed) {
                val mb = OcrModelManager.installedBytes(context, spec.id) / (1024f * 1024f)
                context.getString(R.string.ocr_model_installed, mb)
            } else {
                context.getString(R.string.ocr_model_not_installed, spec.approxSizeMb)
            }
            card.addView(TextView(context).apply {
                text = "$statusStr · ${spec.license}"
                textSize = 11.5f
                setTextColor(muted)
                setPadding(0, UiUtils.dp(context, 2), 0, UiUtils.dp(context, 3))
            })

            val (prosRes, consRes) = modelProsConsRes(spec.id)
            if (prosRes != 0) {
                card.addView(TextView(context).apply {
                    text = "+ ${context.getString(prosRes)}"
                    textSize = 11.5f
                    setTextColor(prosColor)
                })
            }
            if (consRes != 0) {
                card.addView(TextView(context).apply {
                    text = "− ${context.getString(consRes)}"
                    textSize = 11.5f
                    setTextColor(muted)
                })
            }
            container.addView(card)
        }

        addHeader(context.getString(R.string.ocr_text_models_header))
        OcrModelCatalog.textModels().forEach(::addPickCard)
        addHeader(context.getString(R.string.ocr_math_models_header))
        OcrModelCatalog.mathModels().forEach(::addPickCard)

        dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.ocr_choose_model_title))
            .setView(ScrollView(context).apply { addView(container) })
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    /** Interactive editor for custom protected abbreviations & shorthand expansions. */
    fun showShorthandsDialog(
        context: Context,
        current: Map<String, String>,
        onSave: (Map<String, String>) -> Unit
    ) {
        val map = LinkedHashMap(current)
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 8))
        }
        root.addView(TextView(context).apply {
            text = context.getString(R.string.ocr_shorthands_hint)
            textSize = 12.5f
            setTextColor(muted)
            setPadding(0, 0, 0, UiUtils.dp(context, 10))
        })

        val keyInput = EditText(context).apply {
            hint = context.getString(R.string.ocr_shorthand_key_hint)
            setSingleLine(true)
        }
        val valInput = EditText(context).apply {
            hint = context.getString(R.string.ocr_shorthand_val_hint)
            setSingleLine(true)
        }
        val listCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

        fun rebuildList() {
            listCol.removeAllViews()
            map.entries.forEach { (k, v) ->
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
                }
                row.addView(TextView(context).apply {
                    text = if (k.equals(v, ignoreCase = true)) context.getString(R.string.ocr_shorthand_protected, k) else "$k  →  $v"
                    textSize = 13.5f
                    setTextColor(onSurface)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                    text = context.getString(R.string.remove)
                    textSize = 11f
                    setOnClickListener { map.remove(k); rebuildList() }
                })
                listCol.addView(row)
            }
        }

        val addBtn = MaterialButton(context).apply {
            text = context.getString(R.string.ocr_shorthand_add)
            setOnClickListener {
                val k = keyInput.text.toString().trim()
                if (k.isEmpty()) return@setOnClickListener
                val v = valInput.text.toString().trim().ifEmpty { k }
                map[k] = v
                keyInput.text.clear()
                valInput.text.clear()
                rebuildList()
            }
        }

        root.addView(keyInput)
        root.addView(valInput)
        root.addView(addBtn)
        root.addView(listCol)
        rebuildList()

        val dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.ocr_shorthands))
            .setView(ScrollView(context).apply { addView(root) })
            .setPositiveButton(context.getString(R.string.save)) { _, _ -> onSave(map) }
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()
    }

    /** Shows recognized text with editable box, Raw vs Cleaned toggle, latency badge, and Insert/Replace actions. */
    fun showTextOcrResultDialog(
        context: Context,
        result: TextOcrResult,
        allowReplaceHandwriting: Boolean,
        onInsertText: (String) -> Unit,
        onReplaceHandwriting: ((String) -> Unit)? = null
    ) {
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val modelLabel = OcrModelCatalog.byId(result.modelId)?.displayName ?: result.modelId

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 8))
        }
        root.addView(TextView(context).apply {
            text = context.getString(
                R.string.ocr_perf_conf_badge,
                modelLabel,
                result.elapsedMs,
                (result.avgConfidence * 100f).toInt().coerceIn(0, 100)
            )
            textSize = 12f
            setTextColor(muted)
            setPadding(0, 0, 0, UiUtils.dp(context, 8))
        })

        val editor = EditText(context).apply {
            setText(result.cleanedText)
            textSize = 15f
            minLines = 3
            maxLines = 8
            gravity = Gravity.TOP or Gravity.START
        }
        root.addView(editor)

        if (result.rawText != result.cleanedText) {
            val toggleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 4))
            }
            toggleRow.addView(TextView(context).apply {
                text = context.getString(R.string.ocr_show_raw_toggle)
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            toggleRow.addView(MaterialSwitch(context).apply {
                isChecked = false
                setOnCheckedChangeListener { _, showRaw ->
                    editor.setText(if (showRaw) result.rawText else result.cleanedText)
                }
            })
            root.addView(toggleRow)
        }

        val actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 10), 0, 0)
        }
        lateinit var dlg: androidx.appcompat.app.AlertDialog
        actionRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.action_copy)
            textSize = 12f
            setOnClickListener {
                copyToClipboard(context, "OCR Text", editor.text.toString())
            }
        })
        actionRow.addView(MaterialButton(context).apply {
            text = context.getString(R.string.ocr_insert_text_box)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = UiUtils.dp(context, 8) }
            setOnClickListener {
                val txt = editor.text.toString().trim()
                if (txt.isNotEmpty()) {
                    dlg.dismiss()
                    onInsertText(txt)
                }
            }
        })
        root.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(actionRow)
        })

        if (allowReplaceHandwriting && onReplaceHandwriting != null) {
            root.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.ocr_replace_handwriting)
                textSize = 12.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiUtils.dp(context, 8) }
                setOnClickListener {
                    val txt = editor.text.toString().trim()
                    if (txt.isNotEmpty()) {
                        dlg.dismiss()
                        onReplaceHandwriting(txt)
                    }
                }
            })
        }

        dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.ocr_text_result_title))
            .setView(ScrollView(context).apply { addView(root) })
            .setNegativeButton(context.getString(R.string.close), null)
            .show()
    }

    /**
     * Live MathJax SVG Formula Editor (used for Math-to-LaTeX OCR results, manual LaTeX insertion,
     * and re-editing any existing [com.zerokun265.znotes.core.PageItemKind.LATEX] object).
     */
    fun showLatexEditorDialog(
        context: Context,
        initialLatex: String,
        inkColor: Int,
        palettes: List<ColorPalette>,
        isEditingExisting: Boolean = false,
        perfSubtitle: String? = null,
        allowReplaceHandwriting: Boolean = false,
        onCommit: (RenderedLatex, chosenColor: Int, replaceHandwriting: Boolean) -> Unit
    ) {
        val main = Handler(Looper.getMainLooper())
        val onSurface = UiUtils.themeColor(context, MaterialR.attr.colorOnSurface, Color.BLACK)
        val muted = UiUtils.themeColor(context, MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)
        val previewBg = Color.WHITE
        var selectedColor = if (inkColor != 0) inkColor else Color.parseColor("#FF111827")

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val p = UiUtils.dp(context, 18)
            setPadding(p, UiUtils.dp(context, 10), p, UiUtils.dp(context, 8))
        }

        if (!perfSubtitle.isNullOrBlank()) {
            root.addView(TextView(context).apply {
                text = perfSubtitle
                textSize = 12f
                setTextColor(muted)
                setPadding(0, 0, 0, UiUtils.dp(context, 8))
            })
        }

        // Live MathJax SVG preview card (always rendered on light paper card for crisp legibility)
        val previewImage = ImageView(context).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            adjustViewBounds = true
            val pad = UiUtils.dp(context, 10)
            setPadding(pad, pad, pad, pad)
            minimumHeight = UiUtils.dp(context, 86)
            maxHeight = UiUtils.dp(context, 160)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = UiUtils.dpF(context, 12f)
                setColor(previewBg)
                setStroke(UiUtils.dp(context, 1), Color.argb(65, 128, 128, 128))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                UiUtils.dp(context, 110)
            ).apply { bottomMargin = UiUtils.dp(context, 10) }
        }
        root.addView(previewImage)

        val editor = EditText(context).apply {
            hint = context.getString(R.string.ocr_latex_input_hint)
            setText(initialLatex)
            typeface = Typeface.MONOSPACE
            textSize = 14f
            minLines = 2
            maxLines = 5
            gravity = Gravity.TOP or Gravity.START
        }
        root.addView(editor)

        // Quick LaTeX symbol chips
        val snippetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiUtils.dp(context, 6), 0, UiUtils.dp(context, 8))
        }
        QUICK_LATEX_SNIPPETS.forEach { snip ->
            snippetRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = snip.trim()
                textSize = 11.5f
                minWidth = 0
                minimumWidth = 0
                setPadding(UiUtils.dp(context, 8), 0, UiUtils.dp(context, 8), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    UiUtils.dp(context, 34)
                ).apply { marginEnd = UiUtils.dp(context, 6) }
                setOnClickListener {
                    val start = editor.selectionStart.coerceAtLeast(0)
                    val end = editor.selectionEnd.coerceAtLeast(0)
                    editor.text.replace(minOf(start, end), maxOf(start, end), snip)
                }
            })
        }
        root.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(snippetRow)
        })

        var latestRendered: RenderedLatex? = null
        var previewRunnable: Runnable? = null

        fun applyPreviewColor(bmp: android.graphics.Bitmap?) {
            previewImage.setImageBitmap(bmp)
            previewImage.colorFilter = if (bmp != null) {
                android.graphics.PorterDuffColorFilter(selectedColor, android.graphics.PorterDuff.Mode.SRC_IN)
            } else null
        }

        fun schedulePreview(tex: String) {
            previewRunnable?.let { main.removeCallbacks(it) }
            val r = Runnable {
                val trimmed = tex.trim()
                if (trimmed.isEmpty()) {
                    latestRendered = null
                    applyPreviewColor(null)
                    return@Runnable
                }
                LatexSvgRenderer.render(context, trimmed, Color.parseColor("#FF111827")) { rendered ->
                    if (rendered != null && editor.text.toString().trim() == trimmed) {
                        latestRendered = rendered
                        val bmp = BitmapFactory.decodeByteArray(rendered.pngBytes, 0, rendered.pngBytes.size)
                        applyPreviewColor(bmp)
                    }
                }
            }
            previewRunnable = r
            main.postDelayed(r, 260L)
        }

        // Formula color picker row (uses global palettes + custom color picker, updates preview live!)
        val colorDot = View(context).apply {
            val sz = UiUtils.dp(context, 22)
            layoutParams = LinearLayout.LayoutParams(sz, sz).apply { marginEnd = UiUtils.dp(context, 10) }
        }
        fun refreshColorDot() {
            colorDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(selectedColor)
                setStroke(UiUtils.dp(context, 1), Color.argb(120, 128, 128, 128))
            }
        }
        refreshColorDot()
        val colorRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, UiUtils.dp(context, 2), 0, UiUtils.dp(context, 6))
            addView(colorDot)
            addView(TextView(context).apply {
                text = context.getString(R.string.ocr_latex_color_label)
                textSize = 13.5f
                setTextColor(onSurface)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.action_color)
                textSize = 12f
                setOnClickListener {
                    ColorPickerDialog.showWithPalettes(
                        context,
                        context.getString(R.string.ocr_latex_color_label),
                        selectedColor,
                        palettes
                    ) { picked ->
                        selectedColor = picked
                        refreshColorDot()
                        previewImage.colorFilter = android.graphics.PorterDuffColorFilter(selectedColor, android.graphics.PorterDuff.Mode.SRC_IN)
                    }
                }
            })
        }
        root.addView(colorRow)

        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                schedulePreview(s?.toString().orEmpty())
            }
        })
        if (initialLatex.isNotBlank()) schedulePreview(initialLatex)

        lateinit var dlg: androidx.appcompat.app.AlertDialog
        var isCommitting = false
        var dismissed = false

        fun finalizeAndCommit(replaceHandwriting: Boolean) {
            if (isCommitting || dismissed) return
            val tex = editor.text.toString().trim()
            if (tex.isEmpty()) return
            val cached = latestRendered
            if (cached != null && cached.latex == tex) {
                isCommitting = true
                dlg.dismiss()
                onCommit(cached, selectedColor, replaceHandwriting)
            } else {
                isCommitting = true
                dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.isEnabled = false
                LatexSvgRenderer.render(context, tex, Color.parseColor("#FF111827")) { rendered ->
                    isCommitting = false
                    if (dismissed || !isContextAlive(context)) return@render
                    dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.isEnabled = true
                    if (rendered != null) {
                        dlg.dismiss()
                        onCommit(rendered, selectedColor, replaceHandwriting)
                    } else {
                        Toast.makeText(context, context.getString(R.string.ocr_render_failed), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        // Copy raw LaTeX & Copy Obsidian $$...$$ buttons
        val copyRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, UiUtils.dp(context, 4), 0, UiUtils.dp(context, 4))
        }
        copyRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.action_copy_latex)
            textSize = 12f
            setOnClickListener {
                copyToClipboard(context, "LaTeX", editor.text.toString().trim(), R.string.ocr_latex_copied)
            }
        })
        copyRow.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.action_copy_obsidian)
            textSize = 12f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = UiUtils.dp(context, 8) }
            setOnClickListener {
                val tex = editor.text.toString().trim()
                copyToClipboard(context, "Obsidian LaTeX", "$$\n$tex\n$$", R.string.ocr_latex_copied)
            }
        })
        root.addView(HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(copyRow)
        })

        if (allowReplaceHandwriting) {
            root.addView(MaterialButton(context, null, MaterialR.attr.materialButtonOutlinedStyle).apply {
                text = context.getString(R.string.ocr_replace_handwriting)
                textSize = 12.5f
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = UiUtils.dp(context, 6) }
                setOnClickListener { finalizeAndCommit(replaceHandwriting = true) }
            })
        }

        dlg = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.ocr_latex_editor_title))
            .setView(ScrollView(context).apply { addView(root) })
            .setPositiveButton(
                context.getString(if (isEditingExisting) R.string.ocr_update_formula else R.string.ocr_insert_formula),
                null
            )
            .setNegativeButton(context.getString(R.string.cancel), null)
            .show()

        dlg.setOnDismissListener {
            dismissed = true
            previewRunnable?.let { main.removeCallbacks(it) }
            previewRunnable = null
        }

        // Override positive button so async MathJax render finishes cleanly before dismissing
        dlg.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)?.setOnClickListener {
            finalizeAndCommit(replaceHandwriting = false)
        }
    }

    private fun modelProsConsRes(modelId: String): Pair<Int, Int> = when (modelId) {
        OcrModelCatalog.ID_PPOCR_LATIN -> R.string.ocr_desc_ppocr_latin_pros to R.string.ocr_desc_ppocr_latin_cons
        OcrModelCatalog.ID_PPOCR_SERVER_LATIN -> R.string.ocr_desc_ppocr_server_latin_pros to R.string.ocr_desc_ppocr_server_latin_cons
        OcrModelCatalog.ID_PPOCR_SERVER_FULL -> R.string.ocr_desc_ppocr_server_full_pros to R.string.ocr_desc_ppocr_server_full_cons
        OcrModelCatalog.ID_PPOCR_EN -> R.string.ocr_desc_ppocr_en_pros to R.string.ocr_desc_ppocr_en_cons
        OcrModelCatalog.ID_PIX2TEXT_MFR -> R.string.ocr_desc_pix2text_pros to R.string.ocr_desc_pix2text_cons
        OcrModelCatalog.ID_UNIMERNET_SMALL -> R.string.ocr_desc_unimernet_pros to R.string.ocr_desc_unimernet_cons
        OcrModelCatalog.ID_TEXLET_INT8 -> R.string.ocr_desc_texlet_pros to R.string.ocr_desc_texlet_cons
        else -> 0 to 0
    }
}
