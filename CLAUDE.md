# sshtool

Android SSH client (Kotlin + Compose, AGP 9 with built-in Kotlin, targetSdk 36, minSdk 29). See README.md for features, build and layout.

- Build needs `export JAVA_HOME=~/.local/opt/jdk-21` (system JDK lacks javac).
- Priority device: Samsung Galaxy M53 5G, Android 16 / One UI.
- **Keyboard rule (user requirement):** never add app shortcuts that swallow keys the Linux terminal uses
  (the user hates Termius taking Ctrl+W). Only Ctrl+Shift+F (file window) is reserved. All key routing is in
  `TerminalActivity.dispatchKeyEvent`.
- `terminal/` is vendored Termux code; keep modifications minimal and listed in `terminal/NOTICE`.
- Shell folder tracking relies on `ShellTransport.PID_WRAPPER` + `RemoteFiles.shellCwd()`; covered by
  `SshIntegrationTest` (needs a test sshd, see README).
- UI language: English.
