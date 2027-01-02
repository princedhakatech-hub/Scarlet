# SCARLET v0.0.29 — Visible Prism Fix, Splash Icon & Zero-Dead-Pixel Keyboard

- **Fixed Invisible Prism Background (`TerminalView` + `LockScreenView`):** `applyThemeAndFont()` / `applyTheme()` previously painted solid `#000000` over `scrollView`, `consoleContainer`, `promptView`, and `centerScroll` right on top of `prismBgView`! Making them transparent lets your custom monolithic prism (`scarlet_prism_art.jpg`) shine cleanly behind the text (`0.58f` terminal, `0.42f` lock screen, never behind keyboard keys).
- **Updated Android 12–15 Splash Icon (`values-v31/themes.xml`):** Pointed `windowSplashScreenAnimatedIcon` directly to `@drawable/ic_launcher_prism` so the launch splash matches the custom monolithic prism icon.
- **Zero-Dead-Pixel Gboard-Grade Touch Accuracy (`ScarletImeView`):**
  - Separate `KeyCap.hitRect` preserves crisp visual gaps & stagger while extending hitboxes across half-gaps and all outer margins (left of **`A`**, right of **`L`**, top/bottom edges).
  - Squared-distance nearest-center fallback eliminates edge dead pixels.
  - Slight thumb roll into a gap **never drops the keypress** (`oldIdx` stays latched inside expanded `hitRect`), and sliding onto a neighbor immediately syncs the popup bubble to match the exact output letter.
