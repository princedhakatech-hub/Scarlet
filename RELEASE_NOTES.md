# SCARLET v0.0.28 — Custom Monolithic Prism Logo & Background

- **Custom App Icon (`ic_launcher_prism.jpg`, `13 KB`):** Replaced the vector launcher foreground with your custom fractured obsidian-and-crimson prism artwork centered inside the adaptive safe zone (`62%` height on pure `#000000` OLED black; keeps vector `<monochrome>` for Material You themed icons).
- **Visible In-App OLED Background (`scarlet_prism_art.jpg`, `37.5 KB`):**
  - Rendered behind the terminal scrollback centered in the open middle (`248×350dp`, **`alpha = 0.58f`**) — clearly visible, moody, and crisp while text remains razor-sharp (never behind keyboard keys!).
  - Rendered faintly above the lock screen challenge box (`170×240dp`, **`alpha = 0.42f`**).
  - Controlled by **`prism background`** toggle in Config → `[UI]` (synced in `scarlet-backup.json` as `"prism_bg"`).
- Pure `#000000` clamped corners — zero gray box artifacts, zero new permissions, only `~50 KB` total asset footprint.
