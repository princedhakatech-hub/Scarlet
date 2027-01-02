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
        root.put("immersive_status_bar", prefs.immersiveStatusBar)
        root.put("cmd_timestamps", prefs.cmdTimestamps)
        root.put("prism_bg", prefs.prismBgEnabled)
        root.put("last_preset", prefs.lastPresetId)
        val pinnedArr = org.json.JSONArray()
        for (c in prefs.getPinnedDrawerCommands().take(ScarletPrefs.MAX_PINNED_DRAWER_CMDS)) pinnedArr.put(c)
        root.put("pinned_drawer_cmds", pinnedArr)
        if (recipes != null) root.put("recipes", recipes.exportJsonArray())

        val gatedArr = org.json.JSONArray()
        for (pkg in prefs.getGatedPackages().sorted()) gatedArr.put(pkg)
        root.put("gated_packages", gatedArr)

        val aliasesObj = JSONObject()
        for ((k, v) in prefs.getAliases()) aliasesObj.put(k, v)
        root.put("aliases", aliasesObj)

        val contactAliasesObj = JSONObject()
        for ((k, v) in prefs.getContactAliases()) contactAliasesObj.put(k, v)
        root.put("contact_aliases", contactAliasesObj)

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

        var restoredSettings = 0
        var skipped = 0

        val validThemes = setOf("blood", "crimson", "ember", "sunlight", "hud")
        val validScales = setOf("sm", "md", "lg")
        val validKbModes = setOf("shell", "code")
        val validRelocks = setOf("gate", "screen-strict", "screen", "5m", "15m", "30m", "off")

        if (root.has("theme")) {
            val v = root.optString("theme", "").trim().lowercase()
            if (v in validThemes) { prefs.themeId = v; restoredSettings++ } else skipped++
        }
        if (root.has("font_scale")) {
            val v = root.optString("font_scale", "").trim().lowercase()
            if (v in validScales) { prefs.fontScale = v; restoredSettings++ } else skipped++
        }
        if (root.has("kb_mode")) {
            val v = root.optString("kb_mode", "").trim().lowercase()
            if (v in validKbModes) { prefs.keyboardMode = v; restoredSettings++ } else skipped++
        }
        if (root.has("locklen")) {
            val newLen = root.optInt("locklen", prefs.challengeLength).coerceIn(12, 64)
            if (newLen != prefs.challengeLength) {
                prefs.challengeLength = newLen
                prefs.regenerateChallenge()
            }
            restoredSettings++
        }
        if (root.has("relock")) {
            val r = root.optString("relock", "").trim().lowercase()
            if (r in validRelocks) { prefs.relockPolicy = r; restoredSettings++ } else skipped++
        }
        if (root.has("preview_bar")) { prefs.previewBarEnabled = root.optBoolean("preview_bar", true); restoredSettings++ }
        if (root.has("zen")) { prefs.zenMode = root.optBoolean("zen", false); restoredSettings++ }
        if (root.has("haptics")) { prefs.hapticsEnabled = root.optBoolean("haptics", true); restoredSettings++ }
        if (root.has("vol_ctrl")) { prefs.volCtrlEnabled = root.optBoolean("vol_ctrl", true); restoredSettings++ }
        if (root.has("pinned_hud")) { prefs.pinnedHudText = root.optString("pinned_hud", ""); restoredSettings++ }
        if (root.has("sos_number")) { prefs.sosNumber = root.optString("sos_number", ""); restoredSettings++ }
        if (root.has("default_pay_pkg")) { prefs.defaultPayPkg = root.optString("default_pay_pkg", ""); restoredSettings++ }
        if (root.has("auto_gate_games")) { prefs.autoGateGames = root.optBoolean("auto_gate_games", true); restoredSettings++ }
        if (root.has("prompt_symbol")) { prefs.promptSymbol = ScarletPrefs.sanitizePromptSymbol(root.optString("prompt_symbol", ">")); restoredSettings++ }
        if (root.has("kb_sound")) {
            val s = root.optString("kb_sound", "").trim().lowercase()
            if (s in ScarletSoundEngine.PRESETS) { prefs.kbSound = s; restoredSettings++ } else skipped++
        }
        if (root.has("kb_popup")) { prefs.kbPopup = root.optBoolean("kb_popup", true); restoredSettings++ }
        if (root.has("immersive_status_bar")) { prefs.immersiveStatusBar = root.optBoolean("immersive_status_bar", true); restoredSettings++ }
        if (root.has("cmd_timestamps")) { prefs.cmdTimestamps = root.optBoolean("cmd_timestamps", true); restoredSettings++ }
        if (root.has("prism_bg")) { prefs.prismBgEnabled = root.optBoolean("prism_bg", true); restoredSettings++ }
        if (root.has("last_preset")) {
            val p = root.optString("last_preset", "").trim().lowercase()
            if (p in ScarletPrefs.VALID_PRESETS) { prefs.lastPresetId = p; restoredSettings++ } else skipped++
        }
        root.optJSONArray("pinned_drawer_cmds")?.let { arr ->
            val cleaned = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val cmd = arr.optString(i, "").trim().replace(Regex("[\\r\\n]+"), " ")
                if (cleaned.size < ScarletPrefs.MAX_PINNED_DRAWER_CMDS && cmd.isNotEmpty() && cmd.length <= ScarletPrefs.MAX_PINNED_CMD_LEN && cmd !in cleaned) {
                    cleaned.add(cmd)
                } else {
                    skipped++
                }
            }
            prefs.savePinnedDrawerCommands(cleaned)
            restoredSettings++
        }

        var restoredGates = 0
        root.optJSONArray("gated_packages")?.let { arr ->
            val restored = mutableSetOf<String>()
            for (i in 0 until arr.length()) {
                val p = arr.optString(i, "").trim()
                if (restored.size >= 100 || p.isEmpty() || !p.contains('.') || p.contains(' ')) {
                    skipped++
                    continue
                }
                if (restored.add(p)) restoredGates++
            }
            prefs.saveGatedPackages(restored)
        }

        var restoredAliases = 0
        root.optJSONObject("aliases")?.let { obj ->
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim()
                val v = obj.optString(k, "").trim()
                if (map.size < 100 && k.isNotEmpty() && k.length <= 32 && !k.contains(' ') && v.isNotEmpty() && v.length <= 200) {
                    map[k] = v
                    restoredAliases++
                } else {
                    skipped++
                }
            }
            prefs.saveAliases(map)
        }

        var restoredContactAliases = 0
        root.optJSONObject("contact_aliases")?.let { obj ->
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val rawKey = keys.next()
                val k = rawKey.trim().lowercase()
                val v = obj.optString(rawKey, "").trim()
                if (map.size < 100 && k.isNotEmpty() && k.length <= 32 && !k.contains(' ') && v.isNotEmpty() && v.length <= 80) {
                    map[k] = v
                    restoredContactAliases++
                } else {
                    skipped++
                }
            }
            prefs.saveContactAliases(map)
        }

        var restoredMacros = 0
        root.optJSONObject("macros")?.let { obj ->
            val map = mutableMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next().trim()
                val v = obj.optString(k, "").trim()
                if (map.size < 100 && k.isNotEmpty() && k.length <= 32 && !k.contains(' ') && v.isNotEmpty() && v.length <= 240) {
                    map[k] = v
                    restoredMacros++
                } else {
                    skipped++
                }
            }
            prefs.saveMacros(map)
        }

        var restoredNotes = 0
        root.optJSONObject("notes")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (restoredNotes < 100 && k.isNotBlank() && notes.save(k, obj.optString(k, ""))) {
                    restoredNotes++
                } else {
                    skipped++
                }
            }
        }

        var restoredScripts = 0
        root.optJSONObject("scripts")?.let { obj ->
            val keys = obj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (restoredScripts < 100 && k.isNotBlank() && scripts.save(k, obj.optString(k, ""))) {
                    restoredScripts++
                } else {
                    skipped++
                }
            }
        }

        var restoredRecipes = 0
        if (recipes != null) {
            root.optJSONArray("recipes")?.let { arr ->
                val (ok, sk) = recipes.importJsonArrayWithSkipped(arr)
                restoredRecipes = ok
                skipped += sk
                if (ok > 0) prefs.recipesSeededV1 = true
            }
        }

        val skipNote = if (skipped > 0) " ($skipped skipped)" else ""
        return "[ok] restored: $restoredSettings settings, $restoredGates gates, $restoredAliases aliases, $restoredContactAliases contacts, $restoredMacros macros, $restoredNotes notes, $restoredScripts scripts, $restoredRecipes recipes$skipNote"
    }
}
