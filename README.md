# sshtool

Personal SSH client for Android (target: Android 16, Samsung Galaxy M53 5G).

- Saved hosts with password and/or private key (OpenSSH / PEM / PuTTY), encrypted on the phone
  (AES-256-GCM, key in the Android Keystore). Missing passwords, passphrases and OTP codes are asked at connect time.
- Host key check: trust on first use, loud warning if the key changes.
- Full terminal (Termux engine): colors, vim, htop, mouse, text selection, pinch to zoom, extra keys row
  (ESC, TAB, sticky CTRL/ALT, arrows, HOME/END, PGUP/PGDN, `| / - ~`).
- Several sessions at once; a foreground service keeps them connected in the background.
- **File window** (folder button, or **Ctrl+Shift+F**): lists the folder the terminal is in right now.
  - tap a folder to browse; long-press for "cd here in the terminal"
  - tap a file: it is copied to the app's private cache and opened with the phone's app for that type
  - long-press a file: Open with…, Edit with…, Open as text, Download to phone (`Download/sshtool/`), Copy path
  - when you come back after editing a file in another app, sshtool asks to upload it back
    (and warns if the server copy changed meanwhile)
  - phone copies are deleted when you remove them, when the session closes, or when the app restarts
- **Port forwarding** (`ssh -L`), per host: one per line in the host editor, e.g. `8080:localhost:80`
  (phone port 8080 → port 80 on the server's localhost), `3000` (same port on both sides) or
  `8080:10.0.0.5:80` (a machine the server can reach). The ports open with the connection and close with it;
  the terminal's ⋮ menu has "Open localhost:8080" to view it in the phone's browser (e.g. Firefox).
  Ports listen on 127.0.0.1 (only this phone) unless written as `0.0.0.0:8080:localhost:80`.

## Keyboard policy

Every key goes to the server unchanged (Ctrl+W deletes a word, Ctrl+T, Ctrl+Tab... all reach the shell).
The only app shortcut is **Ctrl+Shift+F** (file window). Terminals send the same byte for Ctrl+Shift+F and Ctrl+F,
so plain Ctrl+F still works in the shell.
System-level combos that Android/One UI grab before any app (e.g. Meta/Win key shortcuts, Alt+Tab) cannot be
stopped by the app.

## How the file window knows the terminal's folder

With "File window follows the terminal folder" on (per host, default on), the shell is started as
`exec /bin/sh -c 'printf "\033]1337;SshToolPid=%s\007" "$$"; exec "$SHELL" -l'`:
your normal login shell, which first reports its pid through an invisible escape sequence. The panel then
reads `/proc/<pid>/cwd` (following nested shells such as a second `bash`) over a separate SSH channel —
nothing is typed into your terminal. macOS/BSD fall back to `lsof`. Side effect: the server's MOTD /
"Last login" banner is not printed. Turn the option off for routers or Windows servers; the panel then opens
in the home folder (or the last folder you browsed).

## Build

Requires the Android SDK (`local.properties`) and a full JDK 21 at `~/.local/opt/jdk-21`
(the system `/usr/lib/jvm/java-21` has no `javac`).

```sh
export JAVA_HOME=~/.local/opt/jdk-21
./gradlew installDebug          # build and install on the connected phone
./gradlew assembleDebug         # APK: app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:testDebugUnitTest
```

The SSH integration test (`app/src/test/.../SshIntegrationTest.kt`) runs only with a test sshd:
`SSHTOOL_TEST_PORT=2222 SSHTOOL_TEST_KEY=/path/to/private_key ./gradlew :app:testDebugUnitTest`.
A private, unprivileged sshd works (own `sshd_config` with `Port 2222`, `HostKey`, `AuthorizedKeysFile`,
`UsePAM no`, started with `/usr/sbin/sshd -f sshd_config`).

## Layout

- `terminal/` — vendored Termux `terminal-emulator` + `terminal-view` (Apache 2.0, see `terminal/NOTICE`),
  modified so `TerminalSession` runs over a `TerminalTransport` instead of a local pty.
- `app/.../data` — `Host`, `PortForward`, encrypted `HostStore` (hosts + known host keys).
- `app/.../ssh` — `SshConnector` (sshj, auth, host key check), `ShellTransport`, `PortForwarder`, `SessionManager`, `SshService`.
- `app/.../files` — `RemoteFiles` (SFTP, shell folder lookup), `FileManager` (temp copies, open intents, upload, Downloads).
- `app/.../ui` — `MainActivity` (hosts), `TerminalActivity` (terminal, key routing), `FilePanel`.
