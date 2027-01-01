package dev.scarlet.shell

import org.json.JSONObject

/**
 * Feature #11: Portable single-file `scarlet-backup.json` serializer/validator.
 * Security rule: NEVER exports or imports the active lock challenge string!
 */
object ScarletBackup {
    private const val SCHEMA_VERSION = 1

    fun buildJson(
        prefs: ScarletPrefs,
        notes: ScarletNotes,
        scripts: ScarletScripts,
        recipes: ScarletRecipes? = null
    ): String {
        val root = JSONObject()
        root.put("schema", SCHEMA_VERSION)
        root.put("app", "Scarlet")
        root.put("theme", prefs.themeId)
        root.put("font_scale", prefs.fontScale)
        root.put("kb_mode", prefs.keyboardMode)
        root.put("locklen", prefs.challengeLength)
        root.put("relock", prefs.relockPolicy)
        root.put("preview_bar", prefs.previewBarEnabled)
        root.put("zen", prefs.zenMode)
        root.put("haptics", prefs.hapticsEnabled)
        root.put("vol_ctrl", prefs.volCtrlEnabled)
        root.put("pinned_hud", prefs.pinnedHudText)
        root.put("sos_number", prefs.sosNumber)
        root.put("default_pay_pkg", prefs.defaultPayPkg)
        root.put("auto_gate_games", prefs.autoGateGames)
        root.put("prompt_symbol", prefs.promptSymbol)
        root.put("kb_sound", prefs.kbSound)
        root.put("kb_popup", prefs.kbPopup)
        if (recipes != null) root.put("recipes", recipes.exportJsonArray())

        val gatedArr = org.json.JSONArray()
        for (pkg in prefs.getGatedPackages().sorted()) gatedArr.put(pkg)
        root.put("gated_packages", gatedArr)

        val aliasesObj = JSONObject()
        for ((k, v) in prefs.getAliases()) aliasesObj.put(k, v)
        root.put("aliases", aliasesObj)

        val macrosObj = JSONObject()
        for ((k, v) in prefs.getMacros()) macrosObj.put(k, v)
        root.put("macros", macrosObj)

        val notesObj = JSONObject()
        for (name in notes.listNotes()) notesObj.put(name, notes.read(name))
        root.put("notes", notesObj)

        val scriptsObj = JSONObject()
        for ((name, body) in scripts.exportAll()) scriptsObj.put(name, body)
        root.put("scripts", scriptsObj)

        return root.toString(2)
    }

    fun restoreJson(
        rawJson: String,
        prefs: ScarletPrefs,
        notes: ScarletNotes,
        scripts: ScarletScripts,
        recipes: ScarletRecipes? = null
    ): String {
        val root = try {
            JSONObject(rawJson)
        } catch (_: Throwable) {
            return "[err] invalid JSON backup file"
        }
        val schema = root.optInt("schema", -1)
        if (schema != SCHEMA_VERSION || root.optString("app") != "Scarlet") {
            return "[err] incompatible backup schema"
        }

        if (root.has("theme")) prefs.themeId = root.optString("theme", prefs.themeId)
        if (root.has("font_scale")) prefs.fontScale = root.optString("font_scale", prefs.fontScale)
        if (root.has("kb_mode")) prefs.keyboardMode = root.optString("kb_mode", prefs.keyboardMode)
        if (root.has("locklen")) {
            prefs.challengeLength = root.optInt("locklen", prefs.challengeLength).coerceIn(12, 64)
            prefs.regenerateChallenge()
        }
        if (root.has("relock")) {
            val r = root.optString("relock", "gate")
            if (r in setOf("gate", "screen-strict", "screen", "5m", "15m", "30m", "off")) prefs.relockPolicy = r
        }
        if (root.has("preview_bar")) prefs.previewBarEnabled = root.optBoolean("preview_bar", true)
        if (root.has("zen")) prefs.zenMode = root.optBoolean("zen", false)
        if (root.has("haptics")) prefs.hapticsEnabled = root.optBoolean("haptics", true)
        if (root.has("vol_ctrl")) prefs.volCtrlEnabled = root.optBoolean("vol_ctrl", true)
        if (root.has("pinned_hud")) prefs.pinnedHudText = root.optString("pinned_hud", "")
        if (root.has("sos_number")) prefs.sosNumber = root.optString("sos_number", "")
        if (root.has("default_pay_pkg")) prefs.defaultPayPkg = root.optString("default_pay_pkg", "")
        if (root.has("auto_gate_games")) prefs.autoGateGames = root.optBoolean("auto_gate_games", true)
        if (root.has("prompt_symbol")) prefs.promptSymbol = ScarletPrefs.sanitizePromptSymbol(root.optString("prompt_symbol", ">"))
        if (root.has("kb_sound")) prefs.kbSound = root.optString("kb_sound", "blood")
        if (root.has("kb_popup")) prefs.kbPopup = root.optBoolean("kb_popup", true)
        root.optJSONArray("gated_packages")?.let { arr ->
            val restored = mutableSetOf<String>()
            for (i in 0 until minOf(arr.length(), 100)) {
                val p = arr.optString(i, "").trim()
                if (p.isNotEmpty() && p.contains('.') && !p.contains(' ')) restored.add(p)
            }
            prefs.saveGatedPackages(restored)
        }

        var restoredAliases = 0
        root.optJSONObject("aliases")?.let { obj ->
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext() && map.size < 100) {
                val k = keys.next().trim()
                val v = obj.optString(k, "").trim()
                if (k.isNotEmpty() && k.length <= 32 && !k.contains(' ') && v.isNotEmpty() && v.length <= 200) {
                    map[k] = v
                    restoredAliases++
                }
            }
            prefs.saveAliases(map)
        }

        var restoredMacros = 0
        root.optJSONObject("macros")?.let { obj ->
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext() && map.size < 100) {
                val k = keys.next().trim()
                val v = obj.optString(k, "").trim()
                if (k.isNotEmpty() && k.length <= 32 && !k.contains(' ') && v.isNotEmpty() && v.length <= 240) {
                    map[k] = v
                    restoredMacros++
                }
            }
            prefs.saveMacros(map)
        }

        var restoredNotes = 0
        root.optJSONObject("notes")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext() && restoredNotes < 100) {
                val k = keys.next()
                if (k.isNotBlank() && notes.save(k, obj.optString(k, ""))) restoredNotes++
            }
        }

        var restoredScripts = 0
        root.optJSONObject("scripts")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext() && restoredScripts < 100) {
                val k = keys.next()
                if (k.isNotBlank() && scripts.save(k, obj.optString(k, ""))) restoredScripts++
            }
        }

        val restoredRecipes = if (recipes != null) {
            root.optJSONArray("recipes")?.let { recipes.importJsonArray(it) } ?: 0
        } else 0

        return "[ok] restored: $restoredAliases aliases, $restoredMacros macros, $restoredNotes notes, $restoredScripts scripts, $restoredRecipes recipes"
    }
}
