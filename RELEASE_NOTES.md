# SCARLET v0.0.4 — Aliases, Macros, Web Bypass, QR, Backup, Share & Scripts

- **Aliases, Macros & `&&` Chaining** (`alias`, `aliases`, `unalias`, `macro`, `macros`, `unmacro`, `cmd1 && cmd2` with depth cap 8)
- **Quick Web/Search Bypass** (`g <query>`, `yt <query>` direct search skipping Home/Shorts, `map <place>`, `url <link>` with strict `http`/`https` allowlist)
- **Offline QR Generator** (`qr <text>` pure-Kotlin ISO/IEC 18004 QR matrix, tap to invert white/crimson OLED)
- **Portable Config Backup** (`export` / `import` `scarlet-backup.json` via Android Storage Access Framework — never exports lock string!)
- **Share Sheet Receiver** (share `text/plain` into Scarlet for `[1] save note [2] qr [3] copy [4] open url [5] cancel`)
- **On-Device `.scar` Scripts** (`script new|list|edit|run|rm <name>` with `#`, `set`, `$var`, `echo`, `repeat`, `if`, and safety caps)
- **Zero dangerous runtime permissions** (keeps the exact same 4 base permissions!)
