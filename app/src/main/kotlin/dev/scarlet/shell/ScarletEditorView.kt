package dev.scarlet.shell

import android.content.Context
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Big UI Upgrade #6: Full-Screen Monospace Buffer / Pocket Editor (`note <name>` / `code <name>`).
 * Features line numbers, undo snapshot, `SAVE` / `EXIT`, and fused `CODE` Scarlet Hacker Keyboard.
 */
class ScarletEditorView(
    context: Context,
    private val notes: ScarletNotes,
    private val onSaved: (String) -> Unit,
    private val onClose: () -> Unit
) : LinearLayout(context) {

    private var fileName = "scratch.txt"
    private var customSaveFn: ((String, String) -> Boolean)? = null
    private val buffer = StringBuilder()
    private var cursorIdx = 0
    private var dirty = false
    private var discardArmed = false
    private val undoStack = ArrayDeque<String>()

    private val titleView: TextView
    private val statusView: TextView
    private val scrollView: ScrollView
    private val editorView: TextView
    private val imeView: ScarletImeView

    init {
        orientation = VERTICAL
        setBackgroundColor(ScarletPalette.BLACK)

        val topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(12f), dp(14f), dp(10f))
        }
        titleView = TextView(context).apply {
            typeface = ScarletPalette.MONO_BOLD
            textSize = 12f
            setTextColor(ScarletPalette.SCARLET_BRIGHT)
        }
        topBar.addView(titleView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(makeActionChip("UNDO") { undo() })
        topBar.addView(makeActionChip("SAVE") { save() })
        topBar.addView(makeActionChip("EXIT") { requestClose() })
        addView(topBar)
        addView(ScarletPalette.dividerLine(context), LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))

        scrollView = ScrollView(context).apply {
            setBackgroundColor(ScarletPalette.BLACK)
        }
        editorView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 13.5f
            setLineSpacing(dp(4f).toFloat(), 1f)
            setPadding(dp(12f), dp(12f), dp(12f), dp(16f))
            setTextColor(ScarletPalette.TEXT_MAIN)
        }
        scrollView.addView(editorView)
        addView(scrollView, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        addView(ScarletPalette.dividerLine(context), LayoutParams(LayoutParams.MATCH_PARENT, dpMin1(1f)))
        statusView = TextView(context).apply {
            typeface = ScarletPalette.MONO
            textSize = 10.5f
            setTextColor(ScarletPalette.TEXT_DIM)
            setPadding(dp(14f), dp(4f), dp(14f), dp(4f))
        }
        addView(statusView)

        imeView = ScarletImeView(context, object : ScarletImeView.KeyListener {
            override fun onText(text: String) {
                pushUndo()
                buffer.insert(cursorIdx, text)
                cursorIdx += text.length
                dirty = true
                render()
            }

            override fun onBackspace() {
                if (cursorIdx > 0) {
                    pushUndo()
                    buffer.deleteCharAt(cursorIdx - 1)
                    cursorIdx--
                    dirty = true
                    render()
                }
            }

            override fun onEnter() {
                pushUndo()
                buffer.insert(cursorIdx, '\n')
                cursorIdx++
                dirty = true
                render()
            }

            override fun onSpecial(code: String) {
                when (code) {
                    "TAB" -> onText("  ")
                    "LEFT" -> {
                        if (cursorIdx > 0) {
                            cursorIdx--
                            render()
                        }
                    }
                    "RIGHT" -> {
                        if (cursorIdx < buffer.length) {
                            cursorIdx++
                            render()
                        }
                    }
                    "UP" -> moveLine(-1)
                    "DOWN" -> moveLine(1)
                    "CTRL+s" -> save()
                    "CTRL+z" -> undo()
                    "ESC" -> requestClose()
                }
            }
        }).apply {
            mode = ScarletImeView.Mode.CODE
        }
        addView(imeView, LayoutParams(LayoutParams.MATCH_PARENT, ScarletPalette.recommendedKeyboardHeightPx(context)))
    }

    private fun makeActionChip(label: String, action: () -> Unit): TextView = TextView(context).apply {
        text = "[$label]"
        typeface = ScarletPalette.MONO_BOLD
        textSize = 11f
        setTextColor(ScarletPalette.TEXT_MAIN)
        setPadding(dp(8f), dp(4f), dp(4f), dp(4f))
        setOnClickListener { action() }
    }

    fun openFile(name: String) {
        customSaveFn = null
        fileName = notes.sanitizeName(name)
        val existing = notes.read(fileName)
        buffer.clear()
        buffer.append(existing)
        cursorIdx = buffer.length
        undoStack.clear()
        dirty = false
        discardArmed = false
        applyTheme()
        render()
    }

    fun openCustom(name: String, initialContent: String, saveFn: (String, String) -> Boolean) {
        customSaveFn = saveFn
        fileName = name
        buffer.clear()
        buffer.append(initialContent)
        cursorIdx = buffer.length
        undoStack.clear()
        dirty = false
        discardArmed = false
        applyTheme()
        render()
    }

    fun applyTheme() {
        setBackgroundColor(ScarletPalette.BLACK)
        scrollView.setBackgroundColor(ScarletPalette.BLACK)
        titleView.setTextColor(ScarletPalette.SCARLET_BRIGHT)
        imeView.invalidate()
    }

    private fun pushUndo() {
        if (undoStack.size >= 30) undoStack.removeFirst()
        undoStack.addLast(buffer.toString())
    }

    private fun undo() {
        if (undoStack.isEmpty()) return
        val prev = undoStack.removeLast()
        buffer.clear()
        buffer.append(prev)
        cursorIdx = cursorIdx.coerceIn(0, buffer.length)
        dirty = true
        render()
    }

    private fun requestClose() {
        if (dirty && !discardArmed) {
            discardArmed = true
            statusView.text = "[warn] unsaved changes — tap EXIT/ESC again to discard"
            return
        }
        discardArmed = false
        onClose()
    }

    private fun save() {
        val ok = customSaveFn?.invoke(fileName, buffer.toString()) ?: notes.save(fileName, buffer.toString())
        dirty = !ok
        discardArmed = false
        statusView.text = if (ok) "[ok] saved $fileName (${buffer.length}B)" else "[err] save failed"
        if (ok) onSaved(fileName)
        renderTitle()
    }

    private fun moveLine(delta: Int) {
        val text = buffer.toString()
        val lines = text.split('\n')
        var acc = 0
        var curLine = 0
        var curCol = 0
        for (i in lines.indices) {
            val end = acc + lines[i].length
            if (cursorIdx <= end) {
                curLine = i
                curCol = cursorIdx - acc
                break
            }
            acc = end + 1
        }
        val targetLine = (curLine + delta).coerceIn(0, lines.lastIndex)
        var pos = 0
        for (i in 0 until targetLine) pos += lines[i].length + 1
        cursorIdx = (pos + curCol.coerceAtMost(lines[targetLine].length)).coerceIn(0, buffer.length)
        render()
    }

    private fun renderTitle() {
        val mark = if (dirty) "*" else ""
        titleView.text = "EDIT :: $fileName$mark"
    }

    private fun render() {
        renderTitle()
        val text = buffer.toString()
        val sb = SpannableStringBuilder()
        var lineNo = 1
        var lineStart = true
        for (i in 0..text.length) {
            if (lineStart) {
                val ns = sb.length
                sb.append(String.format("%3d  ", lineNo))
                sb.setSpan(ForegroundColorSpan(ScarletPalette.TEXT_DIM), ns, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                lineStart = false
            }
            if (i == cursorIdx) {
                val cs = sb.length
                val ch = if (i < text.length && text[i] != '\n') text[i].toString() else "█"
                sb.append(ch)
                sb.setSpan(ForegroundColorSpan(ScarletPalette.SCARLET_BRIGHT), cs, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (i < text.length && text[i] == '\n') {
                    sb.append('\n')
                    lineNo++
                    lineStart = true
                }
            } else if (i < text.length) {
                val c = text[i]
                sb.append(c)
                if (c == '\n') {
                    lineNo++
                    lineStart = true
                }
            }
        }
        editorView.text = sb
        val totalLines = text.count { it == '\n' } + 1
        statusView.text = "lines: $totalLines  bytes: ${text.length}  |  Ctrl+S save  •  Ctrl+Z undo"
        // Auto-scroll editor viewport to keep cursor line visible
        val cursorLine = text.substring(0, cursorIdx.coerceIn(0, text.length)).count { it == '\n' }
        editorView.post {
            val layout = editorView.layout ?: return@post
            if (cursorLine in 0 until layout.lineCount) {
                val top = layout.getLineTop(cursorLine)
                val bot = layout.getLineBottom(cursorLine)
                val sy = scrollView.scrollY
                val vh = scrollView.height
                if (top < sy) scrollView.smoothScrollTo(0, top)
                else if (bot > sy + vh - dp(16f)) scrollView.smoothScrollTo(0, bot - vh + dp(24f))
            }
        }
    }

    private fun dp(v: Float): Int = ScarletPalette.dp(context, v)
    private fun dpMin1(v: Float): Int = ScarletPalette.dpMin1(context, v)
}
