# SCARLET v0.0.27 — Scarlet Prism Logo & OLED Watermark

- **Deterministic VectorDrawable (`res/drawable/scarlet_prism_bg.xml`):** Clean symmetrical split-facet Scarlet Prism (~1.4 KB vector XML, zero outer rings, zero raster bloat, transparent background for pure `#000000` OLED blending).
- **Adaptive Launcher Icon (`ic_launcher_foreground.xml` + `ic_launcher_background.xml`):** Same Scarlet Prism mathematically centered inside the `66×66` safe zone on pure OLED black (zero tip clipping on circle/squircle masks).
- **Subtle In-App Watermark (`TerminalView` + `LockScreenView`):**
  - Renders faintly (`alpha = 0.22f`, `212dp`) behind the terminal scrollback upper-middle third ONLY — never behind keyboard keys!
  - Renders even fainter (`alpha = 0.16f`, `180dp`) above the lock screen challenge box.
  - Controlled by new **`prism background`** toggle in `[UI]` tab (`ScarletPrefs.prismBgEnabled`, default `true`, synced in `ScarletBackup.kt` as `"prism_bg"`).
- Zero new permissions, zero third-party deps, pure `#000000` OLED black preserved.
